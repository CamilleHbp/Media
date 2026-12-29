package ac.mdiq.podcini.playback

import kotlinx.coroutines.CancellationException
import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.PodciniApp.Companion.appMainScope
import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.storage.database.availableLocalLocation
import ac.mdiq.podcini.storage.database.availableRemoteLocation
import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.storage.database.completePlaylistItem
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.PlaybackService.Companion.isCasting
import ac.mdiq.podcini.playback.PlaybackService.Companion.playbackService
import ac.mdiq.podcini.shared.AudioSpec
import ac.mdiq.podcini.shared.VideoSpec
import ac.mdiq.podcini.shared.nowInMillis
import ac.mdiq.podcini.sourcing.SourceGatewayClient
import ac.mdiq.podcini.sourcing.clientByEpisode
import ac.mdiq.podcini.storage.database.allFeeds
import ac.mdiq.podcini.storage.database.allowForAutoDelete
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.checkAndMarkDuplicates
import ac.mdiq.podcini.storage.database.createSynthetic
import ac.mdiq.podcini.storage.database.deleteMedia
import ac.mdiq.podcini.storage.database.episodeById
import ac.mdiq.podcini.storage.database.feedsMap
import ac.mdiq.podcini.storage.database.queuesLive
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.sleepPrefs
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.database.unmanaged
import ac.mdiq.podcini.storage.model.CurrentState
import ac.mdiq.podcini.storage.model.CurrentState.Companion.SPEED_USE_GLOBAL
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.recordPlaybackProgress
import ac.mdiq.podcini.storage.model.Feed.AudioType
import ac.mdiq.podcini.storage.model.Feed.AutoDeleteAction
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.specs.AVQuality
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.specs.MediaType
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.storage.specs.VideoMode
import ac.mdiq.podcini.storage.utils.loadChapters
import ac.mdiq.podcini.sync.queue.SynchronizationQueueSink
import ac.mdiq.podcini.ui.screens.curVideoMode
import ac.mdiq.podcini.utils.FlowEvent
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import ac.mdiq.podcini.utils.LogeFor
import ac.mdiq.podcini.utils.LogsFor
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.LogtFor
import ac.mdiq.podcini.utils.NetworkUtils.isNetworkUrl
import ac.mdiq.podcini.utils.NetworkUtils.networkMonitor
import ac.mdiq.podcini.utils.showStackTrace
import android.content.ComponentName
import android.media.MediaCodecList
import android.os.Build
import android.service.quicksettings.TileService
import androidx.media3.common.Player
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

abstract class MediaPlayerBase {
    val context = getAppContext()

    var playerId: Int = -1

    private val currentPlayer = MutableStateFlow<Player?>(null)
    internal val attachedPlayer: kotlinx.coroutines.flow.StateFlow<Player?> get() = currentPlayer
    var castPlayer: Player?
        get() = currentPlayer.value
        set(value) { currentPlayer.value = value }

    var curState: CurrentState = CurrentState()

    private var oldStatus: PlayerStatus? = null

    internal var status = PlayerStatus.STOPPED

    val statusSimpleFlow = MutableStateFlow(PlayerStatusSimple.OTHER)
    val loadingFlow = MutableStateFlow(false)
    val playbackErrorFlow = MutableStateFlow(false)

    val isPlaying: Boolean
        get() = status == PlayerStatus.PLAYING
    val isPaused: Boolean
        get() = status == PlayerStatus.PAUSED
    val isPrepared: Boolean
        get() = status == PlayerStatus.PREPARED
    val isInitialized: Boolean
        get() = status == PlayerStatus.INITIALIZED
    val isStopped: Boolean
        get() = status == PlayerStatus.STOPPED
    val isError: Boolean
        get() = status == PlayerStatus.ERROR

    internal var isSkipping = false

    private var normalSpeed = 1.0f
    var isSpeedForward = false
    var isFallbackSpeed = false

    open val audioTracks: List<String> = listOf()

    private var autoSkippedFeedMediaId: String? = null

    private val startWhenPrepared = atomic(false)
    internal var isStartWhenPrepared: Boolean
        get() = startWhenPrepared.value
        set(s) {
            startWhenPrepared.value = s
        }

    var isStreaming = false
    var playingMuxedVideo = false
    val curLocales = mutableSetOf<String>()

    var widgetId: String = ""

    var audioSpecs: List<AudioSpec> = listOf()
    var videoSpecs: List<VideoSpec> = listOf()
    var muxedSpecs: List<VideoSpec> = listOf()

    var curAudioSpec: AudioSpec? = null
    var curVideoSpec: VideoSpec? = null
    var curMuxedSpec: VideoSpec? = null

    private var prevPosition: Int = -1
    private var samePositionCount: Int = 0

    var curSpeed: Float = SPEED_USE_GLOBAL
    val curPlayerSpeedFlow = MutableStateFlow(1f)
    var curPitch: Float = SPEED_USE_GLOBAL

    internal var prevMedia: Episode? = null

    var curMediaScope: CoroutineScope? = null

    val curMediaFlow = MutableStateFlow<Episode?>(null)

    var currentMediaType: MediaType? = MediaType.UNKNOWN

    val playingVideoFlow = MutableStateFlow(false)

    var curClient: SourceGatewayClient? = null

//    internal var videoSize: Pair<Int, Int>? = null
//    open val videoWidth: Int = 0
//    open val videoHeight: Int = 0

    val bufferedPercentFlow = MutableStateFlow(0)

    var skipSilence: Boolean? = null
    val bitrateFlow = MutableStateFlow(0)
    val resolutionFlow = MutableStateFlow("")
    val mimeTypeFlow = MutableStateFlow("")
    val channelCountFlow = MutableStateFlow(0)
    val shouldRepeatFlow = MutableStateFlow(false)
    val clipStartFlow = MutableStateFlow<Long?>(null)

    private var positionSaverJob: Job? = null
    private var bufferPollingJob: Job? = null

    private var positionSaverInterval: Long = MIN_POSITION_SAVER_INTERVAL.toLong()
    private var dataSourceJob: Job? = null

    var useLocales: Set<String> = setOf()
    var useLocale: String? = null
    var useCodex: String = "Any"
    var useABPS: Int = 0
    var useVCodex: String? = null
    var useResolution: String? = null

    val isPlayingVideoLocally: Boolean
        get() = when {
            isCasting -> false
            playbackService != null -> currentMediaType == MediaType.VIDEO
            else -> curMediaFlow.value?.mediaType == MediaType.VIDEO
        }

    fun toggleFallbackSpeed(speed: Float) {
        if (isSpeedForward) return
        if (isPlaying) {
            if (!isFallbackSpeed) {
                normalSpeed = getPlaybackSpeed()
                setPlaybackParams(speed)
            } else setPlaybackParams(normalSpeed)
            isFallbackSpeed = !isFallbackSpeed
        }
    }

    fun speedForward(speed: Float) {
        if (isFallbackSpeed) return
        if (!isSpeedForward) {
            normalSpeed = getPlaybackSpeed()
            setPlaybackParams(speed)
        } else setPlaybackParams(normalSpeed)
        isSpeedForward = !isSpeedForward
    }

    private var playlistOriginId: Long = -1L
    val currentQueueEntryId = MutableStateFlow(0L)

    fun selectQueueEntry(entryId: Long) {
        val entry = actQueueFlow.value.entries.firstOrNull { it.id == entryId } ?: return
        currentQueueEntryId.value = entry.id
        playlistOriginId = entry.originPlaylistId
        upsertBlk(actQueueFlow.value) {
            it.currentEntryId = entry.id
            it.currentEntryPosition = entry.position
        }
    }

    fun refreshPlaylistOrigin() {
        val queue = realm.query(ac.mdiq.podcini.storage.model.PlayQueue::class, "id == $0", actQueueFlow.value.id).first().find() ?: return
        val entry = queue.entries.firstOrNull { it.id == queue.currentEntryId && it.episodeId == curMediaFlow.value?.id }
            ?: queue.entries.firstOrNull { it.episodeId == curMediaFlow.value?.id }
        if (entry != null) selectQueueEntry(entry.id)
    }

    fun setAsCurMedia(episode: Episode?) {
        if (episode != null && episode.id == curMediaFlow.value?.id) return
        cancelClipRecording()
        curMediaScope?.cancel()
        val episode_ = if (episode != null) {
            val e = episodeById(episode.id)
            if (e == null) {
                val name = "Remote history"
                val f = allFeeds.firstOrNull { it.title == name } ?: upsertBlk(createSynthetic(0, name, true)) {}
                Logd(TAG) { "adding to feed Remote history ${f.id} ${episode.id} ${episode.title}" }
                episode.feedId = f.id
                upsertBlk(episode) { }
            } else e
        } else null
        when {
            episode_ != null -> {
                bitrateFlow.value = 0
                resolutionFlow.value = ""
                curMediaFlow.value = episode_
                refreshPlaylistOrigin()
                curClient = clientByEpisode(episode_)
                setAudioStream()
                useVCodex = null
                useResolution = null
                playingVideoFlow.value = (episode_.forceVideo || (episode_.feed?.videoModePolicy != VideoMode.AUDIO_ONLY && appPrefsFlow!!.value.videoPlaybackMode != VideoMode.AUDIO_ONLY.code && curVideoMode != VideoMode.AUDIO_ONLY && episode_.mediaType == MediaType.VIDEO))
                skipSilence = null
                shouldRepeatFlow.value = false
                curSpeed = SPEED_USE_GLOBAL
                Logd(TAG) { "setAsCurMedia start monitoring curMedia ${curMediaFlow.value?.title}" }
                curMediaScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
                curMediaScope!!.launch {
                    realm.query(Episode::class).query("id == $0", episode_.id).asFlow().map { it.list.firstOrNull() }.collect { curMediaFlow.value = it }

                }
            }
            else -> {
                curMediaFlow.value = null
                val finishedEntryId = currentQueueEntryId.value
                if (finishedEntryId != 0L) realm.writeBlocking {
                    query(ac.mdiq.podcini.storage.model.PlayQueue::class, "id == $0", actQueueFlow.value.id).first().find()?.let {
                        if (it.currentEntryId == finishedEntryId) it.currentEntryId = 0L
                    }
                }
                currentQueueEntryId.value = 0L
                saveCurState()
            }
        }

    }

    @Synchronized
    protected fun handlePlayerStatus(newStatus: PlayerStatus, media: Episode?) {
        Logd(TAG) { "handlePlayerStatus: Setting player statusFlow from $status to $newStatus ${media?.id} == ${prevMedia?.id}" }
        if (status == newStatus && media != null && media.id == prevMedia?.id) return
        //        showStackTrace()
        oldStatus = status
        status = newStatus
        if (newStatus == PlayerStatus.ERROR) playbackErrorFlow.value = true
        if (newStatus in listOf(PlayerStatus.ERROR, PlayerStatus.PREPARED, PlayerStatus.PLAYING)) loadingFlow.value = false
        if (newStatus == PlayerStatus.PLAYING) {
            playbackErrorFlow.value = false
            if (media != null) ac.mdiq.podcini.lyrics.LyricsRepository.playing(playerId, media)
        }
        statusSimpleFlow.value = PlayerStatusSimple.fromStatus(status)

        //        currentMediaType = mediaType
        Logd(TAG) { "handlePlayerStatus $status" }
        when {
            isInitialized -> saveCurState(media, newStatus)
            isPrepared -> {
                saveCurState(media, newStatus)
                if (media != null) runOnIOScope { try { loadChapters(media, false) } catch (e: Throwable) { LogsFor(TAG, media.id, e, "Error loading chapters for: ${media.title}") } }
            }
            isPaused -> saveCurState(status_ = newStatus)
            isStopped -> {}
            isPlaying -> {
                saveCurState(status_ = newStatus)
                // set sleep timer if auto-enabled
                fun isInTimeRange(from: Int, to: Int, current: Int): Boolean {
                    return when {
                        from < to -> current in from..<to
                        from <= current -> true
                        else -> current < to
                    }
                }
                var autoEnableByTime = true
                val fromSetting = SleepManager.autoEnableFrom
                val toSetting = SleepManager.autoEnableTo
                if (fromSetting != toSetting) autoEnableByTime = isInTimeRange(fromSetting, toSetting, Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).hour)
                if (oldStatus != null && sleepPrefs.AutoEnable && autoEnableByTime && SleepManager.sleepManager?.isActive != true) {
                    SleepManager.sleepManager?.setTimer(SleepManager.lastTimerValue.minutes.inWholeMilliseconds)
                    // TODO: what to do?
                    //                    EventFlow.postEvent(FlowEvent.MessageEvent(context.getString(R.string.sleep_timer_enabled_label), { sleepManager?.disableSleepTimer() }, context.getString(R.string.undo)))
                }
            }
            isError -> {
                saveCurState()
                pause(reinit = false)
            }
            else -> {}
        }
        TileService.requestListeningState(context, ComponentName(context, QuickSettingsTileService::class.java))
    }

    fun saveCurState(episode: Episode? = null, status_: PlayerStatus? = null) {
        Logd(TAG) { "savePlayerStatus episode ${episode?.id}" }
        when {
            episode == null && status_ != null -> {}
            episode == null || status_ == null -> runOnIOScope { upsert(curState) { it.curMediaId = 0L } }
            else -> {
                runOnIOScope { upsert(curState) {
                    it.curIsVideo = episode.mediaType == MediaType.VIDEO
                    it.curMediaId = episode.id
                } }
            }
        }
    }

    fun startPlaying(media_: Episode? = null) {
        Logd(TAG) { "startPlaying called" }
        if (curMediaFlow.value == null && media_ == null) {
            Logt(TAG, localizedString(R.string.message_startplaying_no_media_to_play))
            return
        }
        val media = media_ ?: curMediaFlow.value!!
        val needStreaming = media.availableLocalLocation == null
        if (needStreaming && !isStreamingCapable(media)) return
        prepareMedia(playable = media, streaming = needStreaming, startWhenPrepared = true, prepareImmediately = true, forceReset = true, doPostPlayback = false)
    }

    protected fun resetPosSaverInterval(speed: Float) {
        Logd(TAG) { "resetPosSaverInterval curMediaFlow.value: ${curMediaFlow.value?.title}" }
        curMediaFlow.value?.apply {
            Logd(TAG) { "resetPosSaverInterval speed: $speed duration: ${this.duration} ${(0.02 * this.duration / speed).toInt()}" }
            positionSaverInterval = if (appPrefsFlow!!.value.useAdaptiveProgressUpdate)
                (0.02 * duration / speed).toLong().coerceIn(MIN_POSITION_SAVER_INTERVAL.toLong(), 15_000L)
            else MIN_POSITION_SAVER_INTERVAL.toLong()
        }
    }

    @Synchronized
    private fun startPositionSaver() {
        cancelPositionSaver()
        bufferPollingJob = appMainScope.launch {
            while (isActive) {
                delay(MIN_POSITION_SAVER_INTERVAL.milliseconds)
                getPlayerBuffer()
            }
        }
        positionSaverJob = appMainScope.launch {
            while (isActive) {
                delay(positionSaverInterval.milliseconds)
                val position = getPlayerPosition()
                if (position < 0) continue
                Logd(TAG) { "positionSaverTick positionSaverInterval: $positionSaverInterval currentPosition: $position $prevPosition" }
                if (position != prevPosition) {
                    persistCurrentPosition(curMediaFlow.value, position)
                    // skip ending
                    val duration = getDuration()
                    val remainingTime = duration - position
                    val item = curMediaFlow.value ?: continue
                    val skipEnd = item.feed?.endingSkip ?: 0
                    val skipEndMS = skipEnd * 1000
                    //                  Logd(TAG) { "skipEndingIfNecessary: checking " + remainingTime + " " + skipEndMS + " speed " + currentPlaybackSpeed }
                    if (skipEnd > 0 && skipEndMS < duration && (remainingTime - skipEndMS < 0)) {
                        Logd(TAG) { "skipEndingIfNecessary: Skipping the remaining $remainingTime $skipEndMS" }
                        Logt(TAG, getAppContext().getString(R.string.pref_feed_skip_ending_toast, skipEnd))
                        autoSkippedFeedMediaId = item.identifyingValue
                        skip()
                        return@launch
                    }
                    prevPosition = position
                    samePositionCount = 0
                } else {
                    samePositionCount++
                    if (samePositionCount > 10 && castPlayer?.isPlaying != true) pause(false)
                }
            }
        }
        Logd(TAG) { "Started PositionSaver with interval: $positionSaverInterval" }
    }

    @Synchronized
    private fun cancelPositionSaver() {
        Logd(TAG) { "canelling PositionSaver" }
        bufferPollingJob?.cancel()
        bufferPollingJob = null
        positionSaverJob?.cancel()
        positionSaverJob = null
    }

    abstract fun getPlaybackSpeed(): Float

    fun getDuration(): Int = curMediaFlow.value?.duration ?: Episode.INVALID_TIME

    abstract fun getPlayerPosition(): Int

    open fun displayPosition(): Int = getPosition()

    fun getPosition(): Int {
        //        showStackTrace()
        if (castPlayer?.isPlaying == true && !status.isAtLeast(PlayerStatus.PREPARED)) Logt(TAG, localizedString(R.string.message_exoplayer_playbackstate_player_statusflow, (castPlayer?.playbackState).toString(), (status).toString()))
        var retVal = getPlayerPosition()
        if (retVal < 0 && curMediaFlow.value != null) retVal = curMediaFlow.value!!.position
        return retVal
    }

    open suspend fun getPlayerBuffer() {}

    open fun getSelectedAudioTrack(): Int = -1

    open fun resetPlayerAttributes() {}

    open fun createNativePlayer() {}

    @Throws(IllegalArgumentException::class, IllegalStateException::class)
    protected abstract suspend fun prepareDataSource(sameMedia: Boolean = false, audioOnly: Boolean = false)

    protected abstract fun prepareDataSource(mediaUrl: String, user: String?, password: String?)

    protected abstract fun setCastPlayImmediately()

    private fun prefSpeedPitchOf(media: Episode): Pair<Float, Float> {
        val feed = media.feed
        val music = media.libraryKind == "music"
        val speed = if (curSpeed != SPEED_USE_GLOBAL) curSpeed else if (music) 1f else feed?.playSpeed?.takeIf { it != SPEED_USE_GLOBAL } ?: appPrefsFlow!!.value.playbackSpeed
        val pitch = if (curPitch != SPEED_USE_GLOBAL) curPitch else if (music) 1f else feed?.playPitch?.takeIf { it != SPEED_USE_GLOBAL } ?: appPrefsFlow!!.value.playbackPitch
        return Pair(speed, pitch)
    }


    fun prepareMedia(playable: Episode, streaming: Boolean, startWhenPrepared: Boolean, prepareImmediately: Boolean, audioOnly: Boolean = false, forceReset: Boolean = false, doPostPlayback: Boolean = true, repeatItem: Boolean = false, queueEntryId: Long? = null) {
        Logd(TAG) { "prepareMedia statusFlow=${status} stream=$streaming startWhenPrepared=$startWhenPrepared prepareImmediately=$prepareImmediately forceReset=$forceReset ${playable.getEpisodeTitle()} " }
//        showStackTrace()
        if (!forceReset && playable.id == curMediaFlow.value?.id && isPlaying) {
            Logd(TAG) { "prepareMedia Method call was ignored: media file already playing." }
            return
        }
        playbackErrorFlow.value = false
        loadingFlow.value = true
        dataSourceJob?.cancel()
        if (curMediaFlow.value != null && curMediaFlow.value?.id != playable.id) {
            prevMedia = curMediaFlow.value
            if (doPostPlayback) {
                Logd(TAG) { "prepareMedia: curMediaFlow.value exist statusFlow=${status}" }
                Logd(TAG) { "prepareMedia starts new playable:${playable.id} curMediaFlow.value:${curMediaFlow.value!!.id} prevMedia:${prevMedia?.id}" }
                onPlaybackPause(curMediaFlow.value, getPlayerPosition())
                onPostPlayback(curMediaFlow.value!!, ended = false, skipped = true, playingNext = true)
            }
        }

        if (isCasting) setCastPlayImmediately()
        Logd(TAG) { "prepareMedia preparing for playable:${playable.id} ${playable.getEpisodeTitle()}" }
        if (playable.libraryKind != "music" && playable.playState < EpisodeState.PROGRESS.code) runOnIOScope { upsert(playable) { it.setPlayState(EpisodeState.PROGRESS) } }
        val sameMedia = playable.id == curMediaFlow.value?.id
        if (queueEntryId != null) selectQueueEntry(queueEntryId)
        setAsCurMedia(playable)
        if (forceReset) {
            curMediaFlow.value = episodeById(playable.id) ?: playable
            if (sameMedia) curClient = clientByEpisode(curMediaFlow.value!!)
        }
        Logd(TAG) { "prepareMedia media.forceVideo: ${curMediaFlow.value?.forceVideo}" }
        val localLocation = playable.availableLocalLocation
        this.isStreaming = localLocation == null
        currentMediaType = curMediaFlow.value!!.mediaType
//        videoSize = null
        resetPlayerAttributes()

        isStartWhenPrepared = startWhenPrepared
        prefSpeedPitchOf(curMediaFlow.value!!).let { (sp, pi)-> setPlaybackParams(sp, pi) }
        shouldRepeatFlow.value = repeatItem
        setRepeat(repeatItem)
        setSkipSilence()
        dataSourceJob = CoroutineScope(Dispatchers.Main).launch {
            try {
                when {
                    localLocation == null -> {
                        Logd(TAG) { "prepareMedia streamurl: ${curMediaFlow.value?.downloadUrl}" }
                        if (curMediaFlow.value?.availableRemoteLocation != null) prepareDataSource(sameMedia, audioOnly = audioOnly)
                        else throw IOException("episode downloadUrl is null or empty ${curMediaFlow.value?.title}")
                    }
                    else -> {
                        Logd(TAG) { "prepareMedia localMediaurl: ${curMediaFlow.value?.fileUrl}" }
                        if (localLocation != null) prepareDataSource(localLocation, null, null)
                        else throw IOException("Unable to read local file ${curMediaFlow.value?.fileUrl}")
                    }
                }
                withContext(Dispatchers.Main) {
                    handlePlayerStatus(PlayerStatus.INITIALIZED, curMediaFlow.value)
                    if (prepareImmediately) prepareInitialized()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                ac.mdiq.podcini.utils.UserError.Playback.report(TAG, "prepareMedia failed ${e.localizedMessage ?: ""}", cause = e, episodeId = curMediaFlow.value?.id)
                withContext(Dispatchers.Main) { handlePlayerStatus(PlayerStatus.ERROR, curMediaFlow.value) }
            } catch (e: IllegalStateException) {
                ac.mdiq.podcini.utils.UserError.Playback.report(TAG, "prepareMedia failed ${e.localizedMessage ?: ""}", cause = e, episodeId = curMediaFlow.value?.id)
                withContext(Dispatchers.Main) { handlePlayerStatus(PlayerStatus.ERROR, curMediaFlow.value) }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) { handlePlayerStatus(PlayerStatus.ERROR, curMediaFlow.value) }
                ac.mdiq.podcini.utils.UserError.Playback.report(TAG, "setDataSource error: [${e.localizedMessage}]", cause = e, episodeId = curMediaFlow.value?.id)
            } finally { }
        }
    }

    open fun shouldSetSource(): Boolean = true

    fun playPause() {
        Logd(TAG) { "playPause statusFlow: $status" }
        if (isPlaying) pause(reinit = false) else play()
    }

    fun play() {
        if (curMediaFlow.value == null) return
        if (isInitialized) {
            isStartWhenPrepared = true
            prepareInitialized()
            return
        }
        if (isStopped || isError) {
            if (dataSourceJob?.isActive != true) startPlaying()
            return
        }
        if (isPlaying) {
            if (shouldSetSource()) startPlaying() else castPlayer?.play()
            return
        }
        if (isPaused || isPrepared) {
            Logd(TAG) { "play() Resuming/Starting playback" }
            if (shouldSetSource()) setSource()
            val volAdpFac = if (curMediaFlow.value != null) curMediaFlow.value!!.feed?.volumeAdaptionSetting?.adaptionFactor ?: 1f else 1f
            setVolume(1.0f, 1.0f, volAdpFac)
            Logd(TAG) { "play(): position: ${curMediaFlow.value?.position}" }
            castPlayer?.play()
            setPlaybackParams()
            handlePlayerStatus(PlayerStatus.PLAYING, curMediaFlow.value)
            SleepManager.sleepManager?.restart()
        } else Logd(TAG) { "Call to play() was ignored because current state of PSMP object is $status" }
    }

    fun pause(reinit: Boolean) {
        if (isPlaying || isError) {
            Logd(TAG) { "Pausing playback $reinit" }
            castPlayer?.pause()
            handlePlayerStatus(PlayerStatus.PAUSED, curMediaFlow.value)
            if (isStreaming && reinit) reinit()
            cancelPositionSaver()
            isSpeedForward = false
            isFallbackSpeed = false
//            if (curMediaFlow.value != null) upsertBlk(curMediaFlow.value!!) { it.forceVideo = false }
        } else Logd(TAG) { "Ignoring call to pause: Player is in $status state" }
    }

    internal abstract fun setSource()

    internal fun prepareInitialized() {
        Logd(TAG) { "prepare Preparing media player: statusFlow: $status isStartWhenPrepared: $isStartWhenPrepared" }
        if (isInitialized) {
            // TODO: test
            setSource()
//            if (mediaType == MediaType.VIDEO) videoSize = Pair(videoWidth, videoHeight)
            handlePlayerStatus(PlayerStatus.PREPARED, curMediaFlow.value)
            if (isStartWhenPrepared) play()
        } else Logt(TAG, localizedString(R.string.message_prepare_call_ignored_with_statusflow, (status).toString()))
    }

    fun reinit() {
        Logd(TAG) { "reinit() called" }
        when {
            curMediaFlow.value != null -> prepareMedia(playable = curMediaFlow.value!!, streaming = isStreaming, startWhenPrepared = isStartWhenPrepared, prepareImmediately = false, forceReset = true, doPostPlayback = true)
            else -> Logd(TAG) { "Call to reinit: media and mediaPlayer were null, ignored" }
        }
    }

    fun seekTo(t_: Int) {
        var t = t_
        if (t < 0) t = 0
        Logd(TAG) { "seekTo() called $t statusFlow: $status" }
        when {
            isPlaying || isPaused || isPrepared -> {
                Logd(TAG) { "seekTo t: $t statusFlow: $status" }
                castPlayer?.seekTo(t.toLong())
                curMediaFlow.value?.let { m-> upsertBlk(m) { it.position = t } }
            }
            isInitialized -> {
                curMediaFlow.value?.let { m-> upsertBlk(m) { it.position = t } }
                isStartWhenPrepared = false
                prepareInitialized()
            }
            else -> {}
        }
    }

    fun seekDelta(delta: Int) {
        val curPosition = getPosition()
        if (curPosition != Episode.INVALID_TIME) seekTo(curPosition + delta)
        else LogeFor(TAG, curMediaFlow.value?.id, "seekDelta getPosition() returned INVALID_TIME in seekDelta")
    }

    abstract fun setPlaybackParams()

    abstract fun setPlaybackParams(speed: Float, pitch: Float = 0f)

    open fun setSkipSilence() {}

    fun setRepeat(repeat: Boolean) {
        shouldRepeatFlow.value = repeat
        castPlayer?.repeatMode = if (repeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    abstract fun setVolume(volumeLeft: Float, volumeRight: Float, adaptionFactor: Float = 1.0f)

    internal abstract fun playChime()

    internal abstract fun notifyWidget()

    private fun getNextInQueue(): ac.mdiq.podcini.storage.model.QueueEntry? {
        val queue = realm.query(ac.mdiq.podcini.storage.model.PlayQueue::class, "id == $0", actQueueFlow.value.id).first().find() ?: return null
        val entries = queue.entries
        val index = entries.indexOfFirst { it.id == currentQueueEntryId.value }
        val repeatStart = entries.firstOrNull {
            queue.linkedPlaylistId == -1L || it.originPlaylistId != queue.linkedPlaylistId || it.episodeId in queue.playlistSourceIds
        }?.takeIf { queue.repeatQueue }
        return if (index >= 0) entries.getOrNull(index + 1) ?: repeatStart
        else entries.firstOrNull { it.position > queue.currentEntryPosition } ?: repeatStart
    }

    internal fun endPlayback(hasEnded: Boolean, wasSkipped: Boolean, shouldContinue: Boolean = true) {
        showStackTrace()
        if (curMediaFlow.value == null) {
            Logd(TAG) { "endPlayback curMediaFlow.value is null, return" }
            return
        }
        val position = getPosition()
        val currentMedia = upsertBlk(curMediaFlow.value!!) {
            if (position >= 0) upsertDB(it, position)
        }
        Logd(TAG) { "endPlayback hasEnded=$hasEnded wasSkipped=$wasSkipped shouldContinue=$shouldContinue ${curMediaFlow.value?.title}" }

        fun stopPlayer() {
            Logd(TAG) { "endPlayback stopPlayer is called" }
            curSpeed = SPEED_USE_GLOBAL
            cancelPositionSaver()
            setAsCurMedia(null)
            castPlayer?.stop()
            handlePlayerStatus(PlayerStatus.STOPPED, null)
        }

        when {
            shouldContinue -> {
                // Load next episode if previous episode was in the queue and if there is an episode in the queue left.
                // Continue in queue order until the queue ends.
                val nextEntry = getNextInQueue()
                val nextMedia = nextEntry?.let { episodeById(it.episodeId) }
                if (nextMedia == null) {
                    onPostPlayback(currentMedia, hasEnded, wasSkipped, false)
                    stopPlayer()
                } else {
                    Logd(TAG) { "endPlayback has nextMedia. statusFlow: $status ${nextMedia.title}" }
                    val wasPlayng = isPlaying
                    if (!isCasting) pause(false)
//                    if (wasSkipped) handlePlayerStatus(PlayerStatus.INDETERMINATE, null)
                    curSpeed = SPEED_USE_GLOBAL
                    cancelPositionSaver()
                    Logd(TAG) { "endPlayback useRingTone: ${appPrefsFlow!!.value.useRingTone} ringToneUriString: ${appPrefsFlow!!.value.ringToneUriString}" }
                    if (appPrefsFlow!!.value.useRingTone && !appPrefsFlow!!.value.ringToneUriString.isNullOrBlank() && (nextMedia.feed?.audioType != AudioType.MUSIC.code || !appPrefsFlow!!.value.disableRingToneOnMusic)) playChime()

                    val needStreaming = nextMedia.availableLocalLocation == null
                    if (needStreaming) {
                        if (!isStreamingCapable(nextMedia) || !ac.mdiq.podcini.utils.NetworkUtils.isStreamingAllowed) {
                            playbackErrorFlow.value = true
                            loadingFlow.value = false
                            onPostPlayback(currentMedia, hasEnded, wasSkipped, false)
                            selectQueueEntry(nextEntry!!.id)
                            setAsCurMedia(nextMedia)
                            handlePlayerStatus(PlayerStatus.ERROR, nextMedia)
                            return
                        }
                    }
                    onPostPlayback(currentMedia, hasEnded, wasSkipped, true)
                    val next = episodeById(nextMedia.id) ?: nextMedia
                    val toPlay = if (next.libraryKind == "music") upsertBlk(next) { it.position = 0 } else next
                    prepareMedia(playable = toPlay, streaming = needStreaming, startWhenPrepared = wasPlayng, prepareImmediately = wasPlayng, doPostPlayback = false, forceReset = nextMedia.id == currentMedia.id, queueEntryId = nextEntry!!.id)
                    if (widgetId.isNotEmpty()) notifyWidget()
                }
            }

            isPlaying -> {
                // TODO: likely not reached?
                Logd(TAG) { "endPlayback isPlaying" }
                onPlaybackPause(currentMedia, position)
            }

            else -> {
                Logd(TAG) { "endPlayback else" }
                onPostPlayback(currentMedia, hasEnded, wasSkipped, false)
                stopPlayer()
            }
        }
    }

    abstract fun shutdown()

    open fun setAudioTrack(track: Int) {}

    fun skip(force: Boolean = false) {
//        in first second of playback, ignoring skip
        if (!force && getPosition() < 1000) return
        isSkipping = true
        endPlayback(hasEnded = false, wasSkipped = force || !shouldRepeatFlow.value)
    }

    protected fun positionWithRewind(currentPosition: Int, lastPlayedTime: Long): Int {
        if (currentPosition > 0 && lastPlayedTime > 0) {
            val elapsedTime = nowInMillis() - lastPlayedTime
            val rewindTime: Long = when {
                elapsedTime > 1.days.inWholeMilliseconds -> 20.seconds.inWholeMilliseconds
                elapsedTime > 1.hours.inWholeMilliseconds -> 10.seconds.inWholeMilliseconds
                elapsedTime > 1.minutes.inWholeMilliseconds -> 3.seconds.inWholeMilliseconds
                else -> 0L
            }
            val newPosition = currentPosition - rewindTime.toInt()
            return if (newPosition > 0) newPosition else currentPosition
        } else return currentPosition
    }

    private var activeEpisodeId: Long? = null
    private var segmentStartedMs = 0L

    protected fun onPlaybackStart(playable: Episode, position: Int) {
        activeEpisodeId = playable.id
        segmentStartedMs = android.os.SystemClock.elapsedRealtime()
        Logd(TAG) { "onPlaybackStart ${playable.title}" }
        Logd(TAG) { "onPlaybackStart position: $position delayInterval: $positionSaverInterval" }
        upsertBlk(playable) {
            if (position >= 0) it.position = position
            it.setPlaybackStart(trackHistory = it.libraryKind != "music")
        }
        val introMs = (playable.feed?.introSkip ?: 0) * 1000
        if (position == 0 && introMs > 0 && getDuration() !in 1..introMs) {
            seekTo(introMs)
            LogtFor(TAG, playable.id, context.getString(R.string.pref_feed_skip_intro_toast, introMs / 1000))
        }
        prevPosition = Episode.INVALID_TIME
        samePositionCount = 0
        startPositionSaver()
    }

    protected fun onPlaybackPause(playable: Episode?, position: Int) {
        Logd(TAG) { "onPlaybackPause $position ${playable?.title}" }
        cancelPositionSaver()
        if (playable == null || activeEpisodeId != playable.id) return
        val saved = persistCurrentPosition(playable, position)
        activeEpisodeId = null
        saved?.takeUnless { it.libraryKind == "music" }?.let { SynchronizationQueueSink.enqueueEpisodePlayedIfSyncActive(it, it.hasAlmostEnded()) }
    }

    private fun onPostPlayback(playable: Episode, ended: Boolean, skipped: Boolean, playingNext: Boolean) {
        Logd(TAG) { "onPostPlayback(): ended=$ended skipped=$skipped playingNext=$playingNext media=${playable.getEpisodeTitle()}" }
        activeEpisodeId = null
        val completedOrigin = playlistOriginId
        if (playable.libraryKind == "music") {
            if (ended || playingNext) upsertBlk(playable) { it.position = 0 }
            if (ended && !skipped) runOnIOScope { completePlaylistItem(playable.id, completedOrigin) }
            return
        }
        val entries = actQueueFlow.value.entries
        val currentIndex = entries.indexOfFirst { it.id == currentQueueEntryId.value }
        val queuedAgain = entries.drop(currentIndex + 1).any { it.episodeId == playable.id } || actQueueFlow.value.repeatQueue
        val autoSkipped = autoSkippedFeedMediaId != null && autoSkippedFeedMediaId == playable.identifyingValue
        if (autoSkipped) autoSkippedFeedMediaId = null
        var completed = ended
        var markPlayed = false
        var playbackStartPosition = playable.startPosition
        // Commit before changing media. A Realm flow may still contain the pre-pause snapshot.
        var item = upsertBlk(playable) {
            playbackStartPosition = it.startPosition
            val smartMarkAsPlayed = it.hasAlmostEnded()
            completed = ended || smartMarkAsPlayed
            markPlayed = completed || autoSkipped || (skipped && !appPrefsFlow!!.value.skipKeepsEpisode)
            if (it.playState == EpisodeState.FOREVER.code) it.repeatTime = it.repeatInterval + nowInMillis()
            if (ended) it.recordPlaybackProgress(it.position, appPrefsFlow!!.value.completionPercent, ended = true)
            it.startTime = 0
            it.startPosition = if (completed) -1 else it.position
            if (markPlayed) {
                val keepState = it.playState == EpisodeState.FOREVER.code ||
                    (it.playState == EpisodeState.AGAIN.code && nowInMillis() - it.playStateSetTime < it.duration)
                val resumePosition = it.position
                if (!keepState && it.playState != EpisodeState.PLAYED.code) it.setPlayState(EpisodeState.PLAYED)
                if (!completed) it.position = resumePosition
                if (ended || (skipped && smartMarkAsPlayed)) it.position = 0
                if (completed) it.playbackCompletionTime = nowInMillis()
            }
        }
        if (completed && !skipped) runOnIOScope { completePlaylistItem(playable.id, completedOrigin) }
        SynchronizationQueueSink.enqueueEpisodePlayedIfSyncActive(unmanaged(item).apply { startPosition = playbackStartPosition }, completed)
        if (markPlayed) runOnIOScope {
            val action = item.feed?.autoDeleteAction
            val shouldAutoDelete = action == AutoDeleteAction.ALWAYS ||
                (action == AutoDeleteAction.GLOBAL && item.feed != null && allowForAutoDelete(item.feed!!))
            val isDeletable = !appPrefsFlow!!.value.favoriteKeepsEpisode ||
                (item.rating < Rating.GOOD.code && item.playState != EpisodeState.AGAIN.code && item.playState != EpisodeState.FOREVER.code)
            if (shouldAutoDelete && isDeletable && !queuedAgain) {
                if (!item.fileUrl.isNullOrBlank()) item = deleteMedia(item)
            }
        }
    }

    private fun persistCurrentPosition(playable: Episode?, position: Int): Episode? {
        if (playable == null || playable.id != activeEpisodeId || position < 0) return null
        val saved = upsertBlk(playable) { upsertDB(it, position) }
        prevPosition = position
        return saved
    }

    protected fun onPlaybackSeek(media: Episode, from: Int, to: Int) {
        if (to < 0) return
        val active = activeEpisodeId == media.id
        upsertBlk(media) {
            if (active && from >= 0) upsertDB(it, from)
            it.position = to
            if (active) it.setPlaybackStart(trackHistory = it.libraryKind != "music")
        }
        if (active) segmentStartedMs = android.os.SystemClock.elapsedRealtime()
    }

    private fun upsertDB(it: Episode, position: Int) {
        if (activeEpisodeId != it.id) return
        it.recordPlaybackProgress(position, appPrefsFlow!!.value.completionPercent,
            elapsedMs = android.os.SystemClock.elapsedRealtime() - segmentStartedMs)
    }

    fun setAudioStream(locale: String? = null, codec: String = "Any", aveBitrate: Int = 0) {
        Logd(TAG) { "setAudioStream: locale: $locale codec: $codec averageBitrate: $aveBitrate" }
        useLocale = locale
        useCodex = codec
        useABPS = aveBitrate
    }

    internal fun chooseAudioSpec(audioSpecs: List<AudioSpec>, media: Episode): AudioSpec? {
        val asl = mutableListOf<AudioSpec>()
//        Logd(TAG) { "useLocale: $useLocale useCodex: $useCodex useABPS: $useABPS audioIndex: $audioIndex" }
        Logd(TAG) { "setAudioSpec media.feed?.preferredLnaguages: [${media.feed?.preferredLnaguages?.joinToString()}]" }
        Logd(TAG) { "setAudioSpec appAttribs.langsPreferred: [${appAttribsFlow!!.value.langsPreferred.joinToString()}]" }
        useLocales = media.feed?.preferredLnaguages?.ifEmpty { appAttribsFlow!!.value.langsPreferred }?.ifEmpty { setOf("en-US", "en-GB", "en") } ?: setOf("en-US", "en-GB", "en")
        Logd(TAG) { "setAudioSpec useLocales: ${useLocales.joinToString()}" }
        curLocales.clear()
        for (s in audioSpecs) {
            Logd(TAG) { "setAudioSpec s.audioLocale [${s.audioLocale}] ${s.codec} ${s.averageBitrate}" }
            curLocales.add(s.audioLocale ?: "")
            if ((useCodex == "Any" || s.codec == useCodex) && (useABPS == 0 || s.averageBitrate == useABPS)) {
                when {
                    s.audioLocale == null -> asl.add(s)
                    useLocale != null -> if (s.audioLocale == useLocale) asl.add(s)
                    s.audioLocale in useLocales -> asl.add(s)
                }
            }
        }
        Logd(TAG) { "setAudioSpec langset: [${curLocales.joinToString()}]" }
        if (curLocales.isNotEmpty()) {
            runOnIOScope {
                if (media.feed != null && !media.feed!!.langSet.containsAll(curLocales)) upsert(media.feed!!) { it.langSet.addAll(curLocales) }
                if (!appAttribsFlow!!.value.langSet.containsAll(curLocales)) upsertBlk(appAttribsFlow!!.value) { it.langSet.addAll(curLocales) }
            }
        }
        Logd(TAG) { "setAudioSpec asl: ${asl.size}" }
        if (asl.isEmpty()) {
            Loge(TAG, localizedString(R.string.message_setaudiospec_eligible_audio_stream_list_is_empty_navailable_langu, (curLocales.joinToString()).toString(), (useLocales.joinToString()).toString()))
            bitrateFlow.value = 0
            resolutionFlow.value = ""
            return null
        }

        if (useABPS > 0) {
            val audioSpec = asl.filter { it.averageBitrate == useABPS }.filter { if (useCodex != "Any") it.codec == useCodex else true }.firstOrNull { if (useLocale != null) it.audioLocale == useLocale else true }
            if (audioSpec != null) {
                bitrateFlow.value = audioSpec.bitrate
                return audioSpec
            } else Logt(TAG, localizedString(R.string.message_setaudiospec_requested_audio_doesn_t_exist_getting_one_based_on_s, (useLocale).toString(), (useCodex).toString(), (useABPS).toString()))
        }

        val prefLowQualityMedia: Boolean = appPrefsFlow!!.value.lowQualityOnMobile
        val audioIndex =
            if (networkMonitor.isNetworkRestricted && prefLowQualityMedia && media.feed?.audioQualitySetting == AVQuality.GLOBAL) 0
            else {
                when (media.feed?.audioQualitySetting) {
                    AVQuality.LOW -> 0
                    AVQuality.MEDIUM -> asl.size / 2
                    AVQuality.HIGH -> asl.size - 1
                    else -> {
                        when (appPrefsFlow!!.value.audioQuality) {
                            AVQuality.LOW.code -> 0
                            AVQuality.MEDIUM.code -> asl.size / 2
                            AVQuality.HIGH.code -> asl.size - 1
                            else -> asl.size - 1
                        }
                    }
                }
            }

        for (a in asl) Logd(TAG) { "setAudioSpec asl: bitrateFlow.value: ${a.bitrate} averageBitrate: ${a.averageBitrate} delivery: ${a.deliveryMethod}  codec: ${a.codec} audioLocale: ${a.audioLocale.toString()} id: ${a.audioTrackId} name: ${a.audioTrackName} format: ${a.format} ${a.url}" }

        val audioSpec = if (audioIndex >= 0 && audioIndex < asl.size) asl[audioIndex] else null
        bitrateFlow.value = audioSpec?.bitrate ?: 0
        Logd(TAG) { "setAudioSpec use audio quality: ${audioSpec?.bitrate} forceVideo: ${media.forceVideo}" }
        Logd(TAG) { "setAudioSpec: ${audioSpec?.url}" }
        return audioSpec
    }

    internal fun chooseVideoSpec(videoSpecs: List<VideoSpec>, media: Episode): VideoSpec {
        if (useResolution != null || useVCodex != null) {
            val videoSpec = when {
                useVCodex == null ->  videoSpecs.firstOrNull { it.resolution == useResolution }
                useResolution == null -> videoSpecs.firstOrNull { it.codec == useVCodex }
                else -> videoSpecs.firstOrNull { it.codec == useVCodex && it.resolution == useResolution }
            }
            if (videoSpec != null) {
                resolutionFlow.value = videoSpec.resolution ?: ""
                Logd(TAG) { "setVideoSpec use video quality: ${videoSpec.resolution}" }
                return videoSpec
            } else Logt(TAG, localizedString(R.string.message_setvideospec_requested_video_with_and_doesn_t_exist_getting_one_b, (useVCodex).toString(), (useResolution).toString()))
        }
        val videoIndex =
            if (networkMonitor.isNetworkRestricted && appPrefsFlow!!.value.lowQualityOnMobile && media.feed?.videoQualitySetting == AVQuality.GLOBAL) 0
            else {
                when (media.feed?.videoQualitySetting) {
                    AVQuality.LOW -> 0
                    AVQuality.MEDIUM -> videoSpecs.size / 2
                    AVQuality.HIGH -> videoSpecs.size - 1
                    else -> {
                        when (appPrefsFlow!!.value.videoQuality) {
                            AVQuality.LOW.code -> 0
                            AVQuality.MEDIUM.code -> videoSpecs.size / 2
                            AVQuality.HIGH.code -> videoSpecs.size - 1
                            else -> 0
                        }
                    }
                }
            }

        for (i in videoSpecs.indices) Logd(TAG) { "setVideoSpec $i ${videoSpecs[i].bitrate} ${videoSpecs[i].fps} ${videoSpecs[i].codec} ${videoSpecs[i].deliveryMethod} ${videoSpecs[i].resolution} ${videoSpecs[i].url}" }

        val videoSpec = videoSpecs[videoIndex]
        resolutionFlow.value = videoSpec.resolution ?: ""
        Logd(TAG) { "setVideoSpec use video quality: ${videoSpec.resolution}" }
        return videoSpec
    }

    open fun cancelClipRecording() { clipStartFlow.value = null }

    abstract fun recordClip(startPositionMs: Long, endPositionMs: Long? = null)

    open fun onDestroy() {
        if (activeEpisodeId != null) onPlaybackPause(curMediaFlow.value, getPlayerPosition())
        currentMediaType = MediaType.UNKNOWN
        cancelPositionSaver()
        shutdown()
    }

    fun isCurrentlyPlaying(media: Episode?): Boolean {
        return media != null && curMediaFlow.value?.id == media.id && PlaybackService.isRunning && isPlaying
    }

    fun onSleepTimerUpdate(event: FlowEvent.SleepTimerUpdatedEvent) {
        when {
            event.isOver -> {
                Logd(TAG) { "sleep timer is over" }
                pause(reinit = false)
                setVolume(1.0f, 1.0f)
            }
            event.getTimeLeft() < SleepManager.SLEEP_TIMER_ENDING_THRESHOLD -> {
                val multiplicators = floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f, 0.3f, 0.3f, 0.4f, 0.4f, 0.5f, 0.5f, 0.6f, 0.6f, 0.7f, 0.7f, 0.8f, 0.8f, 0.9f, 0.9f)
                val multiplicator = multiplicators[min(multiplicators.size - 1, (event.getTimeLeft().toInt() / 1000))]
                Logd(TAG) { "onSleepTimerAlmostExpired: $multiplicator" }
                setVolume(multiplicator, multiplicator)
            }
            event.isCancelled -> setVolume(1.0f, 1.0f)
        }
    }

    fun onEpisodeMediaEvent(event: FlowEvent.EpisodeMediaEvent) {
        if (event.action == FlowEvent.EpisodeMediaEvent.Action.REMOVED) {
            for (e in event.episodes) {
                if (e.id == curMediaFlow.value?.id) {
                    setAsCurMedia(e)  // TODO: seems having no effect
                    endPlayback(hasEnded = false, wasSkipped = true)
                    break
                }
            }
        }
    }

    companion object {
        private val TAG: String = MediaPlayerBase::class.simpleName ?: "Anonymous"

        private const val MIN_POSITION_SAVER_INTERVAL: Int = 5000   // in millisoconds

        var handleAudioFocus: Boolean = true    // TODO: this likely not needed

        val hardwareVp9 by lazy { supportsHardwareVp9() }
        val hardwareAv1 by lazy { supportsHardwareAv1() }
        val hardwareHevc by lazy { supportsHardwareHevc() }
        val hardwareAvc by lazy { supportsHardwareAvc() }

        fun isStreamingCapable(media: Episode): Boolean {
//            showStackTrace()
            if (!isNetworkUrl(media.availableRemoteLocation)) {
                ac.mdiq.podcini.utils.UserError.Playback.report(TAG, "No playable location", episodeId = media.id)
                return false
            }
            if (!networkMonitor.isConnected) {
                ac.mdiq.podcini.utils.UserError.Offline.report(TAG, "Streaming requested without a connection")
                return false
            }
            return true
        }

        private fun supportsHardwareDecoder(mimeType: String): Boolean {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            return codecList.codecInfos.any { codec ->
                if (codec.isEncoder) return@any false
                if (!codec.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }) return@any false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)  codec.isHardwareAccelerated
                else !codec.name.startsWith("OMX.google.", ignoreCase = true) && !codec.name.startsWith("c2.android.", ignoreCase = true)
            }
        }

        fun supportsHardwareVp9(): Boolean = supportsHardwareDecoder("video/x-vnd.on2.vp9")

        fun supportsHardwareAv1(): Boolean = supportsHardwareDecoder("video/av01")

        fun supportsHardwareHevc(): Boolean = supportsHardwareDecoder("video/hevc")

        fun supportsHardwareAvc(): Boolean = supportsHardwareDecoder("video/avc")
    }
}
