package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.ui.compose.PodciniTheme
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

class LyricsContinuousPlaybackTest {
    // Line starts for the 144.535-second album recording, LRCLIB 18654177.
    private val cues = listOf(10620, 11330, 13440, 16240, 18810, 21460, 25880, 28560, 31290, 33370, 36050, 39380, 42140, 44120, 45720, 47380, 49170, 50940, 52460, 54350, 56140, 57700, 59560, 61210, 62570, 64330, 66680, 69310, 72940, 75530, 78210, 80770, 83060, 85050, 87610, 90370, 93620, 95790, 97530, 98920, 100870, 102590, 104100, 106010, 107720, 109320, 111100, 112990, 114260, 116360, 118840, 121610, 124670, 127110, 129520, 130940, 132140, 133610)
    @Test fun followsEveryCueOnUninterruptedPlayback() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val activity = inst.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking { AppConfig.awaitInitialized() }
        val albumTest = InstrumentationRegistry.getArguments().getString("realCkayRecording") == "true"
        val wave = File(ctx.cacheDir, if (albumTest) "ckay-test-album.wav" else "lyrics-continuous.wav")
        val duration = if (albumTest) android.media.MediaMetadataRetriever().use {
            it.setDataSource(wave.absolutePath)
            it.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toInt()
        } else 144535
        if (!albumTest) {
            val pcm = ByteBuffer.allocate(duration * 16 * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (cue in cues) for (i in 0 until 1600) {
                pcm.putShort((cue * 16 + i) * 2, (12000 * sin(i * 2 * Math.PI * 440 / 16000)).toInt().toShort())
            }
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.capacity())
            wave.outputStream().use { it.write(header.array()); it.write(pcm.array()) }
        }
        val item = runBlocking { upsert(Episode().apply {
            id = getEntityId()
            title = if (albumTest) "Love Nwantiti" else "Continuous playback"
            artist = if (albumTest) "CKay" else "Fixture"
            if (albumTest) album = "CKay the First"
            fileUrl = wave.absolutePath
            mimeType = "audio/wav"; this.duration = duration
        }) {} }
        val song = Song(item)
        val match = if (albumTest) runBlocking {
            checkNotNull(LyricsRepository.lookup(song, online = true, force = true).selected)
        } else null
        val lines = match?.lines?.filter { it.text.isNotBlank() } ?: cues.mapIndexed { index, time ->
            LyricLine("Cue $index" + if (index % 4 == 2) " with enough words to wrap across the reading area" else "", time)
        }
        val starts = lines.map { it.start!! }
        if (albumTest) {
            assertEquals("LRCLIB", match!!.source)
            assertEquals(cues, starts)
        }
        val lastBlank = match?.lines?.lastOrNull()?.takeIf { it.text.isBlank() }?.start ?: duration
        val labels = lines.mapTo(mutableSetOf()) { it.text }
        fun selectedRows(node: AccessibilityNodeInfo?, selected: Boolean, rows: MutableList<Pair<String, Int>>) {
            if (node == null || !node.isVisibleToUser) return
            val active = selected || node.isSelected || node.isChecked
            val label = node.text?.toString().orEmpty()
            if (active && label in labels) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                rows += label to bounds.top
            }
            for (i in 0 until node.childCount) selectedRows(node.getChild(i), active, rows)
        }
        try {
            if (!albumTest) runBlocking { LyricsRepository.save(song, Lyrics("fixture", song.tags, lines)) }
            inst.runOnMainSync { PlaybackStarter(item).setStartNow(false).start() }
            val ready = SystemClock.elapsedRealtime() + 15000
            while (SystemClock.elapsedRealtime() < ready && theatres[0].mPlayerFlow.value?.let {
                it.curMediaFlow.value?.id == item.id && (it.isPrepared || it.isPaused)
            } != true) Thread.sleep(50)
            val player = checkNotNull(theatres[0].mPlayerFlow.value)
            inst.runOnMainSync {
                activity.setContent { PodciniTheme {
                    Column(Modifier.fillMaxSize()) {
                        LyricsPreview(item, player, Modifier.fillMaxWidth().weight(1f)) {}
                        Box(Modifier.fillMaxWidth().weight(2f)) { LyricsPanel(item, player) }
                    }
                } }
            }
            // Connect accessibility and wait for both lyric layouts before the first short cue.
            val automation = inst.uiAutomation
            fun countFirst(node: AccessibilityNodeInfo?): Int {
                if (node == null || !node.isVisibleToUser) return 0
                return (if (node.text?.toString() == lines.first().text) 1 else 0) +
                    (0 until node.childCount).sumOf { countFirst(node.getChild(it)) }
            }
            val layoutDeadline = SystemClock.elapsedRealtime() + 15000
            var layouts = 0
            while (layouts < 2 && SystemClock.elapsedRealtime() < layoutDeadline) {
                automation.clearCache()
                layouts = countFirst(automation.rootInActiveWindow)
                if (layouts < 2) Thread.sleep(50)
            }
            assertEquals("Both lyrics views ready before starting playback", 2, layouts)
            inst.runOnMainSync { player.play() }
            val seen = mutableSetOf<Int>()
            val anchors = mutableListOf<Int>()
            val tolerance = (ctx.resources.displayMetrics.density * 24).toInt()
            val deadline = SystemClock.elapsedRealtime() + duration + 15000
            var observedOutro = false
            var position = 0
            while (position < duration - 600 && SystemClock.elapsedRealtime() < deadline) {
                inst.runOnMainSync { position = player.getPlayerPosition() }
                val index = cues.indexOfLast { it <= position }
                if (index >= 0 && position - cues[index] > 250 && position < lastBlank - 250) {
                    val rows = mutableListOf<Pair<String, Int>>()
                    inst.uiAutomation.clearCache()
                    selectedRows(inst.uiAutomation.rootInActiveWindow, false, rows)
                    var after = 0
                    inst.runOnMainSync { after = player.getPlayerPosition() }
                    if (index == cues.indexOfLast { it <= after }) {
                        rows.sortBy { it.second }
                        assertEquals("Active lyrics at $position ms", listOf(lines[index].text, lines[index].text), rows.map { it.first })
                        if (anchors.isEmpty()) anchors.addAll(rows.map { it.second })
                        rows.forEachIndexed { view, row ->
                            assertTrue("Cue $index at $position ms in view $view: top ${row.second}, expected ${anchors[view]}",
                                abs(row.second - anchors[view]) <= tolerance)
                        }
                        if (seen.add(index) && albumTest)
                            android.util.Log.i("PodciniVocalTest", "line=${index + 1} playerMs=$position bothViews=true")
                    }
                }
                if (albumTest && position >= lastBlank + 250) {
                    val rows = mutableListOf<Pair<String, Int>>()
                    automation.clearCache()
                    selectedRows(automation.rootInActiveWindow, false, rows)
                    assertEquals("Only the preview retains the final text after the blank cue", listOf(lines.last().text), rows.map { it.first })
                    observedOutro = true
                }
                Thread.sleep(90)
            }
            assertEquals(cues.indices.toSet(), seen)
            if (albumTest && lastBlank < duration - 1000) assertTrue("Visited the final blank cue", observedOutro)
        } finally {
            inst.runOnMainSync { theatres[0].mPlayerFlow.value?.let { it.pause(false); it.setAsCurMedia(null) }; activity.finish() }
            realm.writeBlocking {
                delete(query(RecordingLyrics::class, "episodeId == $0", item.id).find())
                delete(query(Episode::class, "id == $0", item.id).find())
            }
            if (!albumTest) wave.delete()
        }
    }
}
