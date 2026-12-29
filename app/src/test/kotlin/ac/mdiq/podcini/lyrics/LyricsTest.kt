package ac.mdiq.podcini.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricsTest {
    private val track = Recording("Early morning", "North", "Debut", 200000)
    private fun candidate(recording: Recording, timed: Boolean = true) =
        Lyrics("fixture", recording, listOf(LyricLine("hello", if (timed) 0 else null)))

    @Test fun theCaveSelectsTheStudioTimingClosestToTheFileDuration() {
        val album = Recording("The Cave", "Mumford & Sons", "Sigh No More", 220000)
        fun timing(duration: Int, first: Int) = Lyrics("LRCLIB", album.copy(duration = duration),
            listOf(LyricLine("Opening", first), LyricLine("Verse", first + 3000)))
        val short = timing(214000, 11580)
        val providerPick = timing(218000, 14780).copy(recordingLookup = true)
        val longer = timing(220125, 13230)
        val pool = listOf(providerPick, short, longer)
        assertEquals(longer, clearMatch(album, pool))
        assertEquals(providerPick, clearMatch(album.copy(duration = 218100), pool))
        assertEquals(short, clearMatch(album.copy(duration = 214100), pool))
        assertNull(clearMatch(album.copy(duration = 216000), pool))
        assertNull(clearMatch(album, listOf(longer, timing(220200, 19000))))
    }

    @Test fun plainResultsDoNotMaskASynchronizedRecording() {
        val plain = candidate(track, timed = false)
        val synced = candidate(track.copy(duration = track.duration + 1600))
        assertEquals(synced, clearMatch(track, listOf(plain, synced)))
        assertEquals(synced, preferredLyrics(null, plain, synced))
        assertEquals(plain, preferredLyrics(plain, null, synced))
        assertEquals(plain, preferredLyrics(null, plain, null))
        assertEquals(synced, preferredLyrics(null, synced, plain))
    }

    @Test fun exactProviderLookupResolvesConflictingDuplicateTranscriptions() {
        val exact = candidate(track).copy(recordingLookup = true)
        val other = candidate(track).copy(lines = listOf(LyricLine("hello", 5000)))
        assertEquals(exact, clearMatch(track, listOf(other, exact)))
        assertNull(clearMatch(track, listOf(other, exact.copy(recordingLookup = false))))
    }

    @Test fun wordTimingsCannotMoveRepeatedLineCues() {
        val lines = listOf(LyricLine("Again", 1000), LyricLine("Again", 11000), LyricLine("End", 12000))
        val rich = listOf(LyricLine("Again", 10980, words = listOf(LyricWord("Again", 10980, 12500))))
        val merged = mergeWordTimings(lines, rich)
        assertEquals(lines.map { it.start }, merged.map { it.start })
        assertTrue(merged.first().words.isEmpty())
        assertEquals(listOf(LyricWord("Again", 11000, 12000)), merged[1].words)
    }

    @Test fun studioPlainBeatsTimedRemixAndLive() {
        val exact = candidate(track.copy(album = "", duration = 0), false)
        val sorted = ranked(track, listOf(candidate(track.copy(title = "Early Morning (live)")),
            candidate(track.copy(title = "Early morning (radio edit)")), exact, candidate(track.copy(artist = "South"))))
        assertEquals(exact, clearMatch(track, sorted))
    }
    @Test fun ambiguousDurationsAndInstrumentalsRequireSelection() {
        val a = candidate(track.copy(duration = 198000))
        val b = candidate(track.copy(duration = 202000))
        assertNull(clearMatch(track, ranked(track, listOf(a,b))))
        assertNull(clearMatch(track, ranked(track, listOf(a, a.copy(instrumental = true, lines = emptyList())))))
        assertTrue(clearMatch(track, listOf(a.copy(instrumental = true)))!!.instrumental)
    }
    @Test fun exportKeepsWordTimingUntimedLinesRepeatedStampsAndOffset() {
        val input = "[offset:100]\n[00:02.100]<00:02.100>Good <00:02.600>morning<00:03.000>\nuntimed\n[00:12.10][00:22.10]Again"
        val parsed = parseLyrics(input)
        assertEquals(listOf(2000,null,12000,22000), parsed.map { it.start })
        assertEquals(listOf(2000,2500), parsed.first().words.map { it.start })
        assertEquals(parsed.map { it.text }, parseLyrics(exportLyrics(parsed)).map { it.text })
        assertEquals(parsed.first().words, parseLyrics(exportLyrics(parsed)).first().words)
    }
    @Test fun richProviderTimingPreservesSpacesAndPunctuation() {
        val raw = """lines:
- text: "Good morning!"
  start_ms: 120
  end_ms: 430
  words:
  - text: Good
    start_ms: 120
  - text: morning
    start_ms: 270"""
        val line = parseLyricsfile(raw).single()
        assertEquals(listOf(LyricWord("Good ",120,270), LyricWord("morning!",270,430)), line.words)
    }

    @Test fun aFailedProviderDoesNotHideTheSuccessfulProvider() = kotlinx.coroutines.runBlocking {
        val seen = mutableListOf<List<Lyrics>>()
        val exact = candidate(track)
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val providers: List<suspend (Recording) -> List<Lyrics>> = listOf(
            { release.await(); throw java.io.IOException("Unavailable") }, { listOf(exact) })
        val (options, failed) = kotlinx.coroutines.withTimeout(3000) {
            searchSources(track, providers, { error("Unexpected fallback") }) {
                seen += it
                if (it.isNotEmpty()) release.complete(Unit)
            }
        }
        assertTrue(failed)
        assertEquals(exact, options.single())
        assertEquals(exact, seen.first().single())
    }

    @Test fun networkTimeoutsRemainLyricsFailuresAndDoNotEscape() = kotlinx.coroutines.runBlocking {
        val (options, failed) = searchSources(track,
            listOf({ throw java.net.SocketTimeoutException("Unreliable network") }, { throw java.io.IOException("Offline") }),
            { throw java.io.IOException("Fallback offline") }, {})
        assertTrue(failed)
        assertTrue(options.isEmpty())
    }

    @Test fun offsetsApplyToWordsAsWellAsLineStarts() {
        val line = LyricLine("Hi", 2000, 2500, listOf(LyricWord("Hi",2000,2500)))
        assertEquals(LyricLine("Hi", 1000, 1500, listOf(LyricWord("Hi",1000,1500))), line.at(1000))
    }
    @Test fun orderedMatchingKeepsChorusesAndRejectsMissingVerse() {
        val lines = listOf("All the stars", "An entirely different verse", "Le ciel est bleu", "All the stars").map(::LyricLine)
        val tokens = "4100\t All\n4300\t the\n4800\t stars\n7200\t Le\n7500\t ciel\n7800\t est\n8100\t bleu\n11000\t All\n11200\t the\n11700\t stars"
        val aligned = alignLyrics(lines, recognizedWords(tokens))
        assertEquals(listOf(4100,null,7200,11000), aligned.map { it.start })
        assertEquals(lines.map { it.text }, aligned.map { it.text })
    }
    @Test fun missingOpeningWordUsesNearbyWordsAndFlagsTheEstimate() {
        val lyrics = listOf(LyricLine("In the open sky"), LyricLine("Unrelated line of text"))
        val heard = listOf(HeardWord("the", 3800), HeardWord("open", 4100), HeardWord("sky", 4400))
        val result = alignLyrics(lyrics, heard)
        assertEquals(3500, result.first().start)
        assertTrue(result.first().needsReview)
        assertNull(result.last().start)
    }
    @Test fun albumEditionsAndImpossibleDurationsCannotWinAutomaticTiming() {
        val original = Recording("Love Nwantiti", "CKay", "CKay the First", 144535)
        val studio = Lyrics("LRCLIB", original, listOf(LyricLine("Last", 141970)))
        val bad = studio.copy(track = original.copy(duration = 145000), lines = listOf(LyricLine("Last", 170450)))
        val remix = studio.copy(track = original.copy(album = "Love nwantiti (Tiktok Remix)"))
        assertEquals(studio, clearMatch(original, listOf(bad, remix, studio)))
        assertNull(clearMatch(original, listOf(bad, remix)))
        val other = studio.copy(track = original.copy(album = "Single"), lines = listOf(LyricLine("Last", 130000)))
        assertNull(clearMatch(original.copy(album = ""), listOf(studio, other)))
    }

    @Test fun recoversWhenTheMediaClockCorrectsWithoutASeekEvent() {
        val clock = LyricsClock()
        clock.sample(90000)
        clock.sample(10000)
        assertEquals(90000, clock.position)
        clock.sample(10050)
        assertEquals(90000, clock.position)
        clock.sample(10300)
        assertEquals(10300, clock.position)
    }

    @Test fun rapidChorusFollowsTheClockAndAcceptsRealBackwardSeeks() {
        // Millisecond onsets from LRCLIB's CKay entry 16380566.
        val onsets = listOf(66470, 67650, 67950, 68210, 68560, 69700)
        val timeline = LyricTimeline(onsets.map { LyricLine("Chorus", it) })
        val clock = LyricsClock()
        val observed = listOf(67650L, 67950, 67925, -1, 68210, 68560, 68209, 69700).map {
            clock.sample(it)
            timeline.activeIndex(clock.position)
        }
        assertEquals(listOf(1, 2, 2, 2, 3, 4, 4, 5), observed)
        clock.sample(66470, discontinuity = true)
        assertEquals(0, timeline.activeIndex(clock.position))
    }
}

