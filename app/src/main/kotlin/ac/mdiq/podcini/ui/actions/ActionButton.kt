package ac.mdiq.podcini.ui.actions

import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.storage.database.availableRemoteLocation
import ac.mdiq.podcini.storage.database.availableLocalLocation
import ac.mdiq.podcini.utils.UserError
import ac.mdiq.podcini.R
import ac.mdiq.podcini.sourcing.download.DownloadRequest.Companion.requestFor
import ac.mdiq.podcini.sourcing.download.Downloader.Companion.downloaderFor
import ac.mdiq.podcini.sourcing.download.EpisodeAdrDLManager
import ac.mdiq.podcini.sourcing.download.EpisodeDLManager.Companion.updateDB
import ac.mdiq.podcini.utils.NetworkUtils
import ac.mdiq.podcini.utils.NetworkUtils.mobileAllowEpisodeDownload
import ac.mdiq.podcini.utils.NetworkUtils.networkMonitor
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.activeTheatresCount
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.playback.MediaPlayerBase.Companion.handleAudioFocus
import ac.mdiq.podcini.playback.TTSEngine
import ac.mdiq.podcini.playback.TTSEngine.doTTS
import ac.mdiq.podcini.playback.TTSEngine.doTTSNow
import ac.mdiq.podcini.playback.TTSEngine.ensureTTS
import ac.mdiq.podcini.playback.TTSEngine.tts
import ac.mdiq.podcini.playback.TTSEngine.ttsJob
import ac.mdiq.podcini.playback.TTSEngine.ttsTmpFiles
import ac.mdiq.podcini.playback.isCurMedia
import ac.mdiq.podcini.playback.isPlaying
import ac.mdiq.podcini.playback.PlaybackService
import ac.mdiq.podcini.sourcing.clientByEpisode
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.deleteEpisodesWarnLocalRepeat
import ac.mdiq.podcini.storage.database.isMediaDownloadable
import ac.mdiq.podcini.storage.database.prefStreamOverDownload
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.tmpQueue
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.specs.MediaType
import ac.mdiq.podcini.storage.specs.VideoMode
import ac.mdiq.podcini.storage.utils.toUF
import ac.mdiq.podcini.ui.compose.CommonConfirmAttrib
import ac.mdiq.podcini.ui.compose.commonConfirms
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.curVideoMode
import ac.mdiq.podcini.ui.screens.psState
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import ac.mdiq.podcini.utils.LogeFor
import ac.mdiq.podcini.utils.openInSystemDefault
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.runBlocking

internal val Episode.singlePlaybackType: ButtonTypes?
    get() = when {
        availableLocalLocation != null -> ButtonTypes.PLAY_ONE
        availableRemoteLocation != null -> ButtonTypes.STREAM_ONE
        else -> null
    }

internal val Episode.hasReadableText: Boolean
    get() = !description.isNullOrBlank() || !transcript.isNullOrBlank()

class ActionButton(var item: Episode, val feed: Feed? = null, val preferSingle: Boolean = false, typeInit: ButtonTypes = ButtonTypes.NULL) {
    private val TAG = this::class.simpleName ?: "ActionButton"

    private var playerId = 0

    private var _type = mutableStateOf(typeInit)
    var type: ButtonTypes
        get() = _type.value
        set(value) {
//            Logd(TAG) { "set ButtonTypes to $value" }
            _type.value = value
            label = value.labelRes
            drawable = value.drawable
        }

    var typeToCancel: ButtonTypes = ButtonTypes.DOWNLOAD

    var processing = mutableIntStateOf(-1)

    var speaking = mutableStateOf(false)

    var label by mutableIntStateOf(typeInit.labelRes)
    var drawable by mutableIntStateOf(typeInit.drawable)

    init {
        if (type == ButtonTypes.NULL) {
//            if (feed?.prefActionType !in playActions.map { it.name })
//                try { type = ButtonTypes.valueOf(feed!!.prefActionType!!) } catch (e: Throwable) { Loge(TAG, "error in getting feed prefActionType: ${feed?.prefActionType}") }
//            else update(item)
            update(item)
        }
    }

    var queueEntryId: Long? = null

    var beforePlayback: (suspend () -> Unit)? = null

    fun onClick(sessionPrepared: Boolean = false) {
        if (type in listOf(ButtonTypes.PLAY, ButtonTypes.PLAY_ONE, ButtonTypes.PLAY_REPEAT, ButtonTypes.PLAY_LOCAL) && item.availableLocalLocation == null) {
            if (item.availableRemoteLocation == null) {
                UserError.Playback.report(TAG, getAppContext().getString(R.string.error_file_not_found) + ": ${item.title}")
                return
            }
            type = when (type) { ButtonTypes.PLAY_ONE -> ButtonTypes.STREAM_ONE; ButtonTypes.PLAY_REPEAT -> ButtonTypes.STREAM_REPEAT; else -> ButtonTypes.STREAM }
        }
        val startsPlayback = type in playActions || type in streamActions || type == ButtonTypes.PLAY_LOCAL
        if (startsPlayback && !sessionPrepared) {
            val callback = beforePlayback
            beforePlayback = null
            val chosenType = type
            val chosenItem = item
            val single = type in listOf(ButtonTypes.PLAY_ONE, ButtonTypes.STREAM_ONE, ButtonTypes.PLAY_REPEAT, ButtonTypes.STREAM_REPEAT)
            fun startAuthorized() {
                runOnIOScope {
                    if (!single) callback?.invoke()
                    if (single || !actQueueFlow.value.contains(chosenItem)) ac.mdiq.podcini.storage.database.replaceListeningQueue(ac.mdiq.podcini.storage.database.capturePlaybackSnapshot(listOf(chosenItem)), chosenItem.id, chosenItem.title.orEmpty(), continuous = !single)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { item = chosenItem; type = chosenType; onClick(true) }
                }
            }
            if (item.availableLocalLocation == null && !NetworkUtils.isStreamingAllowed) {
                val context = getAppContext()
                commonConfirms.add(CommonConfirmAttrib(
                    title = context.getString(R.string.stream_label), message = context.getString(R.string.confirm_mobile_streaming_notification_message),
                    confirmRes = R.string.confirm_mobile_streaming_button_always, cancelRes = R.string.cancel_label, neutralRes = R.string.confirm_mobile_streaming_button_once,
                    onConfirm = { NetworkUtils.mobileAllowStreaming = true; startAuthorized() }, onNeutral = { startAuthorized() }))
            } else startAuthorized()
            return
        }

        val context = getAppContext()
        handleAudioFocus = true
        fun fileNotExist(): Boolean {
            if (item.availableLocalLocation == null) {
                UserError.Playback.report(TAG, context.getString(R.string.error_file_not_found) + ": ${item.title}")
                return true
            }
            return false
        }
        fun askToStream(stream: ()->Unit) {
            if (!sessionPrepared && !NetworkUtils.isStreamingAllowed) {
                commonConfirms.add(CommonConfirmAttrib(
                    title = context.getString(R.string.stream_label),
                    message = context.getString(R.string.confirm_mobile_streaming_notification_message),
                    confirmRes = R.string.confirm_mobile_streaming_button_always,
                    cancelRes = R.string.cancel_label,
                    neutralRes = R.string.confirm_mobile_streaming_button_once,
                    onConfirm = {
                        NetworkUtils.mobileAllowStreaming = true
                        stream()
                    },
                    onNeutral = { stream() }))
                return
            } else stream()
        }
        fun askForPlayer(play: (Int)->Unit) {
            commonConfirms.add(CommonConfirmAttrib(
                title = context.getString(R.string.select_player),
                message = "",
                confirmRes = R.string.the_default,
                cancelRes = R.string.secondary,
                onConfirm = {
                    playerId = 0
                    play(playerId) },
                onCancel = {
                    playerId = 1
                    play(playerId)
                }))
            return
        }
        Logd(TAG) { "onClick type: $type" }
        when (type) {
            ButtonTypes.WEBSITE -> if (!item.link.isNullOrEmpty()) openInSystemDefault(item.link!!)
            ButtonTypes.CANCEL -> {
                if (typeToCancel == ButtonTypes.DOWNLOAD) {
                    runBlocking { EpisodeAdrDLManager.manager.cancel(item) }
                    if (appPrefsFlow!!.value.enableAutoDl) upsertBlk(item) { it.isAutoDownloadEnabled = false }
                    type = ButtonTypes.DOWNLOAD
                } else if (typeToCancel == ButtonTypes.TTS) {
                    runOnIOScope { for (p in ttsTmpFiles) p.toUF().delete() }
                    TTSEngine.ttsWorking = false
                    processing.intValue = -1
                    ttsJob?.cancel()
                    ttsJob = null
                    type = ButtonTypes.TTS
                }
            }
            ButtonTypes.PLAY -> {
                if (fileNotExist()) return
                if (activeTheatresCount.value == 1) {
                    PlaybackStarter(item, queueEntryId).start(0)
                    playVideoIfNeeded(item)
                } else askForPlayer { i-> PlaybackStarter(item, queueEntryId).start(i) }
            }
            ButtonTypes.PLAY_ONE -> {
                if (fileNotExist()) return
                if (activeTheatresCount.value == 1) {
                    PlaybackStarter(item, queueEntryId).start(0)
                    playVideoIfNeeded(item)
                    // Single-item playback uses the persistent listening queue.
                } else askForPlayer { i->
                    PlaybackStarter(item, queueEntryId).start(i)
                    // Single-item playback uses the persistent listening queue.
                }
            }
            ButtonTypes.PLAY_REPEAT -> {
                if (fileNotExist()) return
                if (activeTheatresCount.value == 1) {
                    PlaybackStarter(item, queueEntryId).setToRepeat(true).start(0)
                    playVideoIfNeeded(item)
                    // Single-item playback uses the persistent listening queue.
                } else askForPlayer { i->
                    PlaybackStarter(item, queueEntryId).setToRepeat(true).start(i)
                    // Single-item playback uses the persistent listening queue.
                }
            }
            ButtonTypes.REPEAT_THIS -> {
                if (PlaybackService.playbackService?.isServiceReady() == true && isCurMedia(item)) {
                    for (i in 0..1) {
                        if (item.id != theatres[i].mPlayerFlow.value?.curMediaFlow?.value?.id) continue
                        val player = theatres[i].mPlayerFlow.value!!
                        player.shouldRepeatFlow.value = true
                        player.setRepeat(true)
                        return
                    }
                }
                UserError.Playback.report(TAG, localizedString(R.string.message_failed_setting_player_to_repeat_the_media))
            }
            ButtonTypes.STREAM -> {
                //        Logd("StreamActionButton") { "item.feed: ${item.feedId}" }
                askToStream {
                    if (activeTheatresCount.value == 1) {
                        PlaybackStarter(item, queueEntryId).shouldStreamThisTime(true).start(0)
                        playVideoIfNeeded(item)
                    } else askForPlayer { i-> PlaybackStarter(item, queueEntryId).shouldStreamThisTime(true).start(i) }
                }
            }
            ButtonTypes.STREAM_REPEAT -> {
                //        Logd("StreamActionButton") { "item.feed: ${item.feedId}" }
                askToStream {
                    if (activeTheatresCount.value == 1) {
                        PlaybackStarter(item, queueEntryId).shouldStreamThisTime(true).setToRepeat(true).start(0)
                        playVideoIfNeeded(item)
                        // Single-item playback uses the persistent listening queue.
                    } else askForPlayer { i->
                        PlaybackStarter(item, queueEntryId).shouldStreamThisTime(true).setToRepeat(true).start(i)
                        // Single-item playback uses the persistent listening queue.
                    }
                }
            }
            ButtonTypes.STREAM_ONE -> {
                askToStream {
                    PlaybackStarter(item, queueEntryId).shouldStreamThisTime(true).start(0)
                    playVideoIfNeeded(item)
                }
            }
            ButtonTypes.DELETE -> {
                runOnIOScope { deleteEpisodesWarnLocalRepeat(listOf(item)) }
                update(item)
            }
            ButtonTypes.PAUSE -> {
                if (isPlaying(item, playerId)) {
                    theatres[playerId].mPlayerFlow.value?.pause(false)
                    update(item)
//                    for (i in 0..1) {
//                        if (item.id != theatres[i].mPlayerFlow.value?.curMediaFlow?.value?.id) continue
//                        theatres[i].mPlayerFlow.value?.pause(false)
//                        update(item)
//                    }
                }
                if (tts?.isSpeaking == true) tts?.stop()
            }
            ButtonTypes.DOWNLOAD -> {
                fun downloadNow() {
                    EpisodeAdrDLManager.manager.downloadNow(listOf(item), ignoreConstraints = true)
                }
                fun shouldNotDownload(): Boolean {
                    if (item.downloadUrl.isNullOrBlank()) {
                        LogeFor(TAG, item.id, "episode downloadUrl is null or blank")
                        return true
                    }
                    val isDownloading = EpisodeAdrDLManager.manager.isDownloading(item.downloadUrl!!)
                    return isDownloading || item.downloaded
                }
                if (shouldNotDownload()) return
                if (mobileAllowEpisodeDownload || !networkMonitor.isNetworkRestricted) {
                    downloadNow()
                    Logd(TAG) { "downloading ${item.title}" }
                    typeToCancel = ButtonTypes.DOWNLOAD
                    type = ButtonTypes.CANCEL
                    return
                }
                commonConfirms.add(CommonConfirmAttrib(
                    title = context.getString(R.string.confirm_mobile_download_dialog_title),
                    message = context.getString(if (networkMonitor.isNetworkRestricted && networkMonitor.isVpnOverWifi) R.string.confirm_mobile_download_dialog_message_vpn else R.string.confirm_mobile_download_dialog_message),
                    confirmRes = R.string.confirm_mobile_download_dialog_download_later,
                    cancelRes = R.string.cancel_label,
                    neutralRes = R.string.confirm_mobile_download_dialog_allow_this_time,
                    onConfirm = { EpisodeAdrDLManager.manager.download( listOf(item)) },
                    onNeutral = { downloadNow() }))
            }
            ButtonTypes.TTS_NOW, ButtonTypes.TTS -> {
                val readNow = type == ButtonTypes.TTS_NOW
                val episode = item
                fun useText(source: Int) {
                    if (readNow) {
                        ensureTTS()
                        doTTSNow(episode, source) { speaking.value = it }
                    } else {
                        typeToCancel = ButtonTypes.TTS
                        type = ButtonTypes.CANCEL
                        doTTS(episode, source, { processing.intValue = it }) { update(it) }
                    }
                }
                val hasDescription = !episode.description.isNullOrBlank()
                val hasTranscript = !episode.transcript.isNullOrBlank() || (episode.transcript == null && !episode.link.isNullOrBlank())
                when {
                    hasDescription && hasTranscript -> commonConfirms.add(CommonConfirmAttrib(
                        title = context.getString(R.string.choose_tts_source), message = "",
                        confirmRes = R.string.description_label, cancelRes = R.string.cancel_label, neutralRes = R.string.transcript,
                        onConfirm = { useText(1) }, onNeutral = { useText(2) }))
                    hasDescription -> useText(1)
                    hasTranscript -> useText(2)
                }
            }
            ButtonTypes.PLAY_LOCAL -> {
                if (PlaybackService.playbackService?.isServiceReady() == true && isCurMedia(item)) {
                    for (i in 0..1) {
                        if (item.id != theatres[i].mPlayerFlow.value?.curMediaFlow?.value?.id) continue
                        theatres[i].mPlayerFlow.value?.play()
                    }
                } else {
                    if (activeTheatresCount.value == 1) {
                        PlaybackStarter(item, queueEntryId).start(0)
                        if (item.playState < EpisodeState.PROGRESS.code || item.playState == EpisodeState.SKIPPED.code || item.playState == EpisodeState.AGAIN.code) item = upsertBlk(item) { it.setPlayState(EpisodeState.PROGRESS) }
                    } else askForPlayer { i->
                        PlaybackStarter(item, queueEntryId).start(i)
                        if (item.playState < EpisodeState.PROGRESS.code || item.playState == EpisodeState.SKIPPED.code || item.playState == EpisodeState.AGAIN.code) item = upsertBlk(item) { it.setPlayState(EpisodeState.PROGRESS) }
                    }
                }
                playVideoIfNeeded(item)
//                type = ButtonTypes.PAUSE  leave it to playerStat
            }
            else -> {}
        }
    }

    fun update(item_: Episode) {
//        Logd(TAG) { "update type: $type ${item.title}" }
        item = item_
        fun undownloadedType(): ButtonTypes {
            return when {
                item.downloadUrl.isNullOrBlank() -> ButtonTypes.TTS
                item.feed == null || item.feedId == null || !isMediaDownloadable(item) || (prefStreamOverDownload && item.feed?.prefStreamOverDownload == true) -> {
                    if (preferSingle) ButtonTypes.STREAM_ONE else ButtonTypes.STREAM
                }
                EpisodeAdrDLManager.manager.isDownloading(item.downloadUrl!!) -> ButtonTypes.CANCEL
                else -> ButtonTypes.DOWNLOAD
            }
        }
        fun typeOfDownloaded(): ButtonTypes {
            return when {
                preferSingle -> ButtonTypes.PLAY_ONE
                feed?.prefActionType in playActions.map { it.name } -> ButtonTypes.valueOf(feed!!.prefActionType!!)
                else -> ButtonTypes.PLAY
            }
        }
        when (type) {
            ButtonTypes.WEBSITE -> {}
            ButtonTypes.PLAY_LOCAL -> if (isPlaying(item, playerId)) type = ButtonTypes.PAUSE
            ButtonTypes.PLAY, ButtonTypes.PLAY_ONE, ButtonTypes.PLAY_REPEAT -> {
                if (!item.downloaded) type = undownloadedType()
                else if (isPlaying(item, playerId)) type = ButtonTypes.PAUSE
            }
            ButtonTypes.STREAM, ButtonTypes.STREAM_ONE, ButtonTypes.STREAM_REPEAT -> if (isPlaying(item, playerId)) type = ButtonTypes.PAUSE
            ButtonTypes.PAUSE -> {
                type = when {
                    item.feed?.isLocal == true -> ButtonTypes.PLAY_LOCAL
                    item.downloaded -> typeOfDownloaded()
                    feed?.prefActionType != null -> ButtonTypes.valueOf(feed.prefActionType!!)
                    item.feed == null || item.feedId == null || !isMediaDownloadable(item) || (prefStreamOverDownload && item.feed?.prefStreamOverDownload == true) -> ButtonTypes.STREAM
                    else -> ButtonTypes.DOWNLOAD
                }
            }
            else -> {
                // TODO: ensure TTS
                //        val media = item.media ?: return TTSActionButton(item)
                //        Logd("ItemActionButton") { "forItem: local feed: ${item.feed?.isLocal} downloaded: ${item.downloaded} playing: ${isCurrentlyPlaying(item)}  ${item.title} " }
                type = when {
                    isPlaying(item, playerId) -> ButtonTypes.PAUSE
                    item.feed?.isLocal == true -> ButtonTypes.PLAY_LOCAL
                    item.downloaded -> typeOfDownloaded()
                    else -> undownloadedType()
                }
            }
        }
//        Logd(TAG) { "update type: $type" }
    }

    
    companion object {
        @OptIn(ExperimentalMaterial3Api::class)
        fun playVideoIfNeeded(item: Episode) {
            for (i in 0..1) {
                if (item.id != theatres[i].mPlayerFlow.value?.curMediaFlow?.value?.id) continue
                if (item.forceVideo || (item.feed?.videoModePolicy != VideoMode.AUDIO_ONLY && appPrefsFlow!!.value.videoPlaybackMode != VideoMode.AUDIO_ONLY.code && curVideoMode != VideoMode.AUDIO_ONLY && item.mediaType == MediaType.VIDEO)) {
                    theatres[i].mPlayerFlow.value?.playingVideoFlow?.value = true
                    psState = PSState.Expanded
                } else theatres[i].mPlayerFlow.value?.playingVideoFlow?.value = false
            }
        }
    }
}

val streamActions = listOf(ButtonTypes.STREAM, ButtonTypes.STREAM_REPEAT, ButtonTypes.STREAM_ONE)
val playActions = listOf(ButtonTypes.PLAY, ButtonTypes.PLAY_REPEAT, ButtonTypes.PLAY_ONE)

enum class ButtonTypes(val labelRes: Int, val drawable: Int) {
    WEBSITE(R.string.visit_website_label, R.drawable.ic_web),
    CANCEL(R.string.cancel_download_label, R.drawable.ic_cancel),
    PLAY(R.string.play_label, R.drawable.ic_play_24dp),
    STREAM(R.string.stream_label, R.drawable.ic_stream),
    PLAY_ONE(R.string.play_one, R.drawable.outline_play_pause_24),
    STREAM_ONE(R.string.stream_one, R.drawable.play_stream_svgrepo_com),

    PLAY_REPEAT(R.string.play_repeat, R.drawable.outline_autoplay_24),

    REPEAT_THIS(R.string.repeat_this, R.drawable.baseline_repeat_one_24),
    STREAM_REPEAT(R.string.stream_repeat, R.drawable.outline_repeat_24),

    DELETE(R.string.delete_episode_label, R.drawable.ic_delete),
    NULL(R.string.null_label, R.drawable.ic_questionmark),
    PAUSE(R.string.pause_label, R.drawable.ic_pause),
    DOWNLOAD(R.string.download_label, R.drawable.ic_download),
    TTS(R.string.TTS_label, R.drawable.text_to_speech),
    TTS_NOW(R.string.TTS_now, R.drawable.text_to_speech_svgrepo_com),
    PLAY_LOCAL(R.string.play_label, R.drawable.ic_play_24dp)
}
