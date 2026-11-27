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

    @Test fun songsOpenOnLyricsInDetailsAndPlayer() = withActivity { activity ->
        withLocalEpisode(kind = "music", trackTitle = "Night Sky", queued = true) { item ->
            val song = Song(item)
            val line = "A song under the night sky"
            val verse = listOf(line, "You count the lights along the pier", "I lose my place and start again", "The water carries every note")
            runBlocking { LyricsRepository.save(song, Lyrics("manual", song.tags, verse.map { LyricLine(it) })) }
            main { activity.setContent { PodciniTheme { EpisodeScreen(item) } } }
            await("Opening song information shows lyrics before playback") { find(line) != null }
            click(label(R.string.player_open_details))
            await("Song details remain available") { find(label(R.string.description_label)) != null }
            click(label(R.string.lyrics_title))
            await("Lyrics can be reopened from details") { find(line) != null }
            main {
                PlaybackStarter(item).setStartNow(false).start()
                ac.mdiq.podcini.ui.screens.psState = ac.mdiq.podcini.ui.screens.PSState.Expanded
                activity.setContent { PodciniTheme { ac.mdiq.podcini.ui.screens.AVPlayerScreen() } }
            }
            await("Expanded song opens in the full lyrics reader") { find(line) != null && find(label(R.string.lyrics_back)) != null }
            if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") capture("song-lyrics")
            click(label(R.string.lyrics_back))
            await("Reader returns to standard player controls") { find(label(R.string.player_bookmark)) != null }
            main { ac.mdiq.podcini.ui.screens.psState = ac.mdiq.podcini.ui.screens.PSState.PartiallyExpanded }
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
            if (kind == "music") artist = "June Bell"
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
