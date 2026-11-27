package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LyricsIntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun independentRecordingsRetainManualLyricsAndDetectExternalEdits() = runBlocking {
        AppConfig.awaitInitialized()
        val audio = File.createTempFile("lyrics-fixture", ".mp3", context.cacheDir)
        val files = LyricFiles(audio.path)
        val sibling = File(audio.parentFile, files.name("lrc"))
        val a = Song(-100123L, Recording("Song", "A"), audio.path, true)
        val b = a.copy(id = a.id - 1, location = "", tags = Recording("Song", "B"))
        try {
            val original = "[00:02.000]Original"
            val manual = Lyrics("manual", a.tags, listOf(LyricLine("Revised", 4500)))
            sibling.writeText(original)
            val baseline = files.snapshot()
            assertEquals("Original", LyricsRepository.lookup(a, false).selected!!.lines.single().text)
            LyricsRepository.save(a, manual)
            LyricsRepository.save(b, manual.copy(track = b.tags, lines = listOf(LyricLine("Different"))))
            assertEquals("Different", LyricsRepository.lookup(b, true).selected!!.lines.single().text)
            sibling.writeText("external")
            assertFalse(files.write("lrc", exportLyrics(manual.lines), baseline, false))
            assertEquals("external", sibling.readText())
            assertTrue(files.write("lrc", exportLyrics(manual.lines), baseline, true))
            assertEquals(manual, LyricsRepository.lookup(a, false).selected)
            LyricsRepository.written(a, sibling.readText())
            LyricsRepository.reset(a)
            assertNull(LyricsRepository.lookup(a, false).selected)
            assertTrue(runCatching { LyricFiles("content://unavailable/track").write("lrc", "unchanged", null, false) }.isFailure)
            assertEquals("Different", LyricsRepository.lookup(b, false).selected!!.lines.single().text)
        } finally {
            realm.write { delete(query(RecordingLyrics::class, "episodeId IN $0", listOf(a.id,b.id)).find()) }
            sibling.delete()
            audio.delete()
        }
    }

    @Test fun simultaneousPlayersAndRapidTrackChangesKeepLookupsIndependent() = runBlocking {
        AppConfig.awaitInitialized()
        val songs = (1..3).map { i -> Song(-80000L - i, Recording("Track $i", "Artist"), "", true) }
        try {
            for (song in songs) LyricsRepository.save(song, Lyrics("manual", song.tags, listOf(LyricLine(song.tags.title))))
            val firstPlayer = async(start = CoroutineStart.UNDISPATCHED) {
                LyricsRepository.playbackResults.first { (s, result) -> s == songs[2] && result.selected != null }
            }
            val secondPlayer = async(start = CoroutineStart.UNDISPATCHED) {
                LyricsRepository.playbackResults.first { (s, result) -> s == songs[1] && result.selected != null }
            }
            LyricsRepository.playing(0, songs[0])
            LyricsRepository.playing(1, songs[1])
            LyricsRepository.playing(0, songs[2])
            withTimeout(5000) {
                assertEquals(songs[2].tags, firstPlayer.await().second.selected!!.track)
                assertEquals(songs[1].tags, secondPlayer.await().second.selected!!.track)
            }
        } finally {
            realm.write { delete(query(RecordingLyrics::class, "episodeId IN $0", songs.map { it.id }).find()) }
        }
    }

    @Test fun documentTreeWritesAndLostAccessRetainTheAppCopy() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.uiAutomation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
        val provider = android.net.Uri.parse("content://studio.camille.podcini.foldertest")
        val resolver = context.contentResolver
        try {
            val tree = android.net.Uri.parse(resolver.call(provider, "seed", context.packageName, null)!!.getString("uri"))
            val audio = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "root/Music/Night/Track.wav")
            val files = LyricFiles(audio.toString())
            assertTrue(files.write("lrc", "[00:02.000]Hello", files.snapshot(), false))
            val before = files.snapshot()
            assertEquals("[00:02.000]Hello", before["lrc"])
            resolver.call(provider, "fail", "true", null)
            assertTrue(runCatching { files.write("lrc", "oops", before, false) }.isFailure)
            resolver.call(provider, "fail", "false", null)
            assertEquals(before, files.snapshot())
        } finally {
            resolver.call(provider, "fail", "false", null)
            inst.uiAutomation.dropShellPermissionIdentity()
        }
    }

    /** Opt-in benchmark. Place the JamendoLyrics audio and line annotations in cache/lyrics-fixtures. */
    @Test fun englishAndFrenchSinging() = runBlocking {
        val directory = File(context.cacheDir, "lyrics-fixtures")
        assumeTrue(File(directory, "en.mp3").isFile)
        val misses = mutableListOf<String>()
        for (lang in listOf("en", "fr")) {
            val annotations = JSONArray(File(directory, "$lang.json").readText())
            val expected = (0 until annotations.length()).map { annotations.getJSONObject(it) }
            val lyrics = expected.map { LyricLine(it.getString("text")) } + LyricLine("unrelated zirconium lepidolite verse")
            AppConfig.awaitInitialized()
            val song = Song(if (lang == "en") -907001 else -907002, Recording(lang, ""), File(directory, "$lang.mp3").path, true)
            val original = Lyrics("fixture", song.tags, lyrics)
            val result = try {
                LyricsRepository.save(song, original)
                LyricsTimingWorker.start(context, song, original, false)
                val work = java.util.UUID.fromString(LyricsRepository.timingRow(song.id)!!.timingId)
                val finished = withTimeout(25 * 60_000L) {
                    androidx.work.WorkManager.getInstance(context).getWorkInfoByIdFlow(work).first { it?.state?.isFinished == true }
                }
                assertEquals(androidx.work.WorkInfo.State.SUCCEEDED, finished!!.state)
                val row = LyricsRepository.timingRow(song.id)!!
                assertEquals(original, ac.mdiq.podcini.storage.model.libraryJson.decodeFromString<Lyrics>(row.manual))
                ac.mdiq.podcini.storage.model.libraryJson.decodeFromString<Lyrics>(row.timingProposal).lines
            } finally {
                realm.write { delete(query(RecordingLyrics::class, "episodeId == $0", song.id).find()) }
            }
            val errors = expected.mapIndexedNotNull { index, row ->
                result[index].start?.let { abs(it - (row.getDouble("start") * 1000).toInt()) }
            }.sorted()
            val high = expected.mapIndexedNotNull { index, row ->
                result[index].takeUnless { it.needsReview }?.start?.let { abs(it - (row.getDouble("start") * 1000).toInt()) }
            }
            File(directory, "$lang-results.json").writeText(JSONArray(result.mapIndexed { index, line ->
                org.json.JSONObject().apply { put("index",index); put("start",line.start); put("needsReview",line.needsReview) }
            }).toString())
            val summary = "$lang matched=" + errors.size + "/" + expected.size + " within1s=" + errors.count { it <= 1000 } +
                " confidentWithin1s=" + high.count { it <= 1000 } + "/" + high.size + " medianMs=" + errors.getOrNull(errors.size/2) + " maxMs=" + errors.lastOrNull()
            android.util.Log.i("LyricsBenchmark", summary)
            assertNull(result.last().start)
            if (errors.isEmpty() || errors[errors.size/2] > 1000) misses += summary
        }
        assertTrue(misses.joinToString(), misses.isEmpty())
    }
    @Test fun liveRecordingMatches() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveLyrics") == "true")
        val recordings = listOf(
            Recording("Love Nwantiti", "CKay", "CKay the First", 145000),
            Recording("love nwantiti (ah ah ah)", "CKay", "CKay The First", 145000),
            Recording("Blinding Lights", "The Weeknd", "After Hours", 200000),
            Recording("Hello", "Adele", "25", 295000),
            Recording("bad guy", "Billie Eilish", "WHEN WE ALL FALL ASLEEP, WHERE DO WE GO?", 194000)
        )
        for (recording in recordings) {
            val (choices, _) = OnlineLyrics.search(recording) {}
            val selected = clearMatch(recording, choices)
            android.util.Log.i("RecordingMatch", "${recording.title}: ${selected?.source}, ${selected?.track}, ${selected?.lines?.size} lines")
            assertNotNull(recording.title, selected)
            assertEquals(normalized(recording.album), normalized(selected!!.track.album))
            if (recording.title == "Love Nwantiti") {
                assertTrue(selected.recordingLookup)
                assertEquals(10620, selected.lines.first { it.text.isNotBlank() }.start)
            }
            assertTrue(selected.timed)
            assertTrue(selected.lines.maxOf { it.start ?: 0 } <= recording.duration + 1500)
        }
    }
}

