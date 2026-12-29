package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.libraryJson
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

    @Test fun downloadedMatchIsVisibleWhileAnotherLookupHoldsTheLock() = runBlocking {
        AppConfig.awaitInitialized()
        val track = Recording("Night", "Artist", "Album", 180000)
        val song = Song(-100125L, track.copy(duration = 180200), "", true)
        val download = Lyrics("LRCLIB", track, listOf(LyricLine("First line", 1200)))
        val locked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        try {
            LyricsRepository.timingEdit(song.id) {
                it.query = libraryJson.encodeToString(track)
                it.cache = libraryJson.encodeToString(listOf(download))
            }
            // The unrelated query has no persisted match and reaches its first callback inside the lock.
            val holder = launch {
                LyricsRepository.lookup(song, false, Recording("Different", "Someone else")) {
                    assertNull(it.selected)
                    locked.complete(Unit)
                    release.await()
                }
            }
            withTimeout(5000) { locked.await() }
            val visible = CompletableDeferred<Lyrics?>()
            val reader = async { LyricsRepository.lookup(song, true) { visible.complete(it.selected) } }
            try {
                assertEquals(download, withTimeout(5000) { visible.await() })
            } finally { release.complete(Unit) }
            holder.join()
            assertEquals(download, reader.await().selected)
            assertEquals(libraryJson.encodeToString(track), LyricsRepository.timingRow(song.id)!!.query)
        } finally {
            release.complete(Unit)
            realm.write { delete(query(RecordingLyrics::class, "episodeId == $0", song.id).find()) }
        }
    }

    @Test fun playbackReusesLocalLyricsWithoutOpeningTheFileAgain() = runBlocking {
        AppConfig.awaitInitialized()
        val audio = File.createTempFile("lyrics-replay", ".mp3", context.cacheDir)
        val song = Song(-100126L, Recording("Night", "Artist"), audio.path, true)
        val sidecar = File(audio.parentFile, LyricFiles(audio.path).name("lrc"))
        try {
            sidecar.writeText("[00:02.000]Original")
            val original = LyricsRepository.lookup(song, online = false, refreshFiles = false).selected
            assertEquals("Original", original!!.lines.single().text)
            sidecar.writeText("[00:03.000]Edited")
            assertEquals(original, LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
            val refreshed = LyricsRepository.lookup(song, online = false).selected
            assertEquals("Edited", refreshed!!.lines.single().text)
            assertEquals(refreshed, LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
            sidecar.delete()
            assertNull(LyricsRepository.lookup(song, online = false).selected)
            assertNull(LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
        } finally {
            realm.write { delete(query(RecordingLyrics::class, "episodeId == $0", song.id).find()) }
            sidecar.delete()
            audio.delete()
        }
    }

    @Test fun cachedPlainDownloadAndEmbeddedTextCanUpgradeOffline() = runBlocking {
        AppConfig.awaitInitialized()
        val song = Song(-100128L, Recording("Night", "Artist", "Album", 180000), "", true)
        val plain = Lyrics("embedded", song.tags, listOf(LyricLine("Opening")))
        val timed = Lyrics("LRCLIB", song.tags.copy(duration = 181500), listOf(LyricLine("Opening", 2400)))
        try {
            LyricsRepository.timingEdit(song.id) {
                it.localLyrics = libraryJson.encodeToString(plain)
                it.localLocation = song.location
                it.downloaded = libraryJson.encodeToString(plain.copy(source = "lyrics.ovh"))
                it.cache = libraryJson.encodeToString(listOf(timed))
                it.query = "3:" + libraryJson.encodeToString(song.tags)
            }
            val result = LyricsRepository.lookup(song, online = false, refreshFiles = false)
            assertEquals(timed, result.selected)
            LyricsRepository.save(song, plain)
            assertEquals(plain, LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
        } finally {
            realm.write { delete(query(RecordingLyrics::class, "episodeId == $0", song.id).find()) }
        }
    }

    @Test fun confirmedDownloadSurvivesAChangeToSearchCandidates() = runBlocking {
        AppConfig.awaitInitialized()
        val track = Recording("Night", "Artist", "Album", 180000)
        val song = Song(-100127L, track.copy(duration = 180200), "", true)
        val downloaded = Lyrics("LRCLIB", track, listOf(LyricLine("First line", 1200)))
        val alternate = Lyrics("LRCLIB", track.copy(title = "Night Live"), listOf(LyricLine("Live intro", 4200)))
        try {
            LyricsRepository.timingEdit(song.id) {
                it.downloaded = libraryJson.encodeToString(downloaded)
                it.query = "3:" + libraryJson.encodeToString(alternate.track)
                it.cache = libraryJson.encodeToString(listOf(alternate))
            }
            assertEquals(downloaded, LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
            assertEquals(downloaded, LyricsRepository.lookup(song, online = false).selected)
        } finally {
            realm.write { delete(query(RecordingLyrics::class, "episodeId == $0", song.id).find()) }
        }
    }

    @Test fun savingFinishesAfterTheReaderClosesAndFollowsTheSameFile() = runBlocking {
        AppConfig.awaitInitialized()
        val song = Song(-100128L, Recording("Night", "Artist", duration = 180000), "/music/night.mp3", true)
        val reopened = song.copy(id = -100129L, location = "file:///music/night.mp3", tags = song.tags.copy(duration = 180200))
        val otherRecording = reopened.copy(id = -100130L, tags = reopened.tags.copy(title = "Night Live"))
        val manual = Lyrics("manual", song.tags, listOf(LyricLine("Saved offline", 1200)))
        try {
            val saving = launch(start = CoroutineStart.UNDISPATCHED) { LyricsRepository.save(song, manual) }
            saving.cancelAndJoin()
            assertEquals(manual, LyricsRepository.lookup(reopened, online = false, refreshFiles = false).selected)
            assertNull(LyricsRepository.lookup(otherRecording, online = false, refreshFiles = false).selected)
            LyricsRepository.reset(reopened)
            assertNull(LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
        } finally {
            realm.write {
                delete(query(RecordingLyrics::class, "episodeId IN $0", listOf(song.id, reopened.id, otherRecording.id)).find())
            }
        }
    }

    /** Run save and verify in separate instrumentation invocations with a process stop in between. */
    @Test fun manualLyricsSurviveProcessRestart() = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("lyricsRestart")
        assumeTrue(phase == "save" || phase == "verify")
        AppConfig.awaitInitialized()
        val song = Song(-100131L, Recording("Restart fixture", "Artist"), "", true)
        val lyrics = Lyrics("manual", song.tags, listOf(LyricLine("Still here after relaunch", 1200)))
        if (phase == "save") {
            LyricsRepository.save(song, lyrics)
        } else {
            try {
                assertEquals(lyrics, LyricsRepository.lookup(song, online = false, refreshFiles = false).selected)
            } finally {
                realm.write { delete(query(RecordingLyrics::class, "episodeId == $0", song.id).find()) }
            }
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

