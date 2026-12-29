package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.ui.screens.AVPlayerScreen
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.psState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import ac.mdiq.podcini.storage.model.Episode
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import ac.mdiq.podcini.ui.compose.PodciniTheme
import ac.mdiq.podcini.ui.compose.playerDetailSections
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import android.graphics.Bitmap
import java.io.File
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import org.junit.Assert.*
import org.junit.Test

class LyricsPlayerUiTest {
    @Test fun readerKeepsScreenOnUntilClosedEvenWithoutPlayback() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(Intent(inst.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val open = androidx.compose.runtime.mutableStateOf(false)
        val item = Episode().apply { id = getEntityId(); title = "Reader fixture" }
        var host: android.view.View? = null
        try {
            runBlocking { AppConfig.awaitInitialized() }
            inst.runOnMainSync {
                activity.setContent {
                    host = androidx.compose.ui.platform.LocalView.current
                    if (open.value) PodciniTheme { LyricsPanel(item, player = null) }
                }
            }
            for (visible in listOf(false, true, false)) {
                inst.runOnMainSync { open.value = visible }
                val deadline = android.os.SystemClock.elapsedRealtime() + 5000
                var applied = false
                while (!applied && android.os.SystemClock.elapsedRealtime() < deadline) {
                    inst.runOnMainSync { applied = host?.keepScreenOn == visible }
                    if (!applied) Thread.sleep(16)
                }
                inst.runOnMainSync { assertEquals(visible, host?.keepScreenOn) }
            }
        } finally { inst.runOnMainSync { activity.finish() } }
    }

    @Test fun emptyFieldsHaveNoPreviewSections() {
        val item = Episode().apply {
            artist = "  "; album = "  "; addComment("\n", addition = false); description = "<p><br></p>"
            tags.add(" ")
        }
        assertTrue(playerDetailSections(item, "").isEmpty())
        item.addComment("A note to keep", addition = false)
        item.album = "Night passages"
        assertEquals(listOf(R.string.archive_notes, R.string.player_album), playerDetailSections(item, "").map { it.first })
    }

    @Test fun trackChangeWhileViewingLyricsAndEditingTheSecondRecording() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = inst.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val first = Episode().apply { id = getEntityId(); title = "The last night train"; artist = "June Bell"; addComment("Listen to the piano motif after the second verse.", addition = false); tags.add("Evening") }
        val second = Episode().apply { id = getEntityId(); title = "Across the harbour"; artist = "Elia Grey" }
        val wave = File(ctx.cacheDir, "lyrics-player-ui.wav")
        val sampleBytes = 16000 * 2 * 32
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + sampleBytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(sampleBytes)
        wave.outputStream().use { it.write(header.array()); it.write(ByteArray(sampleBytes)) }
        fun prepare(item: Episode) {
            inst.runOnMainSync { PlaybackStarter(item).setStartNow(false).start() }
            val deadline = android.os.SystemClock.elapsedRealtime() + 15000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                val player = theatres[0].mPlayerFlow.value
                if (player?.curMediaFlow?.value?.id == item.id && (player.isPrepared || player.isPaused)) return
                Thread.sleep(100)
            }
            fail("Player did not prepare " + item.title)
        }
        fun waitText(label: String): AccessibilityNodeInfo {
            fun visible(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (node == null) emptyList()
                else listOf(node) + (0 until node.childCount).flatMap { visible(node.getChild(it)) }
            var labels = emptyList<String>()
            val deadline = android.os.SystemClock.elapsedRealtime() + 30000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                inst.uiAutomation.clearCache()
                val nodes = visible(inst.uiAutomation.rootInActiveWindow)
                labels = nodes.mapNotNull { it.text?.toString() }.filter { it.isNotBlank() }
                nodes.firstOrNull { it.text?.toString()?.uppercase() in listOf("LATER", "PLUS TARD") }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                nodes.firstOrNull { it.isVisibleToUser && (it.text?.toString()?.contains(label) == true || it.contentDescription?.toString() == label) }?.let { return it }
                Thread.sleep(80)
            }
            throw AssertionError("Missing " + label + " in " + labels)
        }
        fun click(label: String) {
            val deadline = android.os.SystemClock.elapsedRealtime() + 5000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                var node: AccessibilityNodeInfo? = waitText(label)
                while (node != null && !node.isClickable) node = node.parent
                if (node?.isSelected == true) return
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { inst.waitForIdleSync(); return }
                Thread.sleep(100)
            }
            fail("Could not click " + label)
        }
        val fixtureEntries = listOf(first, second).mapIndexed { index, item -> QueueEntry().apply {
            id = getEntityId(); queueId = actQueueFlow.value.id; episodeId = item.id; position = Long.MIN_VALUE + 1000L * (index + 1)
        } }
        var previousState = PSState.PartiallyExpanded
        inst.runOnMainSync { previousState = psState }
        try {
            runBlocking {
                AppConfig.awaitInitialized()
                for (item in listOf(first, second)) {
                    item.fileUrl = wave.absolutePath
                    item.mimeType = "audio/wav"
                    item.duration = 32000
                    upsert(item) {}
                    val song = Song(item)
                    LyricsRepository.save(song, Lyrics("LRCLIB", song.tags, parseLyrics("""[00:00.00]<00:00.00>Past the <00:01.30>sleeping houses<00:03.00>
[00:04.00]Through the station light
[00:08.00]Silver on the water
[00:12.00]A whistle in the night
[00:16.00]Fold the map between us
[00:20.00]Leave the windows wide
[00:20.650]Chorus one
[00:20.950]Chorus two
[00:21.210]Chorus three
[00:21.560]Chorus four
[00:24.00]When the city opens
[00:28.00]Meet me on the other side""")))
                }
            }
            realm.writeBlocking { fixtureEntries.forEach { it.queueId = actQueueFlow.value.id; copyToRealm(it) } }
            prepare(first)
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.currentQueueEntryId.value = fixtureEntries.first().id }
            inst.runOnMainSync {
                psState = PSState.Expanded
                activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) { AVPlayerScreen() } } }
            }
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("capture") == null) return
                inst.waitForIdleSync(); Thread.sleep(1000)
                val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
                File(ctx.cacheDir, name + ".png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            waitText(ctx.getString(R.string.player_details_notes))
            waitText(first.comment)
            capture("player-details-preview")
            assertTrue(inst.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(ctx.getString(R.string.player_album)).isEmpty())
            click(ctx.getString(R.string.lyrics_title))
            waitText("Past the sleeping houses")
            fun waitSelected(line: String) {
                val deadline = android.os.SystemClock.elapsedRealtime() + 7000
                while (android.os.SystemClock.elapsedRealtime() < deadline) {
                    inst.uiAutomation.clearCache()
                    var node: AccessibilityNodeInfo? = waitText(line)
                    while (node != null) {
                        if (node.isSelected || node.isChecked) return
                        node = node.parent
                    }
                    Thread.sleep(50)
                }
                fail("Lyric did not follow playback: " + line)
            }
            fun checkRapidChorus() {
                val player = theatres[0].mPlayerFlow.value!!
                inst.runOnMainSync { player.seekTo(20650) }
                waitSelected("Chorus one")
                val names = listOf("Chorus one", "Chorus two", "Chorus three", "Chorus four")
                val seen = mutableListOf(0)
                fun focused(node: AccessibilityNodeInfo?): Int? {
                    if (node == null) return null
                    val index = names.indexOf(node.text?.toString())
                    if (index >= 0 && node.isVisibleToUser) {
                        var ancestor: AccessibilityNodeInfo? = node
                        while (ancestor != null) {
                            if (ancestor.isChecked || ancestor.isSelected) return index
                            ancestor = ancestor.parent
                        }
                    }
                    for (i in 0 until node.childCount) focused(node.getChild(i))?.let { return it }
                    return null
                }
                inst.runOnMainSync { player.playPause() }
                val deadline = android.os.SystemClock.elapsedRealtime() + 6000
                while (android.os.SystemClock.elapsedRealtime() < deadline && seen.last() != 3) {
                    inst.uiAutomation.clearCache()
                    focused(inst.uiAutomation.rootInActiveWindow)?.let { if (seen.last() != it) seen += it }
                    inst.runOnMainSync {
                        if (player.getPosition() >= 21600 && player.isPlaying) player.pause(false)
                    }
                    Thread.sleep(30)
                }
                inst.runOnMainSync { if (player.isPlaying) player.pause(false) }
                assertTrue("Selected lines during continuous playback: $seen", seen.size >= 2 && seen.last() == 3 && seen == seen.sorted())
            }
            checkRapidChorus()
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.seekTo(28000) }
            capture("player-timed-last-line")
            waitSelected("Meet me on the other side")
            val allLinesFit = inst.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("Past the sleeping houses").any { it.isVisibleToUser }
            if (!allLinesFit) {
                val tabs = android.graphics.Rect().also { waitText(ctx.getString(R.string.lyrics_title)).getBoundsInScreen(it) }
                val footer = android.graphics.Rect().also { waitText(ctx.getString(R.string.player_open_lyrics)).getBoundsInScreen(it) }
                val x = footer.centerX().toFloat()
                val from = tabs.bottom + 100f
                val to = footer.top - 100f
                val down = android.os.SystemClock.uptimeMillis()
                fun touch(action: Int, y: Float) {
                    val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
                    inst.uiAutomation.injectInputEvent(event, true); event.recycle()
                }
                touch(android.view.MotionEvent.ACTION_DOWN, from)
                for (step in 1..10) { Thread.sleep(20); touch(android.view.MotionEvent.ACTION_MOVE, from + (to - from) * step / 10) }
                touch(android.view.MotionEvent.ACTION_UP, to)
                waitText(ctx.getString(R.string.lyrics_follow))
                click(ctx.getString(R.string.lyrics_follow))
                waitSelected("Meet me on the other side")
            }
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.seekTo(4000) }
            waitSelected("Through the station light")
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.playPause() }
            waitSelected("Silver on the water")
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.pause(false) }
            capture("player-lyrics-preview")
            click(ctx.getString(R.string.player_open_lyrics))
            waitText(first.title!!)
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.seekTo(9000) }
            waitText("Silver on the water")
            if (InstrumentationRegistry.getArguments().getString("capture") != null) {
                inst.waitForIdleSync()
                Thread.sleep(1400)
                val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
                File(ctx.cacheDir, "lyrics-reader.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            inst.uiAutomation.clearCache()
            assertTrue(inst.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("LRCLIB").isEmpty())
            fun checkSeek(line: String, expected: IntRange) {
                click(line)
                val deadline = android.os.SystemClock.elapsedRealtime() + 5000
                var position = -1
                while (position !in expected && android.os.SystemClock.elapsedRealtime() < deadline) {
                    inst.runOnMainSync { position = theatres[0].mPlayerFlow.value!!.getPosition() }
                    if (position !in expected) Thread.sleep(50)
                }
                assertTrue("Seek to $expected reached $position", position in expected)
            }
            checkRapidChorus()
            inst.runOnMainSync { theatres[0].mPlayerFlow.value!!.seekTo(9000) }
            waitSelected("Silver on the water")
            click(ctx.getString(R.string.lyrics_options))
            click(ctx.getString(R.string.lyrics_reset))
            waitText(ctx.getString(R.string.lyrics_reset_body))
            click(ctx.getString(R.string.cancel_label))
            waitText("Silver on the water")
            assertFalse(realm.query(RecordingLyrics::class, "episodeId == $0", first.id).first().find()?.manual.isNullOrBlank())
            click(ctx.getString(R.string.lyrics_options))
            click(ctx.getString(R.string.lyrics_shift))
            val field = waitText("0")
            val edit = generateSequence(field) { it.parent }.first { it.isEditable }
            fun setOffset(seconds: String) {
                val arguments = android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, seconds)
                }
                assertTrue(edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments))
            }
            setOffset("86401")
            waitText(ctx.getString(R.string.lyrics_shift_range))
            capture("lyrics-offset-error")
            setOffset("-0,25")
            waitText("-0,25")
            click(ctx.getString(R.string.cancel_label))
            click(ctx.getString(R.string.lyrics_options))
            click(ctx.getString(R.string.lyrics_tap))
            click("Through the station light")
            waitSelected("Through the station light")
            capture("lyrics-timing-selection")
            click(ctx.getString(R.string.cancel_label))
            waitText(ctx.getString(R.string.lyrics_options))
            checkSeek("Fold the map between us", 16000..16999)
            checkSeek("A whistle in the night", 12000..12999)
            prepare(second)
            waitText(second.title!!)
            click(ctx.getString(R.string.lyrics_back))
            waitText(ctx.getString(R.string.player_open_details))
            capture("player-empty-fields")
            assertTrue(inst.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(first.comment).isEmpty())
            assertFalse(playerDetailSections(second, "").any { it.first == R.string.archive_notes || it.first == R.string.player_album })
            click(ctx.getString(R.string.lyrics_title))
            click(ctx.getString(R.string.player_open_lyrics))
            click(ctx.getString(R.string.lyrics_options))
            click(ctx.getString(R.string.lyrics_edit))
            waitText(ctx.getString(R.string.lyrics_preview_action))
            inst.uiAutomation.clearCache()
            assertTrue(inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(first.title!!).isNullOrEmpty())
        } finally {
            runBlocking { theatres[0].mPlayerFlow.value?.curMediaScope?.coroutineContext?.get(Job)?.cancelAndJoin() }
            inst.runOnMainSync {
                theatres[0].mPlayerFlow.value?.let { it.pause(false); it.setAsCurMedia(null); it.prevMedia = null }
                psState = previousState
                activity.finish()
            }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "id IN $0", fixtureEntries.map { it.id }).find())
                delete(query(RecordingLyrics::class, "episodeId IN $0", listOf(first.id, second.id)).find())
                delete(query(Episode::class, "id IN $0", listOf(first.id, second.id)).find())
            }
            wave.delete()
        }
    }
}

