package ac.mdiq.podcini.playback

import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.R
import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.playback.Media3Player.Companion.getCache
import ac.mdiq.podcini.playback.Media3Player.Companion.simpleCache
import ac.mdiq.podcini.playback.MediaPlayerBase.Companion.isStreamingCapable
import ac.mdiq.podcini.playback.SleepManager.Companion.sleepManager
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PlaybackStarter(private val media: Episode, private val queueEntryId: Long? = null) {
    private val TAG = "PlaybackStarter"

    private var startImmediately = true
    private var audioOnly = false
    private var repeat: Boolean? = null

    private var widgetId: String = ""

    fun setAudioOnly(): PlaybackStarter {
        audioOnly =  true
        return this
    }

    fun setStartNow(start: Boolean): PlaybackStarter {
        startImmediately = start
        return this
    }

    fun setToRepeat(repeat_: Boolean): PlaybackStarter {
        repeat = repeat_
        return this
    }

    fun setWidgetId(widgetId: String): PlaybackStarter {
        this.widgetId = widgetId
        return this
    }

    fun start(playerId: Int = 0) {
        if (!actQueueFlow.value.contains(media)) {
            runOnIOScope {
                prepareStandalonePlayback(media)
                withContext(Dispatchers.Main) { start(playerId) }
            }
            return
        }
        Logd(TAG) { "start PlaybackService.isRunning: ${PlaybackService.isRunning}" }
//        showStackTrace()
        ensureAController()

        if (forcePlaybackReset && simpleCache != null) getCache().removeResource(media.id.toString())

        fun processTask() {
            val player = theatres[playerId].mPlayerFlow.value
            if (player == null) {
                Loge(TAG, localizedString(R.string.message_processtask_mplayerflow_value_null))
                return
            }
            val newOccurrence = queueEntryId != null && queueEntryId != player.currentQueueEntryId.value
            val sameTrack = player.curMediaFlow.value?.id == media.id
            val sameMedia = !forcePlaybackReset && sameTrack && !newOccurrence
            val latest = episodeById(media.id) ?: media
            val selected = if (latest.libraryKind == "music" && (newOccurrence || !sameTrack))
                upsertBlk(latest) { it.position = 0 } else latest
            val shouldStreamThisTime = selected.availableLocalLocation == null
            if (shouldStreamThisTime && !isStreamingCapable(selected)) {
                player.playbackErrorFlow.value = true
                player.loadingFlow.value = false
                return
            }
            Logd(TAG) { "aCtrlFuture: ${aCtrlFuture != null} player status: ${player.status}" }
            val repeatItem = repeat ?: (sameMedia && player.shouldRepeatFlow.value)
            player.setRepeat(repeatItem)
            Logd(TAG) { "start: statusFlow: ${player.status} sameMedia: $sameMedia" }
            if (sameMedia) player.refreshPlaylistOrigin()
            player.isStreaming = shouldStreamThisTime
            player.widgetId = widgetId
            val playing = player.isPlaying
            val ready = player.isPaused || player.isPrepared
            when {
                sameMedia && playing -> if (startImmediately && player.castPlayer?.isPlaying != true) player.play()
                sameMedia && ready -> {
                    if (startImmediately) player.play()
                }
                else -> {
                    if (playing) player.pause(false)
                    if (playing || ready) player.isSkipping = true
                    player.prepareMedia(selected, shouldStreamThisTime, startWhenPrepared = startImmediately,
                        prepareImmediately = true, audioOnly = audioOnly, forceReset = forcePlaybackReset || newOccurrence,
                        repeatItem = repeatItem, queueEntryId = queueEntryId)
                }
            }
            if (!sameMedia || !playing) sleepManager?.restart()
            forcePlaybackReset = false
        }
        val future = aCtrlFuture ?: return
        fun connected() {
            if (future !== aCtrlFuture || runCatching { future.get() }.getOrNull()?.isConnected != true) return
            PlaybackService.playbackService?.whenPlaybackReady { processTask() }
        }
        if (future.isDone) connected()
        else future.addListener({ connected() }, androidx.core.content.ContextCompat.getMainExecutor(
            ac.mdiq.podcini.PodciniApp.getAppContext()))
    }
}
