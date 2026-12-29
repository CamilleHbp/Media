package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.lyrics.*
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.playback.*
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.screens.AVPlayerVM
import ac.mdiq.podcini.ui.screens.prefscreens.*
import ac.mdiq.podcini.sync.SynchronizationSettings
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.UpdatePolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PlaybackSurfaceUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context get() = inst.targetContext
    private fun main(block: () -> Unit) = inst.runOnMainSync(block)
    private fun label(id: Int) = context.getString(id)
    private fun find(text: String, node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
        for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
        return null
    }
    private fun control(text: String): AccessibilityNodeInfo? {
        var node = find(text) ?: return null
        while (!node.isClickable && !node.isCheckable && node.parent != null && node.className?.toString() != "android.widget.Button") node = node.parent
        return node
    }
    private fun await(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < deadline) {
            inst.uiAutomation.clearCache()
            inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button2")?.firstOrNull {
                it.text?.toString()?.uppercase() in listOf("LATER", "PLUS TARD")
            }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (condition()) return
            Thread.sleep(100)
        }
        fun describe(node: AccessibilityNodeInfo?): String = if (node == null) "" else
            "${node.text} | ${node.contentDescription} | ${node.isVisibleToUser}\n" + (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
        File(context.getExternalFilesDir(null), "context-state-failure.txt").writeText(message + "\n" + describe(inst.uiAutomation.rootInActiveWindow))
        capture("failure")
        fail(message)
    }
    private fun click(text: String) {
        await("Enabled action: $text") { control(text)?.let { it.isEnabled && it.isClickable } == true }
        assertTrue(control(text)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        inst.waitForIdleSync()
    }
    private fun swipeVertical(x: Int, y: Int, distance: Int) {
        inst.waitForIdleSync()
        val down = android.os.SystemClock.uptimeMillis()
        fun touch(action: Int, position: Int) {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x.toFloat(), position.toFloat(), 0)
            try { assertTrue(inst.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        touch(android.view.MotionEvent.ACTION_DOWN, y)
        for (step in 1..10) {
            Thread.sleep(20)
            touch(android.view.MotionEvent.ACTION_MOVE, y + distance * step / 10)
        }
        touch(android.view.MotionEvent.ACTION_UP, y + distance)
    }
    private fun capture(name: String) {
        inst.waitForIdleSync(); Thread.sleep(1500)
        val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
        File(context.getExternalFilesDir(null), "context-state-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun withActivity(language: String = "en", block: (MainActivity) -> Unit) {
        val manager = context.getSystemService(android.app.LocaleManager::class.java)
        val previous = manager.applicationLocales
        main { manager.applicationLocales = android.os.LocaleList.forLanguageTags(language) }
        inst.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try { await("App initialized") { AppConfig.isInitialized.value }; block(activity) }
        finally { main { activity.finish(); manager.applicationLocales = previous } }
    }

    @Test fun rowPlaybackAndCompactPlayer() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode(queued = true) { item ->
            var opened = false
            var selecting by mutableStateOf(false)
            var selected by mutableStateOf(false)
            main { PlaybackStarter(item).setStartNow(false).start() }
            await("Player prepared") { theatres[0].mPlayerFlow.value?.let { it.isPrepared || it.isPaused } == true }
            context.getSharedPreferences("player_controls", 0).edit().putBoolean("expanded", true).commit()
            main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), verticalArrangement = Arrangement.Bottom) {
                    val player by theatres[0].mPlayerFlow.collectAsState()
                    val status by player!!.statusSimpleFlow.collectAsState()
                    ArchiveEpisodeRow(item, remember { ActionButton(item) }, playing = status == PlayerStatusSimple.PLAYING,
                        current = true, selected = selected, selecting = selecting, isExternal = false,
                        statusMode = StatusRowMode.Normal, showActions = true, downloadProgress = null,
                        onOpen = { if (selecting) selected = !selected else opened = true },
                        onSelect = { selecting = true; selected = true }, onAction = null)
                    Spacer(Modifier.weight(1f))
                    CurrentItemPlayer(size = CurrentItemPlayerSize.Medium, onOpenPlayer = { opened = true })
                }
            } } } }
            await("Medium player visible") { find(label(R.string.listening_hide_player)) != null }
            capture("compact")
            click(item.title!!)
            await("Row tap starts playback") { theatres[0].mPlayerFlow.value?.statusSimpleFlow?.value == PlayerStatusSimple.PLAYING }
            click(item.title!!)
            await("Second row tap pauses playback") { theatres[0].mPlayerFlow.value?.isPaused == true }
            click(context.getString(R.string.archive_episode_actions, item.title))
            click(label(R.string.archive_episode_details))
            await("Details accessible from overflow") { opened }
            opened = false
            await("Sheet closed") { find(label(R.string.archive_episode_details)) == null }
            assertTrue(control(item.title!!)!!.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            await("Long press selects") {
                selecting && selected && control(item.title!!)?.actionList?.any {
                    it.label?.toString() == label(R.string.archive_select)
                } == true
            }
            click(item.title!!)
            await("Selection tap toggles selection") { !selected }
            assertTrue(theatres[0].mPlayerFlow.value!!.isPaused)
            main { selecting = false }

            click(label(R.string.listening_hide_player))
            await("Collapsed player visible") { find(label(R.string.listening_show_player)) != null }
            capture("compact-hidden")
            click(label(R.string.listening_show_player))
            await("Medium player restored") { find(label(R.string.listening_hide_player)) != null }
            fun findOpen(node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.actionList.any { it.label?.toString() == label(R.string.archive_open_player) }) return node
                for (i in 0 until node.childCount) findOpen(node.getChild(i))?.let { return it }
                return null
            }
            await("Player title opens full player") { findOpen() != null }
            assertTrue(findOpen()!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await("Title opens full player") { opened }
        }
    }

    @Test fun compactMusicPlayerIdentifiesThePerformer() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode(kind = "music", trackTitle = "Night train", queued = true) { item ->
            main { PlaybackStarter(item).setStartNow(false).start() }
            await("Song prepared") { theatres[0].mPlayerFlow.value?.let { it.isPrepared || it.isPaused } == true }
            context.getSharedPreferences("player_controls", 0).edit().putBoolean("expanded", true).commit()
            main { activity.setContent { PodciniTheme {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), verticalArrangement = Arrangement.Bottom) {
                    CurrentItemPlayer(size = CurrentItemPlayerSize.Medium)
                }
            } } }
            await("Song and artist visible in the compact player") { find("Night train") != null && find("June Bell") != null }
            await("Previous and next track controls are visible") {
                find(label(R.string.transport_previous)) != null && find(label(R.string.archive_next)) != null
            }
            capture("compact-song")
        }
    }

    @Test fun swipingCollapsedPlayerKeepsPlaybackAndListenRestoresIt() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode(queued = true) { item ->
            main {
                ac.mdiq.podcini.ui.screens.selectPrimary(ac.mdiq.podcini.ui.screens.Listen, resetToRoot = true)
                PlaybackStarter(item).setStartNow(true).start()
            }
            await("Playback started") { theatres[0].mPlayerFlow.value?.isPlaying == true }
            click(label(R.string.library_podcasts))
            await("Browse player visible") {
                find(label(R.string.listening_hide_player)) != null || find(label(R.string.listening_show_player)) != null
            }
            if (find(label(R.string.listening_show_player)) == null) click(label(R.string.listening_hide_player))
            await("Collapsed player visible") { find(label(R.string.listening_show_player)) != null }
            inst.uiAutomation.waitForIdle(350, 5000)
            val arrow = android.graphics.Rect()
            find(label(R.string.listening_show_player))!!.getBoundsInScreen(arrow)
            val width = activity.resources.displayMetrics.widthPixels
            val y = arrow.centerY()
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                inst.uiAutomation.executeShellCommand("input swipe ${width / 4} $y ${width * 9 / 10} $y 300")
            ).use { it.readBytes() }
            await("Player dismissed") { find(label(R.string.listening_show_player)) == null }
            assertTrue(theatres[0].mPlayerFlow.value!!.isPlaying)
            click(label(R.string.archive_listen))
            await("Listen restores the current episode") { find(item.title!!) != null && find(label(R.string.listening_hide_player)) != null }
            main { ac.mdiq.podcini.ui.screens.psState = ac.mdiq.podcini.ui.screens.PSState.Expanded }
            await("Expanded player keeps bookmark and reading actions") {
                find(label(R.string.player_bookmark)) != null && find(label(R.string.player_details_notes)) != null
            }
            capture("full-player")
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            await("Back restores Listen") { find(label(R.string.listening_hide_player)) != null }
            main { episodeForInfo = item }
            await("Episode details visible") { find(label(R.string.description_label)) != null }
            capture("episode-detail")
        }
    }

    @Test fun episodeDetailMenuDisclosesRelatedActions() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode { item ->
            main { activity.setContent { PodciniTheme { EpisodeScreen(item) } } }
            click(label(R.string.episode_add_listening_queue))
            await("Episode shows queue membership") { find(label(R.string.remove_from_all_queues)) != null }
            assertTrue(actQueueFlow.value.contains(item))
            click(label(R.string.remove_from_all_queues))
            await("Episode can be removed from queue") { find(label(R.string.episode_add_listening_queue)) != null }
            assertFalse(actQueueFlow.value.contains(item))
            capture("episode-queue")
            click(label(R.string.archive_more))
            await("Short episode menu") { find(label(R.string.episode_library_actions)) != null }
            assertNotNull(find(label(R.string.share_label)))
            assertNull(find(label(R.string.archive_playback_options)))
            assertNotNull(find(label(R.string.play_only_item)))
            assertNull(find(label(R.string.browse_timers)))
            capture("detail-menu")
            click(label(R.string.episode_library_actions))
            await("Library actions open directly") { find(label(R.string.set_rating_label)) != null }
            assertNull(find(label(R.string.episode_group_tools)))
            assertNull(find(label(R.string.browse_timers)))
            assertNull(find(label(R.string.TTS_label)))
            capture("detail-library")
            click(label(R.string.archive_schedule))
            await("Scheduling reveals playback timers") { find(label(R.string.browse_timers)) != null }
            click(label(R.string.archive_schedule))
            click(label(R.string.episode_files_history))
            await("Files reveals audio creation") { find(label(R.string.TTS_label)) != null }
        }
    }

    @Test fun playOnlyAndReadFromPlayerNotes() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode { item ->
            main { activity.setContent { PodciniTheme { EpisodeScreen(item) } } }
            click(label(R.string.archive_more))
            click(label(R.string.play_only_item))
            await("Single episode plays") { theatres[0].mPlayerFlow.value?.let { it.curMediaFlow.value?.id == item.id && it.isPlaying } == true }
            main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    PlayerReadingPreview(item, theatres[0].mPlayerFlow.value, 0, {}, {}, {})
                }
            } } } }
            await("Read aloud in player notes") { find(label(R.string.TTS_now)) != null }
            capture("player-read-aloud")
            try {
                click(label(R.string.TTS_now))
                await("Description read directly") { commonMessage?.message == item.description }
                await("Episode pauses while reading") { theatres[0].mPlayerFlow.value?.isPaused == true }
            } finally {
                main { TTSEngine.tts?.stop(); commonMessage = null }
            }
        }
    }

    @Test fun musicAndPodcastsHaveSeparateFavouritePlaylists() = withActivity {
        withLocalEpisode(kind = "music", trackTitle = "Favourite song") { track ->
            withLocalEpisode(kind = "podcast", trackTitle = "Favourite episode") { episode ->
                runBlocking {
                    for (item in listOf(track, episode)) upsert(item) { it.setRating(ac.mdiq.podcini.storage.specs.Rating.SUPER) }
                }
                fun checkPlaylist(kind: String, name: Int, otherName: Int, included: Episode, excluded: Episode) {
                    main {
                        ac.mdiq.podcini.ui.screens.selectPrimary(if (kind == "music") ac.mdiq.podcini.ui.screens.Music
                            else ac.mdiq.podcini.ui.screens.Podcasts, resetToRoot = true)
                    }
                    click(label(R.string.library_playlists))
                    await("Scoped favourite playlist appears") { find(label(name)) != null }
                    assertNull(find(label(otherName)))
                    click(label(name))
                    await("Favourite item appears") { find(included.title!!) != null }
                    assertNull(find(excluded.title!!))
                }
                checkPlaylist("music", R.string.music_favourite_tracks, R.string.podcast_favourites_playlist, track, episode)
                checkPlaylist("podcast", R.string.podcast_favourites_playlist, R.string.music_favourite_tracks, episode, track)
            }
        }
    }

    @Test fun musicRowsAndPlayerShareFavouritesAndPreviewLyrics() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode(kind = "music", trackTitle = "Night Sky", queued = true) { item ->
            main { activity.setContent { PodciniTheme {
                val current by remember(item.id) { realm.query(Episode::class, "id == $0", item.id).first().asFlow() }.collectAsState(null)
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        EpisodeLazyColumn(listOf(current?.obj ?: item))
                    }
                }
            } } }
            click(label(R.string.episode_favourite))
            await("Track heart reflects its saved state") { find(label(R.string.episode_unfavourite)) != null }
            runBlocking {
                withTimeout(20000) { playlistItemsFlow(FAVOURITE_TRACKS_ID).first { tracks -> tracks.any { it.id == item.id } } }
            }
            if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") capture("music-tracks")
            click(context.getString(R.string.music_organize_track, item.title))
            await("Track organization actions") {
                listOf(R.string.tags_label, R.string.music_append_queue, R.string.playlist_add).all { find(label(it)) != null }
            }
            val queueId = actQueueFlow.value.id
            fun order() = realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", queueId).find().map { it.id }
            val before = order()
            click(label(R.string.music_append_queue))
            await("Append preserves the existing queue order") { order().let { it.size == before.size + 1 && it.dropLast(1) == before } }
            val appended = order().last()
            assertEquals(item.id, realm.query(QueueEntry::class, "id == $0", appended).first().find()?.episodeId)
            runBlocking { removeQueueEntry(appended) }
            val song = Song(item)
            val line = "A song under the night sky"
            val verse = listOf(line, "You count the lights along the pier", "I lose my place and start again", "The water carries every note",
                "Out where the last boats turn", "We sing until the morning comes",
                "Across the restless water", "A silver bell rings twice", "The harbour wakes", "The stars fade into blue")
            runBlocking { LyricsRepository.save(song, Lyrics("manual", song.tags, verse.mapIndexed { index, text -> LyricLine(text, start = index * 6000) })) }
            main { activity.setContent { PodciniTheme { EpisodeScreen(item) } } }
            await("Opening song information shows lyrics before playback") { find(line) != null }
            click(label(R.string.player_open_details))
            await("Song details remain available") { find(label(R.string.description_label)) != null }
            click(label(R.string.lyrics_title))
            await("Lyrics can be reopened from details") { find(line) != null }
            main {
                PlaybackStarter(item).setStartNow(false).start()
                ac.mdiq.podcini.ui.screens.psState = ac.mdiq.podcini.ui.screens.PSState.Expanded
                activity.setContent { PodciniTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().navigationBarsPadding(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
                            ac.mdiq.podcini.ui.screens.AVPlayerScreen()
                        }
                    }
                } }
            }
            await("Player shows saved heart, lyrics and tags together") {
                find(label(R.string.episode_unfavourite)) != null && find(line) != null && find(label(R.string.player_add_tags)) != null
            }
            assertNotNull("A third lyric line is visible for singing along", find(verse[2]))
            val expandBounds = android.graphics.Rect().also { find(label(R.string.lyrics_title))!!.getBoundsInScreen(it) }
            val lyricBounds = android.graphics.Rect().also { find(line)!!.getBoundsInScreen(it) }
            assertTrue("Lyrics stay clear of the full-screen button", lyricBounds.top >= expandBounds.bottom)
            click(label(R.string.episode_unfavourite))
            await("Removing favourite updates the player") { find(label(R.string.episode_favourite)) != null }
            runBlocking {
                withTimeout(20000) { playlistItemsFlow(FAVOURITE_TRACKS_ID).first { tracks -> tracks.none { it.id == item.id } } }
            }
            click(label(R.string.episode_favourite))
            await("Favourite state updates in place") { find(label(R.string.episode_unfavourite)) != null }
            if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") capture("music-player")
            fun highlighted(text: String) = generateSequence(find(text)) { it.parent }.any { it.isSelected || it.isChecked }
            main { theatres[0].mPlayerFlow.value!!.seekTo(55000) }
            await("The overlay follows playback to the last lyric") { highlighted(verse.last()) }
            main { theatres[0].mPlayerFlow.value!!.seekTo(0) }
            await("Seeking back restores the opening lyric") { highlighted(line) }
            assertTrue(listOf("Ambient", "Calm", "Evening").all { find(it) != null })
            assertNull(find("Time › Evening"))
            click("Evening")
            click("Time › Evening")
            click(label(R.string.confirm_label))
            await("Removing a tag updates the track") { find("Evening") == null && find("Ambient") != null }
            click(label(R.string.player_add_tags))
            await("Add opens the tag browser") { find(label(R.string.browse_new_tag)) != null }
            fun editable(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
                if (node == null) return emptyList()
                return listOfNotNull(node.takeIf { it.isEditable }) + (0 until node.childCount).flatMap { editable(node.getChild(it)) }
            }
            val field = editable(inst.uiAutomation.rootInActiveWindow).last()
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Instrumental")
            }))
            click(label(R.string.archive_add))
            click(label(R.string.confirm_label))
            await("New tag appears alongside the existing tags") { find("Instrumental") != null && find("Calm") != null }
            realm.writeBlocking { delete(query(RecordingLyrics::class, "episodeId == $0", item.id).find()) }
            await("Artwork stays accessible when the lyric preview disappears") {
                find(line) == null && find(label(R.string.lyrics_title)) != null
            }
            if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") capture("music-player-no-lyrics")
            runBlocking { LyricsRepository.save(song, Lyrics("manual", song.tags, verse.mapIndexed { index, text -> LyricLine(text, start = index * 6000) })) }
            await("Saving lyrics restores the preview") { find(line) != null }
            click(label(R.string.lyrics_title))
            await("Lyrics open on request") { find(line) != null && find(label(R.string.lyrics_back)) != null }
            click(label(R.string.lyrics_back))
            await("Reader returns to music controls") { find(label(R.string.episode_unfavourite)) != null }
            fun swipeTitle(direction: Int) {
                val bounds = android.graphics.Rect().also { find(item.title!!)!!.getBoundsInScreen(it) }
                val startX = bounds.exactCenterX().toInt()
                val startY = bounds.exactCenterY().toInt()
                val distance = (90 * context.resources.displayMetrics.density).toInt() * direction
                swipeVertical(startX, startY, distance)
            }
            swipeTitle(1)
            await("Dragging down reveals the dock") { find(label(R.string.archive_open_player)) != null && find(label(R.string.lyrics_title)) == null }
            swipeTitle(-1)
            await("Dragging up restores the music player") { find(label(R.string.episode_unfavourite)) != null }
            main { ac.mdiq.podcini.ui.screens.psState = ac.mdiq.podcini.ui.screens.PSState.PartiallyExpanded }
        }
    }

    @Test fun artworkChoiceFollowsTheListenerAcrossTracks() = withActivity {
        withLocalEpisode(kind = "music", trackTitle = "Night Sky", queued = true) { first ->
            withLocalEpisode(kind = "music", trackTitle = "Evening Tide", queued = true) { next ->
                for (item in listOf(first, next)) {
                    val song = Song(item)
                    runBlocking { LyricsRepository.save(song, Lyrics("manual", song.tags, listOf(LyricLine("Verse for ${item.title}")))) }
                }
                fun play(item: Episode) {
                    main {
                        PlaybackStarter(item).setStartNow(false).start()
                        ac.mdiq.podcini.ui.screens.psState = ac.mdiq.podcini.ui.screens.PSState.Expanded
                    }
                    await("Current track changes") { find(item.title!!) != null }
                }
                val hide = label(R.string.player_hide_lyrics)
                val show = label(R.string.player_show_lyrics)
                val prefs = context.getSharedPreferences("player_controls", 0)
                val original = PlayerControlsState(prefs)
                val initialLyrics = original.showMusicLyrics
                val initialPlayer = ac.mdiq.podcini.ui.screens.psState
                try {
                    main { original.updateMusicLyrics(true) }
                    play(first)
                    click(hide)
                    await("Artwork is revealed") { find(show) != null && find("Verse for Night Sky") == null }
                    play(next)
                    await("Next track keeps the artwork view") { find(show) != null && find("Verse for Evening Tide") == null }
                    if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") capture("cover-mode")
                    click(show)
                    await("Lyrics return on the current track") { find("Verse for Evening Tide") != null }
                    play(first)
                    await("Lyrics stay visible on track change") { find(hide) != null && find("Verse for Night Sky") != null }
                } finally {
                    main {
                        original.updateMusicLyrics(initialLyrics)
                        ac.mdiq.podcini.ui.screens.psState = initialPlayer
                    }
                }
            }
        }
    }

    @Test fun swipingDownOnSongLyricsAndDetailsReturnsToMusic() = withActivity {
        withLocalEpisode(kind = "music", trackTitle = "Night Sky") { item ->
            val song = Song(item)
            val lines = (1..24).map { LyricLine("Verse line $it") }
            runBlocking { LyricsRepository.save(song, Lyrics("manual", song.tags, lines)) }
            main {
                ac.mdiq.podcini.ui.screens.selectPrimary(ac.mdiq.podcini.ui.screens.Music, resetToRoot = true)
            }
            val music = label(R.string.archive_more_library)
            val details = label(R.string.player_open_details)
            val description = label(R.string.description_label)
            val firstLine = lines.first().text
            fun swipeDown(anchor: String) {
                val bounds = android.graphics.Rect().also { find(anchor)!!.getBoundsInScreen(it) }
                swipeVertical(bounds.centerX(), bounds.centerY(), (120 * context.resources.displayMetrics.density).toInt())
            }
            fun openSong() {
                main { episodeForInfo = item }
                await("Song lyrics are visible") { find(firstLine) != null && find(details) != null }
            }
            try {
                await("Music library is visible") { find(music) != null }
                openSong()
                swipeDown(firstLine)
                await("Swiping down on lyrics returns to Music") { episodeForInfo == null && find(music) != null }
                openSong()
                click(details)
                await("Song details are visible") { find(description) != null }
                swipeDown(description)
                await("Swiping down on details returns to Music") { episodeForInfo == null && find(music) != null }
            } finally {
                main { episodeForInfo = null }
            }
        }
    }

    @Test fun musicPlayerSwipesFromArtworkAndScrollableLyrics() = withActivity {
        withLocalEpisode(kind = "music", trackTitle = "Night Sky", queued = true) { item ->
            main {
                ac.mdiq.podcini.ui.screens.selectPrimary(ac.mdiq.podcini.ui.screens.Podcasts, resetToRoot = true)
                PlaybackStarter(item).setStartNow(false).start()
            }
            val openPlayer = label(R.string.archive_open_player)
            val lyrics = label(R.string.lyrics_title)
            fun swipe(anchor: String, deltaDp: Int, xOffsetDp: Int = 0) {
                val density = context.resources.displayMetrics.density
                val bounds = android.graphics.Rect().also { find(anchor)!!.getBoundsInScreen(it) }
                val x = bounds.centerX() + (xOffsetDp * density).toInt()
                val y = bounds.centerY()
                swipeVertical(x, y, (deltaDp * density).toInt())
            }
            fun expand() {
                swipe(openPlayer, -100)
                await("Swiping the dock up opens the player") { find(lyrics) != null }
            }
            fun awaitDock() = await("Downward pull returns to the compact player") { find(openPlayer) != null && find(lyrics) == null }
            awaitDock()
            expand()
            swipe(lyrics, 110, -90)
            awaitDock()
            val song = Song(item)
            val lines = (1..24).map { LyricLine("Verse line $it") }
            runBlocking { LyricsRepository.save(song, Lyrics("manual", song.tags, lines)) }
            expand()
            val first = lines.first().text
            await("Scrollable lyrics are visible") { find(first) != null }
            swipe(first, 120)
            awaitDock()
            expand()
            await("Lyrics return on expansion") { find(first) != null }
            swipe(lines[3].text, -100)
            await("Upward lyric drag scrolls the verse") { find(lyrics) != null && find(first) == null }
            swipe(label(R.string.archive_now_playing), 120)
            awaitDock()
            swipe(openPlayer, 75)
            await("Pulling the dock down hides it without clearing the track") {
                find(openPlayer) == null && theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id == item.id
            }
        }
    }

    @Test fun queueActionsStayInTheToolbar() = withActivity {
        withLocalEpisode(kind = "music", trackTitle = "Night Sky", queued = true) { item ->
            withLocalEpisode(kind = "music", trackTitle = "Evening Tide", queued = true) {
                main {
                    PlaybackStarter(item).setStartNow(false).start()
                    ac.mdiq.podcini.ui.screens.selectPrimary(ac.mdiq.podcini.ui.screens.Listen, resetToRoot = true)
                }
                val actions = label(R.string.listening_queue_actions)
                val edit = label(R.string.playlist_edit_order)
                await("Queue toolbar is ready") { find(actions) != null && find("Evening Tide") != null }
                assertNull(find(edit))
                assertNull(find(label(R.string.playlist_save_queue)))
                val review = InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true"
                if (review) capture("queue")
                click(actions)
                await("Menu offers queue management") { find(edit) != null && find(label(R.string.playlist_save_queue)) != null }
                if (review) capture("queue-actions")
                click(edit)
                click(label(R.string.playlist_done))
                await("Returning to playback dismisses editing tools") { find(actions) != null && find(edit) == null }
            }
        }
    }

    @Test fun musicTagUsesVisibleOrderAndKeepsTheQueueWhenJumping() = withActivity {
        withLocalEpisode(kind = "music", trackTitle = "Alpha Song") { first ->
            withLocalEpisode(kind = "music", trackTitle = "Bravo Song") { second ->
                withLocalEpisode(kind = "music", trackTitle = "Outside Song") { outside ->
                    realm.writeBlocking {
                        findLatest(first)!!.tags.add("Tags/Karaoké")
                        findLatest(second)!!.tags.add("Tags/Karaoké")
                    }
                    fun playing() = theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id
                    fun order() = actQueueFlow.value.entries.map { it.episodeId }
                    main { ac.mdiq.podcini.ui.screens.selectPrimary(ac.mdiq.podcini.ui.screens.Music, resetToRoot = true) }
                    find(label(R.string.cancel_label))?.let { click(label(R.string.cancel_label)) }
                    click(outside.title!!)
                    await("The unfiltered library starts immediately") { playing() == outside.id }
                    click(label(R.string.browse_tag_folders))
                    click("Karaoké")
                    await("Both tagged songs are visible") { find(first.title!!) != null && find(second.title!!) != null }
                    val visible = listOf(first, second).sortedBy { song ->
                        android.graphics.Rect().also { find(song.title!!)!!.getBoundsInScreen(it) }.top
                    }
                    click(visible.first().title!!)
                    click(label(R.string.replace))
                    await("Only tagged songs are queued in the displayed order") {
                        playing() == visible.first().id && order() == visible.map { it.id }
                    }
                    val generation = actQueueFlow.value.sessionGeneration
                    click(visible.last().title!!)
                    await("Jump within the tag preserves the queue") {
                        playing() == visible.last().id && actQueueFlow.value.sessionGeneration == generation
                    }
                    assertFalse(outside.id in order())
                    assertNull(find(label(R.string.queue_switch_add)))
                }
            }
        }
    }

    @Test fun musicBrowseStartsTheCatalogueAndOffersTwoActionsForAnActivePlaylist() =
        withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") {
            withLocalEpisode(kind = "music", trackTitle = "ZZ Review First Light") { first ->
                withLocalEpisode(kind = "music", trackTitle = "ZZ Review Night Crossing") { second ->
                    withLocalEpisode(kind = "music", trackTitle = "ZZ Review Last Train") { third ->
                        val playlist = runBlocking { createPlaylist("Late Night", listOf(first, third)) }
                        val review = InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true"
                        fun order() = actQueueFlow.value.entries.map { it.episodeId }
                        fun playing() = theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id
                        try {
                            main { ac.mdiq.podcini.ui.screens.selectPrimary(ac.mdiq.podcini.ui.screens.Music, resetToRoot = true) }
                            find(label(R.string.cancel_label))?.let { click(label(R.string.cancel_label)) }
                            await("Music shortcuts are visible") { find(label(R.string.library_playlists)) != null }
                            assertNull(find(label(R.string.tag_folder_jump)))
                            click(label(R.string.archive_more_library))
                            click(label(R.string.archive_sort))
                            await("Music sort labels") {
                                listOf(R.string.title, R.string.browse_artist, R.string.media_album, R.string.music_release_year, R.string.duration)
                                    .all { find(label(it)) != null }
                            }
                            assertNull(find(label(R.string.episode_title)))
                            assertNull(find(label(R.string.last_played_date)))
                            if (review) capture("music-sort")
                            click(label(R.string.title))
                            if (control(label(R.string.ux_sort_descending))?.isChecked != true) click(label(R.string.ux_sort_descending))
                            click(label(R.string.close))
                            await("Music fixtures are visible") { find(first.title!!) != null && find(second.title!!) != null }
                            if (review) capture("music-library")
                            click(second.title!!)
                            await("The whole music catalogue is queued from the chosen track") {
                                order().filter { it in setOf(first.id, second.id, third.id) } == listOf(second.id, third.id, first.id) && playing() == second.id
                            }
                            assertNull(find(label(R.string.queue_switch_add)))
                            main {
                                ac.mdiq.podcini.ui.screens.playLibraryItem(first) {
                                    replaceListeningQueue(capturePlaybackSnapshot(listOf(first, third)), first.id, playlist.name,
                                        playlistId = playlist.id, confirmSwitch = false)
                                }
                            }
                            await("Named playlist is playing") {
                                playing() == first.id && actQueueFlow.value.linkedPlaylistId == playlist.id
                            }
                            click(second.title!!)
                            await("Track choice is shown") { find(label(R.string.replace)) != null && find(label(R.string.queue_switch_add)) != null }
                            if (review) capture("music-playlist-choice")
                            click(label(R.string.queue_switch_add))
                            await("Track appended while the current song keeps playing") {
                                playing() == first.id && order() == listOf(first.id, third.id, second.id)
                            }
                            click(second.title!!)
                            click(label(R.string.replace))
                            await("Explicit replacement also queues the full catalogue") {
                                playing() == second.id && actQueueFlow.value.linkedPlaylistId == -1L &&
                                    order().filter { it in setOf(first.id, second.id, third.id) } == listOf(second.id, third.id, first.id)
                            }
                            click(label(R.string.ui_shuffle))
                            await("Music shuffle offers the usual queue choices") { find(label(R.string.replace)) != null }
                            click(label(R.string.replace))
                            await("The shuffled music catalogue starts at its first song") {
                                actQueueFlow.value.unshuffledEntryIds.isNotEmpty() && playing() == order().firstOrNull() &&
                                    order().containsAll(listOf(first.id, second.id, third.id))
                            }
                            click(label(R.string.listening_repeat_all))
                            await("Repeat all applies to the music queue") { actQueueFlow.value.repeatQueue }
                        } finally {
                            realm.writeBlocking {
                                delete(query(QueueEntry::class, "queueId == $0", playlist.id).find())
                                findLatest(playlist)?.let { delete(it) }
                            }
                        }
                    }
                }
            }
        }

    @Test fun playlistSwitchAppendsTheWholePlaylistOrReplacesTheQueue() = withActivity(InstrumentationRegistry.getArguments().getString("language") ?: "en") { activity ->
        withLocalEpisode(kind = "music", trackTitle = "Playing music") { playing ->
            withLocalEpisode(kind = "podcast", trackTitle = "First podcast episode") { first ->
                withLocalEpisode(kind = "podcast", trackTitle = "Second podcast episode") { second ->
                    val playlist = runBlocking { createPlaylist("Podcast switch", listOf(first, second)) }
                    fun queued() = actQueueFlow.value.entries.map { it.episodeId }
                    fun current() = theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id
                    val add = label(R.string.queue_switch_add)
                    val replace = label(R.string.replace)
                    try {
                        main {
                            activity.setContent { PodciniTheme { ac.mdiq.podcini.ui.screens.PlaylistScreen(playlist.id) } }
                            ac.mdiq.podcini.ui.screens.playLibraryItem(playing) {
                                replaceListeningQueue(capturePlaybackSnapshot(listOf(playing)), playing.id, "Music", confirmSwitch = false)
                            }
                        }
                        await("Music is playing from an ad hoc queue") { current() == playing.id && queued() == listOf(playing.id) }
                        click(label(R.string.playlist_play))
                        await("Compact playlist switch") { find(add) != null && find(replace) != null }
                        assertNull(find(label(R.string.playlist_name)))
                        if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") capture("shared-playlist-switch")
                        click(add)
                        await("Both podcast episodes appended without switching playback") {
                            current() == playing.id && queued() == listOf(playing.id, first.id, second.id)
                        }
                        click(second.title!!)
                        click(add)
                        await("Selecting one episode appends only that episode") {
                            current() == playing.id && queued() == listOf(playing.id, first.id, second.id, second.id)
                        }
                        click(label(R.string.playlist_play))
                        await("Queue switch offered before pressing Back") { find(replace) != null }
                        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                        await("Dismissing the dialog leaves playback and the queue in place") {
                            find(replace) == null && current() == playing.id && queued() == listOf(playing.id, first.id, second.id, second.id)
                        }
                        click(label(R.string.playlist_play))
                        click(replace)
                        await("Podcast playlist is now playing") {
                            current() == first.id && queued() == listOf(first.id, second.id) &&
                                actQueueFlow.value.linkedPlaylistId == playlist.id
                        }
                        click(label(R.string.ui_shuffle))
                        click(add)
                        await("Shuffle appends the whole playlist without interrupting playback") {
                            current() == first.id && queued().take(2) == listOf(first.id, second.id) &&
                                queued().drop(2).sorted() == listOf(first.id, second.id).sorted()
                        }
                        click(label(R.string.ui_shuffle))
                        click(replace)
                        await("Shuffle starts the playlist and keeps its source link") {
                            queued().sorted() == listOf(first.id, second.id).sorted() && current() == queued().first() &&
                                actQueueFlow.value.unshuffledEntryIds.size == 2 && actQueueFlow.value.linkedPlaylistId == playlist.id
                        }
                    } finally {
                        realm.writeBlocking {
                            delete(query(QueueEntry::class, "queueId == $0", playlist.id).find())
                            findLatest(playlist)?.let { delete(it) }
                        }
                    }
                }
            }
        }
    }

    private fun withLocalEpisode(kind: String = "", trackTitle: String = "A very long episode title about the night sky and the places we call home", queued: Boolean = false, block: (Episode) -> Unit) {
        val id = getEntityId()
        val wave = File(context.cacheDir, "compact-player-$id.wav")
        val size = 16000 * 2 * 60
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        wave.outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
        val item = runBlocking { upsert(Episode().apply {
            this.id = id; contentKind = kind; title = trackTitle
            if (kind == "music") {
                artist = "June Bell"
                tags.addAll(listOf("Tags/Time/Evening", "Genre/Electronic/Ambient", "Mood/Calm"))
                val cover = File(context.cacheDir, "review-cover.jpg")
                if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true" && cover.isFile)
                    addImage(ac.mdiq.podcini.storage.model.Image(android.net.Uri.fromFile(cover).toString(), purpose = "music-thumbnail"))
            }
            description = "A field recording from the observatory."; parentTitle = "The Observatory"; fileUrl = wave.absolutePath; mimeType = "audio/wav"; duration = 60000
        }) {} }
        val entry = if (queued) realm.writeBlocking {
            copyToRealm(QueueEntry().apply { this.id = getEntityId(); queueId = actQueueFlow.value.id; episodeId = item.id })
        } else null
        try {
            block(item)
        } finally {
            main { theatres[0].mPlayerFlow.value?.let { it.pause(false); it.setAsCurMedia(null) } }
            realm.writeBlocking {
                if (entry != null) findLatest(entry)?.let { delete(it) }
                delete(query(RecordingLyrics::class, "episodeId == $0", id).find())
                delete(query(Episode::class, "id == $0", id).find())
            }
            wave.delete()
        }
    }
}
