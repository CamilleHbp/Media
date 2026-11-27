package ac.mdiq.podcini.playback

import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.PodciniApp
import ac.mdiq.podcini.storage.model.displayName
import ac.mdiq.podcini.R
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.episodeById
import ac.mdiq.podcini.storage.database.fastForwardSecs
import ac.mdiq.podcini.storage.database.feedsMap
import ac.mdiq.podcini.storage.database.getEpisodes
import ac.mdiq.podcini.storage.database.queuesLive
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.rewindSecs
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.specs.VideoMode
import ac.mdiq.podcini.storage.utils.toSafeUri
import ac.mdiq.podcini.utils.EventFlow
import ac.mdiq.podcini.utils.FlowEvent
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import ac.mdiq.podcini.utils.LogeFor
import ac.mdiq.podcini.utils.LogsFor
import ac.mdiq.podcini.utils.LogtFor
import ac.mdiq.podcini.utils.timeIt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothA2dp
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.annotation.RequiresPermission
import androidx.car.app.connection.CarConnection
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Observer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.xilinjia.krdb.query.Sort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ready = CompletableDeferred<Unit>()
    private var serviceReady = false
    private var receiversRegistered = false
    private var bootstrapPlayer: androidx.media3.exoplayer.ExoPlayer? = null
    private var startupForeground = false
    private val serviceIOScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var mediaLibrarySession: MediaLibrarySession? = null
    private val notificationCustomButtons get() = NotificationCustomButton.entries
        .filter { it != NotificationCustomButton.SKIP || appPrefsFlow?.value?.showSkip != false }
        .map { it.commandButton }

    private var clickCount = 0
    private val clickHandler = Handler(Looper.getMainLooper())

    private lateinit var carConnection: CarConnection
    private val carConnectionObserver = Observer<Int> { connectionType ->
        val isConnected = when (connectionType) {
            CarConnection.CONNECTION_TYPE_PROJECTION -> true
            CarConnection.CONNECTION_TYPE_NATIVE -> true
            else -> false
        }
        isAutoController = isConnected
        Logd(TAG) { "carConnectionObserver Car Connection state updated: $isConnected (Type: $connectionType)" } //        if (isConnected) mediaLibrarySession?.player?.playWhenReady = false
        (theatres[0].mPlayerFlow.value as? Media3Player)?.configurePlayerForCar(isCarConnected = isConnected)
    }

    private val headsetDisconnected: BroadcastReceiver = object : BroadcastReceiver() {
        private val TAG = "headsetDisconnected"
        private val UNPLUGGED = 0
        private val PLUGGED = 1

        @RequiresPermission(Manifest.permission.VIBRATE)
        override fun onReceive(context: Context, intent: Intent) {
            // Don't pause playback after we just started, just because the receiver
            // delivers the current headset state (instead of a change)
            if (isInitialStickyBroadcast) return
            Logd(TAG) { "headsetDisconnected onReceive called with action: ${intent.action}" }
            if (intent.action == Intent.ACTION_HEADSET_PLUG) {
                val state = intent.getIntExtra("state", -1)
                Logd(TAG) { "Headset plug event. State is $state" }
                when (state) {
                    -1 -> LogeFor(TAG, theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id, "Received invalid ACTION_HEADSET_PLUG intent")
                    UNPLUGGED -> {}
                    PLUGGED -> unpauseIfPauseOnDisconnect(false)
                }
            }
        }
    }

    private val bluetoothStateUpdated: BroadcastReceiver = object : BroadcastReceiver() {
        @RequiresPermission(Manifest.permission.VIBRATE)
        override fun onReceive(context: Context, intent: Intent) {
            Logd(TAG) { "bluetoothStateUpdated onReceive called with action: ${intent.action}" }
            if (intent.action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothA2dp.EXTRA_STATE, -1)
                if (state == BluetoothA2dp.STATE_CONNECTED) {
                    Logd(TAG) { "Received bluetooth connection intent" }
                    unpauseIfPauseOnDisconnect(true)
                }
            }
        }
    }

    private val audioBecomingNoisy: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (theatres[0].mPlayerFlow.value == null) return
            // sound is about to change, eg. bluetooth -> speaker
            Logd(TAG) { "audioBecomingNoisy onReceive called with action: ${intent.action}" }
            Logd(TAG) { "Pausing playback because audio is becoming noisy" }
//            pauseIfPauseOnDisconnect()
            transientPause = theatres[0].mPlayerFlow.value!!.isPlaying
            if (appPrefsFlow!!.value.pauseOnHeadsetDisconnect && !isCasting) theatres[0].mPlayerFlow.value?.pause(false)
        }
    }

//    private val shutdownReceiver: BroadcastReceiver = object : BroadcastReceiver() {
//        override fun onReceive(context: Context, intent: Intent) {
//            Logd(TAG) { "shutdownReceiver onReceive called with action: ${intent.action}" }
////            if (intent.action == ACTION_SHUTDOWN_PLAYBACK_SERVICE) EventFlow.postEvent(FlowEvent.PlaybackServiceEvent(FlowEvent.PlaybackServiceEvent.Action.SERVICE_SHUT_DOWN))
//        }
//    }

    object MediaRepository {
        data class MediaCategory(val id: String, val type: String, val title: String)
//        val actQueueCategory = actQueueFlow.value.let { MediaCategory(id = it.id.toString(), type = "Queue", title = it.displayName) }
        val queueCategories get() = queuesLive.map { MediaCategory(id = it.id.toString(), type = "Queue", title = it.displayName) }
        val feedCategories get() = realm.query(Feed::class).sort("lastPlayed", sortOrder = Sort.DESCENDING).limit(5).find().map { MediaCategory(id = it.id.toString(), type = "Feed", title = it.title?.take(50)?:"No title") }
        val categories get() = queueCategories + feedCategories
        suspend fun tracksInCategory(id: String, page: Int, pageSize: Int): List<MediaItem> {
            val cat = categories.firstOrNull { it.id == id } ?: return listOf()
            val episodes = when (cat.type) {
                "Queue" -> {
                    val q = queuesLive.firstOrNull { it.id.toString() == id }
                    q?.let { ac.mdiq.podcini.storage.database.playlistItems(it) } ?: listOf()
                }
                "Feed" -> {
                    var list = listOf<Episode>()
                    id.toLongOrNull()?.let {
                        val f = feedsMap[it]
                        if (f != null) list = ac.mdiq.podcini.storage.database.getEpisodesAsListFlow(f.episodeFilter, f.episodeSortOrder, it).first()
                    }
                    list
                }
                else -> listOf()
            }
            val start = (page.toLong() * pageSize).coerceAtMost(episodes.size.toLong()).toInt()
            val end = (start.toLong() + pageSize).coerceAtMost(episodes.size.toLong()).toInt()
            return (start until end).map { index -> val e = episodes[index]; MediaItem.Builder().setMediaId(e.id.toString()).setMediaMetadata(MediaMetadata.Builder().setTitle(e.title ?: "No title").setArtist(e.feed?.title ?: "Unknown feed").setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setArtworkUri(((e.images.firstOrNull() ?: e.feed?.images?.firstOrNull())?.href ?: "").toSafeUri()).build()).build() }
        }
    }

    inner class MediaLibrarySessionCK : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            Logd(TAG) { "in MyMediaSessionCallback onConnect" }
            when {
                session.isMediaNotificationController(controller) -> {
                    Logd(TAG) { "MyMediaSessionCallback onConnect isMediaNotificationController" }
                    val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                        .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .remove(Player.COMMAND_SEEK_TO_NEXT)
                        .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    NotificationCustomButton.entries.map { it.commandButton }.forEach { commandButton ->
                        Logd(TAG) { "MyMediaSessionCallback onConnect commandButton ${commandButton.displayName}" }
                        commandButton.sessionCommand?.let(sessionCommands::add)
                    }
                    return MediaSession.ConnectionResult.accept(sessionCommands.build(), playerCommands.build())
                }
                session.isAutoCompanionController(controller) -> {
                    Logd(TAG) { "MyMediaSessionCallback onConnect isAutoCompanionController" }
                    val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                    NotificationCustomButton.entries.map { it.commandButton }.forEach { commandButton ->
                        Logd(TAG) { "MyMediaSessionCallback onConnect commandButton ${commandButton.displayName}" }
                        commandButton.sessionCommand?.let(sessionCommands::add)
                    }
                    return MediaSession.ConnectionResult.accept(sessionCommands.build(), playerCommands.build())
                }
                else -> {
                    Logd(TAG) { "MyMediaSessionCallback onConnect other controller: $controller" }
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
                }
            }
        }
        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (!serviceReady) return afterReady { onCustomCommand(session, controller, customCommand, args) }
            val player = theatres[0].mPlayerFlow.value
            Logd(TAG) { "MyMediaSessionCallback onCustomCommand ${customCommand.customAction}" }
            when (customCommand.customAction) {
                NotificationCustomButton.REWIND.customAction -> player?.seekDelta(-rewindSecs * 1000)
                NotificationCustomButton.FORWARD.customAction -> player?.seekDelta(fastForwardSecs * 1000)
                NotificationCustomButton.SKIP.customAction -> if (appPrefsFlow!!.value.showSkip) player?.skip(force = true)
                NotificationCustomButton.PREVIOUS.customAction -> if (player != null) {
                    val entries = actQueueFlow.value.entries
                    val current = entries.indexOfFirst { it.id == player.currentQueueEntryId.value }
                    val previous = entries.getOrNull(current - 1)
                    val episode = previous?.let { episodeById(it.episodeId) }
                    if (previous != null && episode != null) {
                        PlaybackStarter(episode, previous.id).setStartNow(player.isPlaying).start()
                    } else player.seekTo(0)
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (!serviceReady) return afterReady { onPlaybackResumption(mediaSession, controller, isForPlayback) }
            Logd(TAG) { "MyMediaSessionCallback onPlaybackResumption isForPlayback: $isForPlayback" }
            mediaSession.player.playWhenReady = false
            val player = theatres[0].mPlayerFlow.value as? Media3Player
            val lastItem = player?.mediaItem
            if (lastItem != null) {
                val lastPositionMs = player.getPosition().toLong()
                val result = MediaSession.MediaItemsWithStartPosition(listOf(lastItem), 0, lastPositionMs)
                return Futures.immediateFuture(result)
            }
            return super.onPlaybackResumption(mediaSession, controller, isForPlayback)
        }
        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            Logd(TAG) { "in MyMediaSessionCallback onDisconnected" }
            when {
                session.isMediaNotificationController(controller) -> {
                    Logd(TAG) { "MyMediaSessionCallback onDisconnected isMediaNotificationController" }
                }
                session.isAutoCompanionController(controller) -> {
                    Logd(TAG) { "MyMediaSessionCallback onDisconnected isAutoCompanionController" }
                }
            }
        }
        override fun onMediaButtonEvent(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, intent: Intent): Boolean {
            if (!serviceReady) { scope.launch { ready.await(); onMediaButtonEvent(mediaSession, controller, intent) }; return true }
            val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.extras!!.getParcelable(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            else {
                @Suppress("DEPRECATION")
                intent.extras!!.getParcelable(Intent.EXTRA_KEY_EVENT) as? KeyEvent
            }
            Logd(TAG) { "onMediaButtonEvent ${keyEvent?.keyCode}" }
            if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                val keyCode = keyEvent.keyCode
                if (keyCode == KeyEvent.KEYCODE_HEADSETHOOK || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    clickCount++
                    clickHandler.removeCallbacksAndMessages(null)
                    clickHandler.postDelayed({
                        when (clickCount) {
                            1 -> handleKeycode(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, false)
                            2 -> theatres[0].mPlayerFlow.value?.seekDelta(fastForwardSecs * 1000)
                            3 -> theatres[0].mPlayerFlow.value?.seekDelta(-rewindSecs * 1000)
                        }
                        clickCount = 0
                    }, ViewConfiguration.getDoubleTapTimeout().toLong())
                    return true
                } else return handleKeycode(keyCode, false)
            }
            return false
        }
//        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
//            Logd(TAG) { "MyMediaSessionCallback onGetItem called mediaId:$mediaId" }
//            return super.onGetItem(session, browser, mediaId)
//        }
        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> {
    Logd(TAG) { "MyMediaSessionCallback onGetLibraryRoot called" }
            val rootItem = MediaItem.Builder().setMediaId(ROOT_ID).setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build()).build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }
        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (!serviceReady) return afterReady { onGetChildren(session, browser, parentId, page, pageSize, params) }
            Logd(TAG) { "MyMediaSessionCallback onGetChildren called" }
            return androidx.concurrent.futures.CallbackToFutureAdapter.getFuture { completer ->
                scope.launch {
                    try {
                        ready.await()
                        require(page >= 0 && pageSize > 0)
                        val mediaItems = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            if (parentId == ROOT_ID) MediaRepository.categories.asSequence()
                                .drop((page.toLong() * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize)
                                .map { category -> MediaItem.Builder().setMediaId(category.id).setMediaMetadata(MediaMetadata.Builder().setTitle(category.title).setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build() }.toList()
                            else MediaRepository.tracksInCategory(parentId, page, pageSize)
                        }
                        completer.set(LibraryResult.ofItemList(mediaItems, params))
                    } catch (error: Exception) { completer.setException(error) }
                }
                "Paged media children"
            }
        }
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<List<MediaItem>> {
            if (!serviceReady) return afterReady { onAddMediaItems(mediaSession, controller, mediaItems) }
            val item = mediaItems.firstOrNull() ?: return Futures.immediateFuture(mutableListOf())
            val id = item.mediaId.toLongOrNull() ?: return Futures.immediateFuture(mutableListOf())
            val episode = episodeById(id) ?: return Futures.immediateFuture(mutableListOf())
            Logd(TAG) { "MyMediaSessionCallback onAddMediaItems: episode: ${episode.title}" }
            var updatedItems = mediaItems.toList()
            var playerId: Int? = null
            val sameMedia = isCurMedia(episode)
            if (sameMedia) playerId = (0..1).firstOrNull { i -> episode.id == theatres.getOrNull(i)?.mPlayerFlow?.value?.curMediaFlow?.value?.id }
            if (playerId == null) playerId = 0
            val player = theatres[playerId].mPlayerFlow.value as? Media3Player ?: return Futures.immediateFuture(updatedItems)
//            player?.mediaItem = placeholderItems[0]
            if (!sameMedia || player.mediaItem == null) {
                Logd(TAG) { "MyMediaSessionCallback onAddMediaItems preparing mediaItem" }
                player.deferredMediaItem = CompletableDeferred()
                PlaybackStarter(episode).shouldStreamThisTime(null).setAudioOnly().start(playerId)
                return CallbackToFutureAdapter.getFuture { completer ->
                    serviceIOScope.launch {
                        try {
                            val resolvedItem = player.deferredMediaItem!!.await()
                            updatedItems = mediaItems.mapIndexed { index, item -> if (index == 0) resolvedItem else item }
                            completer.set(updatedItems)
                        } catch (e: Exception) {
                            completer.setException(e)
                        }
                    }
                    "auto_add_media_items_deferred"
                }
            }
            return Futures.immediateFuture(updatedItems)
        }
        override fun onSubscribe(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Controllers can bind immediately; all database-dependent commands await readiness.
        bootstrapPlayer = androidx.media3.exoplayer.ExoPlayer.Builder(this).build()
        mediaLibrarySession = MediaLibrarySession.Builder(this, bootstrapPlayer!!, MediaLibrarySessionCK()).setId(packageName).build()
        scope.launch {
            try {
                AppConfig.awaitInitialized()
                initializePlayback()
                serviceReady = true
                ready.complete(Unit)
                if (startupForeground) { stopForeground(STOP_FOREGROUND_REMOVE); startupForeground = false }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                ready.cancel(cancelled)
            } catch (error: Exception) {
                ready.completeExceptionally(error)
                android.util.Log.e(TAG, "Playback initialization failed", error)
                stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!serviceReady) {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager.createNotificationChannel(android.app.NotificationChannel("playback_startup", getString(R.string.playback_pref), android.app.NotificationManager.IMPORTANCE_LOW))
            startForeground(9981, androidx.core.app.NotificationCompat.Builder(this, "playback_startup")
                .setSmallIcon(R.drawable.ic_play_24dp).setContentTitle(getString(R.string.browse_loading)).setOngoing(true).build())
            startupForeground = true
        }
        if (intent?.hasExtra(ac.mdiq.podcini.receiver.MediaButtonReceiver.EXTRA_KEYCODE) == true) {
            scope.launch { ready.await(); handleKeycode(intent.getIntExtra(ac.mdiq.podcini.receiver.MediaButtonReceiver.EXTRA_KEYCODE, 0), false) }
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun <T> afterReady(block: () -> ListenableFuture<T>): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { completer ->
        val job = scope.launch {
            try {
                ready.await()
                com.google.common.util.concurrent.Futures.addCallback(block(), object : com.google.common.util.concurrent.FutureCallback<T> {
                    override fun onSuccess(result: T?) { completer.set(result) }
                    override fun onFailure(error: Throwable) { completer.setException(error) }
                }, com.google.common.util.concurrent.MoreExecutors.directExecutor())
            } catch (error: Exception) { completer.setException(error) }
        }
        completer.addCancellationListener({ job.cancel() }, com.google.common.util.concurrent.MoreExecutors.directExecutor())
        "playback-readiness"
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun initializePlayback() {
        activeTheatresCount.value = 1

        Logd(TAG) { "onCreate Service created." }
        timeIt("$TAG onCreate Service")
        Media3Player.createDataSourceEngine()

        carConnection = CarConnection(this)
        carConnection.type.observeForever(carConnectionObserver)

        isRunning = true
        playbackService = this

//        if (Build.VERSION.SDK_INT >= VERSION_CODES.TIRAMISU) {
//            registerReceiver(autoStateUpdated, IntentFilter("com.google.android.gms.car.media.STATUS"), RECEIVER_EXPORTED)
//            registerReceiver(shutdownReceiver, IntentFilter(ACTION_SHUTDOWN_PLAYBACK_SERVICE), RECEIVER_NOT_EXPORTED)
//        } else {
//            registerReceiver(autoStateUpdated, IntentFilter("com.google.android.gms.car.media.STATUS"))
//            registerReceiver(shutdownReceiver, IntentFilter(ACTION_SHUTDOWN_PLAYBACK_SERVICE))
//        }

        registerReceiver(headsetDisconnected, IntentFilter(Intent.ACTION_HEADSET_PLUG))
        registerReceiver(bluetoothStateUpdated, IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED))
        registerReceiver(audioBecomingNoisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        receiversRegistered = true
        procFlowEvents()
        SleepManager.sleepManager = SleepManager()

        createMediaSessionAndPlayers()
        scope.launch {
            appPrefsFlow?.map { Triple(it.showSkip, it.rewindSecs, it.fastForwardSecs) }
                ?.distinctUntilChanged()?.collect {
                    mediaLibrarySession?.setMediaButtonPreferences(notificationCustomButtons)
                }
        }

//        EventFlow.postEvent(FlowEvent.PlaybackServiceEvent(FlowEvent.PlaybackServiceEvent.Action.SERVICE_STARTED))
        timeIt("$TAG onCreate Service end")
    }

    private fun createMediaSessionAndPlayers() {
        Logd(TAG) { "recreateMediaSession" }
        setMediaNotificationProvider(CustomMediaNotificationProvider())

        recreateMediaPlayers()
        startTheatres()

        val intent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val player = theatres[0].mPlayerFlow.value!!.castPlayer!!
        mediaLibrarySession?.apply { setPlayer(player); setSessionActivity(pendingIntent); setMediaButtonPreferences(notificationCustomButtons) }
        bootstrapPlayer?.release(); bootstrapPlayer = null
    }

    fun shutdownPlayer(id: Int) {
        try {
            theatres[id].mPlayerFlow.value?.let {
                val wasPlaying = it.isPlaying
                if (wasPlaying) it.pause(reinit = false)
                it.shutdown()
            }
        } catch (e: Exception) {
            Loge(TAG, e, localizedString(R.string.message_error_shutting_down_player, (id).toString()))
        }
    }

    private fun recreateMediaPlayers() {
        for (id in 0..<activeTheatresCount.value) {
            Logd(TAG) { "recreateMediaPlayer creating player $id of ${activeTheatresCount.value}" }
            shutdownPlayer(id)
            theatres[id].mPlayerFlow.value = Media3Player(id, if (activeTheatresCount.value > 1) { if (id == 0) -1 else 1} else 0)
        }
    }

    fun switchPlayersMode() {
        recreateMediaPlayers()
        startTheatres()
        mediaLibrarySession?.player = theatres[0].mPlayerFlow.value!!.castPlayer!!
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Logd(TAG) { "onTaskRemoved" }
        val player = mediaLibrarySession?.player ?: return
        // Stop the service if not playing, continue playing in the background otherwise.
        if (!player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) stopSelf()
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        serviceIOScope.coroutineContext[Job]?.cancel()
        ready.cancel()
        Logd(TAG) { "Service is about to be destroyed" }
        theatres[0].mPlayerFlow.value?.onDestroy()
        mediaLibrarySession?.run {
            player.release()
            release()
            mediaLibrarySession = null
        }
        theatres[1].mPlayerFlow.value?.onDestroy()

        cancelFlowEvents()
//        unregisterReceiver(autoStateUpdated)
        if (receiversRegistered) unregisterReceiver(headsetDisconnected)
//        unregisterReceiver(shutdownReceiver)
        if (receiversRegistered) unregisterReceiver(bluetoothStateUpdated)
        if (receiversRegistered) unregisterReceiver(audioBecomingNoisy)
        SleepManager.sleepManager?.disable()

        cleanupTheatres()
        playbackService = null
        isRunning = false

        if (::carConnection.isInitialized) carConnection.type.removeObserver(carConnectionObserver)
        super.onDestroy()
    }

    fun isServiceReady(): Boolean = mediaLibrarySession?.player?.playbackState != Player.STATE_IDLE && mediaLibrarySession?.player?.playbackState != Player.STATE_ENDED

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    private fun handleKeycode(keycode: Int, notificationButton: Boolean): Boolean {
        val player = theatres[0].mPlayerFlow.value ?: return false
        LogtFor(TAG, player.curMediaFlow.value?.id, "Handling keycode: $keycode")
        // TODO: check out this
        fun startPlayingFromPreferences() {
            if (mediaLibrarySession == null) createMediaSessionAndPlayers()
            try {
                startTheatres()
                player.startPlaying()
            } catch (e: Throwable) {
                LogsFor(TAG, player.curMediaFlow.value?.id, e, "EpisodeMedia was not loaded from preferences.")
            }
        }
        when (keycode) {
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                when {
                    player.isPlaying -> player.pause(false)
                    player.isPlaying || player.isPrepared -> player.play()
                    player.isInitialized -> {
                        player.isStartWhenPrepared = true
                        player.prepareInitialized()
                    }
                    player.curMediaFlow.value == null -> startPlayingFromPreferences()
                    else -> return false
                }
                SleepManager.sleepManager?.restart()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                when {
                    player.isPlaying || player.isPrepared -> player.play()
                    player.isInitialized -> {
                        player.isStartWhenPrepared = true
                        player.prepareInitialized()
                    }
                    player.curMediaFlow.value == null -> startPlayingFromPreferences()
                    else -> return false
                }
                SleepManager.sleepManager?.restart()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (player.isPlaying) {
                    player.pause(false)
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                when {
                    // Handle remapped button as notification button which is not remapped again.
                    !notificationButton -> return handleKeycode(appPrefsFlow!!.value.hardwareForwardButton.toInt(), true)
                    player.isPlaying || player.isPaused -> {
                        player.skip()
                        return true
                    }
                }
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (player.isPlaying || player.isPaused) {
                    player.seekDelta(fastForwardSecs * 1000)
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                when {
                    // Handle remapped button as notification button which is not remapped again.
                    !notificationButton -> return handleKeycode(appPrefsFlow!!.value.hardwarePreviousButton.toInt(), true)
                    player.isPlaying || player.isPaused -> {
                        player.seekTo(0)
                        return true
                    }
                }
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (player.isPlaying || player.isPaused) {
                    player.seekDelta(-rewindSecs * 1000)
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> {
                if (player.isPlaying) player.pause(reinit = true)
                return true
            }
            else -> {
                Logd(TAG) { "Unhandled key code: $keycode" }
                // only notify the user about an unknown key event if it is actually doing something
                if (player.curMediaFlow.value != null && player.isPlaying) LogeFor(TAG, player.curMediaFlow.value?.id, resources.getString(R.string.unknown_media_key, keycode))
            }
        }
        return false
    }

    private var eventSink: Job?     = null
    private fun cancelFlowEvents() {
        eventSink?.cancel()
        eventSink = null
    }
    private fun procFlowEvents() {
        if (eventSink == null) eventSink = scope.launch {
            EventFlow.events.collectLatest { event ->
                Logd(TAG) { "Received event: ${event.TAG}" }
                when (event) {
                    is FlowEvent.QueueEvent -> onQueueEvent(event)
//                    is FlowEvent.BufferUpdateEvent -> for (i in 0..1) theatres[i].mPlayerFlow.value?.onBufferUpdate(event)
                    is FlowEvent.SleepTimerUpdatedEvent -> for (i in 0..1) theatres[i].mPlayerFlow.value?.onSleepTimerUpdate(event)
                    is FlowEvent.EpisodeMediaEvent -> for (i in 0..1) theatres[i].mPlayerFlow.value?.onEpisodeMediaEvent(event)   // TODO
                    else -> {}
                }
            }
        }
    }

    private fun onQueueEvent(event: FlowEvent.QueueEvent) {
        if (event.action == FlowEvent.QueueEvent.Action.REMOVED) {
            mediaLibrarySession?.notifyChildrenChanged("ActQueue", actQueueFlow.value.size(), null)
            for (e in event.episodes) {
                for (i in 0..1) {
                    if (e.id == theatres[i].mPlayerFlow.value?.curMediaFlow?.value?.id) {
                        Logd(TAG) { "onQueueEvent: queue event removed ${e.title}" }
                        theatres[i].mPlayerFlow.value?.endPlayback(hasEnded = false, wasSkipped = true, shouldContinue = theatres[i].mPlayerFlow.value!!.isPlaying)
                        break
                    }
                }
            }
        } else if (event.action == FlowEvent.QueueEvent.Action.CLEARED) {
            mediaLibrarySession?.notifyChildrenChanged("ActQueue", 0, null)
            for (i in 0..1) theatres[i].mPlayerFlow.value?.endPlayback(hasEnded = false, wasSkipped = true, shouldContinue = theatres[i].mPlayerFlow.value!!.isPlaying)
        }
    }

    @RequiresPermission(Manifest.permission.VIBRATE)
    private fun unpauseIfPauseOnDisconnect(bluetooth: Boolean) {
        if (theatres[0].mPlayerFlow.value != null) {
            val audioManager = PodciniApp.getAppContext().getSystemService(AUDIO_SERVICE) as AudioManager
            if (audioManager.mode != AudioManager.MODE_NORMAL || audioManager.isMusicActive) {
                Logd(TAG) { "unpauseIfPauseOnDisconnect() audio is in use" }
                return
            }
        }
        if (transientPause) {
            transientPause = false
            when {
                !bluetooth && appPrefsFlow!!.value.unpauseOnHeadsetReconnect -> theatres[0].mPlayerFlow.value?.play()
                bluetooth && appPrefsFlow!!.value.unpauseOnBluetoothReconnect -> {
                    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val manager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
                        manager.defaultVibrator
                    } else {
                        @Suppress("DEPRECATION")
                        getSystemService(VIBRATOR_SERVICE) as Vibrator
                    }
                    vibrator.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
                    theatres[0].mPlayerFlow.value?.play()
                }
            }
        }
    }

    private enum class NotificationCustomButton(val customAction: String, val slot: Int) {
        PREVIOUS(CUSTOM_COMMAND_RESTART_ACTION_ID, CommandButton.SLOT_BACK),
        SKIP(CUSTOM_COMMAND_SKIP_ACTION_ID, CommandButton.SLOT_FORWARD),
        REWIND(CUSTOM_COMMAND_REWIND_ACTION_ID, CommandButton.SLOT_BACK_SECONDARY),
        FORWARD(CUSTOM_COMMAND_FORWARD_ACTION_ID, CommandButton.SLOT_FORWARD_SECONDARY);

        val commandButton: CommandButton get() {
            val prefs = appPrefsFlow?.value
            val back = prefs?.rewindSecs ?: 10
            val forward = prefs?.fastForwardSecs ?: 30
            val (icon, label) = when (this) {
                PREVIOUS -> CommandButton.ICON_PREVIOUS to localizedString(R.string.transport_previous)
                SKIP -> CommandButton.ICON_NEXT to localizedString(R.string.transport_next)
                REWIND -> (if (back == 10) CommandButton.ICON_SKIP_BACK_10 else CommandButton.ICON_SKIP_BACK) to
                    localizedString(R.string.transport_back, back)
                FORWARD -> (if (forward == 30) CommandButton.ICON_SKIP_FORWARD_30 else CommandButton.ICON_SKIP_FORWARD) to
                    localizedString(R.string.transport_forward, forward)
            }
            return CommandButton.Builder(icon)
                .setSlots(slot, CommandButton.SLOT_OVERFLOW)
                .setDisplayName(label)
                .setSessionCommand(SessionCommand(customAction, Bundle.EMPTY))
                .build()
        }
    }

    class CustomMediaNotificationProvider : DefaultMediaNotificationProvider(PodciniApp.getAppContext()) {
        override fun addNotificationActions(mediaSession: MediaSession, mediaButtons: ImmutableList<CommandButton>, builder: NotificationCompat.Builder, actionFactory: MediaNotification.ActionFactory): IntArray {
            val defaultPlayPauseButton = mediaButtons.firstOrNull { it.playerCommand == Player.COMMAND_PLAY_PAUSE }
            val notificationMediaButtons = ImmutableList.builder<CommandButton>().apply {
                add(NotificationCustomButton.PREVIOUS.commandButton)
                add(NotificationCustomButton.REWIND.commandButton)
                defaultPlayPauseButton?.let { add(it) }
                add(NotificationCustomButton.FORWARD.commandButton)
                if (appPrefsFlow?.value?.showSkip != false) add(NotificationCustomButton.SKIP.commandButton)
            }.build()
            super.addNotificationActions(mediaSession, notificationMediaButtons, builder, actionFactory)
            return notificationMediaButtons.indices.filter { index ->
                val button = notificationMediaButtons[index]
                button.playerCommand == Player.COMMAND_PLAY_PAUSE ||
                    button.sessionCommand?.customAction in listOf(CUSTOM_COMMAND_RESTART_ACTION_ID, CUSTOM_COMMAND_SKIP_ACTION_ID)
            }.toIntArray()
        }
        override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence = metadata.title ?: "No title"
        override fun getNotificationContentText(metadata: MediaMetadata): CharSequence = metadata.subtitle ?: "No text"
    }

    companion object {
        private val TAG: String = PlaybackService::class.simpleName ?: "Anonymous"

        var isAutoController: Boolean = false

        private const val ROOT_ID = "root_id"

        private const val CUSTOM_COMMAND_SKIP_ACTION_ID = "ac.mdiq.podcini.SKIP"
        private const val CUSTOM_COMMAND_REWIND_ACTION_ID = "ac.mdiq.podcini.REWIND"
        private const val CUSTOM_COMMAND_FORWARD_ACTION_ID = "ac.mdiq.podcini.FORWARD"
        private const val CUSTOM_COMMAND_RESTART_ACTION_ID = "ac.mdiq.podcini.RESTART"

//        const val ACTION_SHUTDOWN_PLAYBACK_SERVICE: String = "action.ac.mdiq.podcini.service.actionShutdownPlaybackService"

        var playbackService: PlaybackService? = null
        var mediaBrowser: MediaBrowser? = null

        var isRunning = false

        var isCasting: Boolean = false
            set(value) {
                field = value
                if (value) {
                    val player = theatres[0].mPlayerFlow.value ?: return
                    val media = player.curMediaFlow.value ?: return
                    val isPlaying = player.isPlaying
                    val isVideo = player.playingVideoFlow.value
                    if (isVideo) {
                        forcePlaybackReset = true
                        if (isPlaying) PlaybackStarter(media).shouldStreamThisTime(null).start()
                    }
                }
            }

        /**
         * Is true if the service was running, but paused due to headphone disconnect
         */
        private var transientPause = false
    }
}