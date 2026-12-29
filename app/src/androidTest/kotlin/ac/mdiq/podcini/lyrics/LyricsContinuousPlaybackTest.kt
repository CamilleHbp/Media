package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.capturePlaybackSnapshot
import ac.mdiq.podcini.storage.database.replaceListeningQueue
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.ui.compose.PodciniTheme
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
    @Test fun animatesForwardBetweenSparsePlaybackSamples() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(Intent(inst.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking { AppConfig.awaitInitialized() }
        val timeline = LyricTimeline(List(10) { LyricLine("Line $it", it * 2000) })
        val position = mutableIntStateOf(0)
        var renderedList: LazyListState? = null
        var bounds = androidx.compose.ui.geometry.Rect.Zero
        var following = true
        try {
            val firstLayout = java.util.concurrent.CountDownLatch(1)
            inst.runOnMainSync {
                activity.setContent {
                    val list = rememberLazyListState()
                    renderedList = list
                    following = rememberLyricFollow(list, 1L).value
                    FollowLyricLine(list, timeline, timeline.activeIndex(position.intValue), position, following)
                    LazyColumn(Modifier.height(160.dp).fillMaxWidth().onGloballyPositioned {
                        bounds = it.boundsInWindow()
                        firstLayout.countDown()
                    }, state = list) {
                        items(timeline.lines.size) { Text(timeline.lines[it].text, Modifier.height(48.dp)) }
                    }
                }
            }
            assertTrue("Fixture rendered", firstLayout.await(30, java.util.concurrent.TimeUnit.SECONDS))
            fun assertOffset(time: Int, index: Int, fraction: Float) {
                inst.runOnMainSync { position.intValue = time }
                val deadline = SystemClock.elapsedRealtime() + 3000
                var matches = false
                do {
                    inst.runOnMainSync {
                        val list = renderedList ?: return@runOnMainSync
                        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                        matches = row != null && list.firstVisibleItemIndex == index &&
                            abs(list.firstVisibleItemScrollOffset - row.size * fraction) <= 1f
                    }
                    if (!matches) Thread.sleep(16)
                } while (!matches && SystemClock.elapsedRealtime() < deadline)
                assertTrue("Expected line $index at fraction $fraction at ${time}ms", matches)
            }
            val scale = android.provider.Settings.Global.getFloat(inst.targetContext.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

            assertOffset(1000, 0, 0f)
            assertOffset(1999, 0, 0f)
            // No intermediate media samples arrive. The UI must still draw a continuous transition.
            val offsets = mutableListOf<Int>()
            val finished = java.util.concurrent.CountDownLatch(1)
            val frames = object : android.view.Choreographer.FrameCallback {
                override fun doFrame(time: Long) {
                    val list = checkNotNull(renderedList)
                    val height = list.layoutInfo.visibleItemsInfo.first().size
                    offsets += list.firstVisibleItemIndex * height + list.firstVisibleItemScrollOffset
                    if (list.firstVisibleItemIndex == 1) finished.countDown()
                    else android.view.Choreographer.getInstance().postFrameCallback(this)
                }
            }
            inst.runOnMainSync {
                android.view.Choreographer.getInstance().postFrameCallback(frames)
                position.intValue = 2000
            }
            val arrived = finished.await(4, java.util.concurrent.TimeUnit.SECONDS)
            inst.runOnMainSync { android.view.Choreographer.getInstance().removeFrameCallback(frames) }
            assertTrue("Arrived at cue on the display clock", arrived)
            assertTrue("Never scroll backward: $offsets", offsets.zipWithNext().all { (a, b) -> b >= a })
            if (scale > 0f) assertTrue("Expected intermediate rendered offsets: $offsets", offsets.distinct().size >= 4)
            android.util.Log.i("LyricScrollCheck", "scale=$scale frameOffsets=$offsets")
            assertOffset(3400, 1, 0f)
            assertOffset(3999, 1, 0f)
            assertOffset(12000, 6, 0f)
            val down = SystemClock.uptimeMillis()
            fun touch(action: Int, fraction: Float) = inst.runOnMainSync {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.center.x,
                    bounds.top + bounds.height * fraction, 0)
                try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN, 0.3f)
            repeat(8) { i ->
                Thread.sleep(25)
                touch(MotionEvent.ACTION_MOVE, 0.3f + i * 0.08f)
            }
            touch(MotionEvent.ACTION_UP, 0.86f)
            inst.runOnMainSync {
                assertFalse("Dragging pauses follow", following)
                position.intValue = 8000
            }
            val resumeDeadline = SystemClock.elapsedRealtime() + 8000
            var resumed = false
            while (!resumed && SystemClock.elapsedRealtime() < resumeDeadline) {
                Thread.sleep(50)
                inst.runOnMainSync { resumed = following }
            }
            assertTrue("Reading resumes automatically after browsing", resumed)
            assertOffset(8000, 4, 0f)
            assertOffset(1000, 0, 0f)
        } finally { inst.runOnMainSync { activity.finish() } }
    }

    // Line starts for the 144.535-second album recording, LRCLIB 18654177.
    private val cues = listOf(10620, 11330, 13440, 16240, 18810, 21460, 25880, 28560, 31290, 33370, 36050, 39380, 42140, 44120, 45720, 47380, 49170, 50940, 52460, 54350, 56140, 57700, 59560, 61210, 62570, 64330, 66680, 69310, 72940, 75530, 78210, 80770, 83060, 85050, 87610, 90370, 93620, 95790, 97530, 98920, 100870, 102590, 104100, 106010, 107720, 109320, 111100, 112990, 114260, 116360, 118840, 121610, 124670, 127110, 129520, 130940, 132140, 133610)
    @Test fun followsEveryCueOnUninterruptedPlayback() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val activity = inst.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking { AppConfig.awaitInitialized() }
        val args = InstrumentationRegistry.getArguments()
        val sidecar = args.getString("sidecarFixture")
        val cave = args.getString("realCaveRecording") == "true" || sidecar == "cave"
        val mohand = args.getString("realMohandRecording") == "true" || sidecar == "mohand"
        val albumTest = mohand || cave || args.getString("realCkayRecording") == "true"
        val wave = File(ctx.cacheDir, when {
            mohand -> "la-go-test.mp3"
            cave -> "the-cave-test.mp3"
            albumTest -> "ckay-test-album.wav"
            else -> "lyrics-continuous.wav"
        })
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
            contentKind = "music"
            title = if (mohand) "La go est sympa" else if (cave) "The Cave" else if (albumTest) "Love Nwantiti" else "Continuous playback"
            artist = if (mohand) "Mohand Baha" else if (cave) "Mumford & Sons" else if (albumTest) "CKay" else "Fixture"
            if (albumTest) album = if (mohand) "Paradoxe" else if (cave) "Sigh No More" else "CKay the First"
            fileUrl = wave.absolutePath
            mimeType = if (cave || mohand) "audio/mpeg" else "audio/wav"; this.duration = duration
        }) {} }
        val song = Song(item)
        val match = if (sidecar != null) {
            val value = Lyrics("fixture", song.tags, parseLyrics(File(ctx.cacheDir, "$sidecar.lrc").readText()))
            runBlocking { LyricsRepository.save(song, value) }
            value
        } else if (albumTest) runBlocking {
            checkNotNull(LyricsRepository.lookup(song, online = true, force = true).selected)
        } else null
        val lines = match?.lines?.filter { it.text.isNotBlank() } ?: cues.mapIndexed { index, time ->
            LyricLine("Cue $index" + if (index % 4 == 2) " with enough words to wrap across the reading area" else "", time)
        }
        val starts = lines.map { it.start!! }
        if (albumTest && sidecar == null) {
            assertEquals("LRCLIB", match!!.source)
            if (cave) {
                assertTrue(duration in 217000..217999)
                assertEquals(14780, starts.first())
                assertEquals(listOf(39690, 64240, 126610, 165170, 208880),
                    match.lines.filter { it.text.isBlank() }.map { it.start })
            } else if (mohand) {
                assertEquals(46, starts.size)
                val saved = match.copy(lines = parseLyrics(exportLyrics(match.lines)))
                runBlocking { LyricsRepository.save(song, saved) }
                val reopened = runBlocking { LyricsRepository.lookup(song, online = false).selected!! }
                assertEquals(starts, reopened.lines.filter { it.text.isNotBlank() }.map { it.start })
                val passage = LyricTimeline(reopened.lines).lines.first { it.start == 38020 }
                assertTrue("Use the line cue when whole word timings are compressed", passage.words.isEmpty())
                assertEquals(listOf(35340, 38020, 40470, 41410, 43150), starts.filter { it in 35000..45000 })
            } else assertEquals(cues, starts)
        }
        val playbackCues = match?.lines ?: lines
        val labels = lines.mapTo(mutableSetOf()) { it.text.trim() }
        fun selectedRows(node: AccessibilityNodeInfo?, selected: Boolean, rows: MutableList<Pair<String, Int>>) {
            if (node == null || !node.isVisibleToUser) return
            val active = selected || node.isSelected || node.isChecked
            val label = node.text?.toString().orEmpty().trim()
            if (active && label in labels) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                rows += label to bounds.top
            }
            for (i in 0 until node.childCount) selectedRows(node.getChild(i), active, rows)
        }
        fun composeRoot(view: View): RootForTest? {
            if (view is RootForTest) return view
            if (view is ViewGroup) for (i in 0 until view.childCount) composeRoot(view.getChildAt(i))?.let { return it }
            return null
        }
        fun selectedComposeRows(node: SemanticsNode, rows: MutableList<Pair<String, Int>>) {
            if (node.config.getOrNull(SemanticsProperties.Selected) == true) {
                val label = node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.trim()
                if (label in labels) rows += label!! to node.boundsInWindow.top.toInt()
            }
            node.children.forEach { selectedComposeRows(it, rows) }
        }
        try {
            if (!albumTest) runBlocking {
                // Stored order mirrors multi-stamp LRC choruses interleaved with untimed text.
                val stored = lines.filterIndexed { i, _ -> i % 2 == 0 } + LyricLine("Untimed note") +
                    lines.filterIndexed { i, _ -> i % 2 == 1 }
                LyricsRepository.save(song, Lyrics("fixture", song.tags, stored))
            }
            runBlocking {
                replaceListeningQueue(capturePlaybackSnapshot(listOf(item)), item.id, item.title.orEmpty(), confirmSwitch = false)
            }
            inst.runOnMainSync { PlaybackStarter(item).setStartNow(false).start() }
            val ready = SystemClock.elapsedRealtime() + 15000
            while (SystemClock.elapsedRealtime() < ready && theatres[0].mPlayerFlow.value?.let {
                it.curMediaFlow.value?.id == item.id && (it.isPrepared || it.isPaused)
            } != true) Thread.sleep(50)
            val player = checkNotNull(theatres[0].mPlayerFlow.value)
            inst.runOnMainSync {
                val offload = checkNotNull(player.castPlayer).trackSelectionParameters.audioOffloadPreferences
                assertEquals("Music remains eligible for offload with timed lyrics",
                    androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED,
                    offload.audioOffloadMode)
            }
            inst.runOnMainSync {
                activity.setContent { PodciniTheme {
                    Column(Modifier.fillMaxSize()) {
                        if (!mohand && sidecar == null) LyricsPreview(item, player, Modifier.width(240.dp).weight(1f), caption = true) {}
                        Box(Modifier.fillMaxWidth().weight(2f)) { LyricsPanel(item, player) }
                    }
                } }
            }
            // Connect accessibility and wait for both lyric layouts before the first short cue.
            val automation = inst.uiAutomation
            fun countFirst(node: AccessibilityNodeInfo?): Int {
                if (node == null || !node.isVisibleToUser) return 0
                return (if (node.text?.toString()?.trim() == lines.first().text.trim()) 1 else 0) +
                    (0 until node.childCount).sumOf { countFirst(node.getChild(it)) }
            }
            val layoutDeadline = SystemClock.elapsedRealtime() + 15000
            var layouts = 0
            val views = if (mohand || sidecar != null) 1 else 2
            while (layouts < views && SystemClock.elapsedRealtime() < layoutDeadline) {
                automation.clearCache()
                layouts = countFirst(automation.rootInActiveWindow)
                if (layouts < views) Thread.sleep(50)
            }
            if (layouts != views && albumTest) {
                val screenshot = automation.takeScreenshot()
                if (screenshot != null) File(ctx.cacheDir, "lyric-readiness.png").outputStream().use {
                    screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            assertEquals("Both lyrics views ready before starting playback", views, layouts)
            if (sidecar != null) {
                val offsets = listOf(8000, duration - 36000, 34000)
                for ((pass, offset) in offsets.withIndex()) {
                    inst.runOnMainSync { player.seekTo(offset); player.play() }
                    Thread.sleep(800)
                    val cpu = android.os.Process.getElapsedCpuTime()
                    val begin = SystemClock.elapsedRealtime()
                    while (SystemClock.elapsedRealtime() - begin < 20000) {
                        inst.runOnMainSync {
                            val rows = mutableListOf<Pair<String, Int>>()
                            val root = checkNotNull(composeRoot(activity.window.decorView))
                            selectedComposeRows(root.semanticsOwner.rootSemanticsNode, rows)
                            val position = player.displayPosition()
                            android.util.Log.i("LyricCueProbe", "$sidecar $pass ${SystemClock.elapsedRealtime()} $position ${rows.firstOrNull()?.first.orEmpty()}")
                        }
                        Thread.sleep(500)
                    }
                    android.util.Log.i("LyricCueCPU", "$sidecar $pass ${SystemClock.elapsedRealtime()-begin} ${android.os.Process.getElapsedCpuTime()-cpu}")
                }
                return
            }
            if (mohand) {
                // Seek from a later verse back into the passage reported on the phone.
                // A manual drag must not leave the reader detached after that seek.
                inst.runOnMainSync { player.play(); player.seekTo(80000) }
                fun expectLine(at: Int) {
                    val expected = playbackCues.last { it.start!! <= at }.text.trim()
                    val deadline = SystemClock.elapsedRealtime() + 2200
                    do {
                        automation.clearCache()
                        val selected = mutableListOf<Pair<String, Int>>()
                        selectedRows(automation.rootInActiveWindow, false, selected)
                        if (selected.any { it.first == expected }) return
                        Thread.sleep(30)
                    } while (SystemClock.elapsedRealtime() < deadline)
                    fail("Reader missed the seek to ${at}ms")
                }
                expectLine(80000)
                val rect = Rect().also { activity.window.decorView.getWindowVisibleDisplayFrame(it) }
                val down = SystemClock.uptimeMillis()
                fun drag(action: Int, y: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, rect.exactCenterX(), y, 0)
                    try { automation.injectInputEvent(event, true) } finally { event.recycle() }
                }
                drag(MotionEvent.ACTION_DOWN, rect.exactCenterY())
                repeat(6) { step ->
                    Thread.sleep(25)
                    drag(MotionEvent.ACTION_MOVE, rect.exactCenterY() - (step + 1) * rect.height() / 32f)
                }
                drag(MotionEvent.ACTION_UP, rect.exactCenterY() - 6 * rect.height() / 32f)
                inst.runOnMainSync { player.seekTo(38500) }
                expectLine(38500)
                inst.runOnMainSync { player.seekTo(45100); player.seekTo(41900) }
                expectLine(41900)
                inst.runOnMainSync { player.seekTo(0) }
            }
            inst.runOnMainSync { player.play() }
            val seen = mutableSetOf<Int>()
            val anchors = mutableListOf<Int>()
            val tolerance = (ctx.resources.displayMetrics.density * 24).toInt()
            val deadline = SystemClock.elapsedRealtime() + duration + 15000
            val seenGaps = mutableSetOf<Int>()
            var position = 0
            while (position < duration - 600 && SystemClock.elapsedRealtime() < deadline) {
                inst.runOnMainSync { position = player.getPlayerPosition() }
                val index = playbackCues.indexOfLast { it.start!! <= position }
                val cueStart = playbackCues.getOrNull(index)?.start
                val nextStart = playbackCues.getOrNull(index + 1)?.start ?: duration
                if (cueStart != null && index !in seen && index !in seenGaps &&
                    // Sample after the paced transition, leaving room before the next cue.
                    position - cueStart >= minOf(1180, (nextStart - cueStart) * 2 / 3)) {
                    val rows = mutableListOf<Pair<String, Int>>()
                    var after = 0
                    if (mohand) inst.runOnMainSync {
                        // Read the rendered semantics and player time together. Accessibility IPC
                        // can take longer than the 460 ms cue at 0:51 on a busy emulator.
                        val root = checkNotNull(composeRoot(activity.window.decorView))
                        selectedComposeRows(root.semanticsOwner.rootSemanticsNode, rows)
                        after = player.getPlayerPosition()
                    } else {
                        automation.clearCache()
                        selectedRows(automation.rootInActiveWindow, false, rows)
                        inst.runOnMainSync { after = player.getPlayerPosition() }
                    }
                    if (index == playbackCues.indexOfLast { it.start!! <= after }) {
                        val label = playbackCues[index].text.trim()
                        if (label.isBlank()) {
                            assertTrue("Instrumental cue at $position ms must clear both highlights", rows.isEmpty())
                            seenGaps += index
                        } else {
                            rows.sortBy { it.second }
                            assertEquals("Active lyrics at $position ms", List(views) { label }, rows.map { it.first })
                            if (anchors.isEmpty()) anchors.addAll(rows.map { it.second })
                            rows.forEachIndexed { view, row ->
                                assertTrue("Cue $index at $position ms in view $view: top ${row.second}, expected ${anchors[view]}",
                                    abs(row.second - anchors[view]) <= tolerance)
                            }
                            seen += index
                        }
                    }
                }
                Thread.sleep(20)
            }
            assertEquals(playbackCues.indices.filter { playbackCues[it].text.isNotBlank() }.toSet(), seen)
            assertEquals(playbackCues.indices.filter { playbackCues[it].text.isBlank() && playbackCues[it].start!! < duration - 1000 }.toSet(),
                seenGaps.filter { playbackCues[it].start!! < duration - 1000 }.toSet())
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
