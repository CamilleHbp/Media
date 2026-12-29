package ac.mdiq.podcini.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricTimelineTest {
    @Test fun onlyWakeForBoundariesRenderedByTheCurrentView() {
        val timeline = LyricTimeline(listOf(
            LyricLine("Two words", 1000, words = listOf(LyricWord("Two ", 1100, 1300), LyricWord("words", 1400, 6000))),
            LyricLine("", 3000), LyricLine("Outro", 5000)))
        assertEquals(1000, timeline.nextChangeAfter(0, words = true))
        assertEquals(1100, timeline.nextChangeAfter(1000, words = true))
        assertEquals(1300, timeline.nextChangeAfter(1100, words = true))
        assertEquals(1400, timeline.nextChangeAfter(1300, words = true))
        assertEquals(3000, timeline.nextChangeAfter(1000, words = false))
        assertEquals(3000, timeline.nextChangeAfter(1400, words = true))
        assertEquals(5000, timeline.nextChangeAfter(3000, words = true))
        assertNull(timeline.nextChangeAfter(5000, words = true))
    }

    @Test fun repeatedStaleClockSamplesDoNotReplayACue() {
        val clock = LyricsClock()
        clock.sample(2210)
        for (sample in listOf(1980L, 1980L, 1990L, 1995L)) {
            clock.sample(sample)
            assertEquals(2210, clock.position)
        }
        clock.sample(1980, discontinuity = true)
        assertEquals(1980, clock.position)
    }

    @Test fun instrumentalCuesClearTheHighlightAndHoldTheLastSungRow() {
        val timeline = LyricTimeline(listOf(LyricLine("", 0), LyricLine("Verse", 14780),
            LyricLine("", 39690), LyricLine("Chorus", 42100), LyricLine("", 208880)))
        assertEquals(listOf("Verse", "Chorus"), timeline.lines.map { it.text })
        assertEquals(-1, timeline.cueAt(0)!!.anchor)
        assertEquals(0, timeline.activeIndex(39689))
        assertEquals(-1, timeline.activeIndex(39690))
        assertEquals(0, timeline.cueAt(40000)!!.anchor)
        assertEquals(1, timeline.activeIndex(42100))
        assertEquals(1, timeline.cueAt(210000)!!.anchor)
        assertEquals(-1, timeline.activeIndex(210000))
    }

    @Test fun unreadableWordTimestampsFallBackToTheSavedLineCue() {
        val words = listOf(LyricWord("One ", 38020, 39670), LyricWord("two ", 39670, 39700),
            LyricWord("three ", 39700, 39730), LyricWord("four ", 39730, 39760), LyricWord("five", 39760, 40300))
        val crowded = LyricLine("One two three four five", 38020, words = words)
        val good = LyricLine("Next line", 40470, words = listOf(LyricWord("Next ", 40470, 40780), LyricWord("line", 40780, 41000)))
        val timeline = LyricTimeline(listOf(crowded, good))
        assertEquals(crowded.copy(words = emptyList()), timeline.lines.first())
        assertEquals(good, timeline.lines.last())
        assertEquals(1, timeline.activeIndex(40470))
        assertEquals(5, crowded.words.size)
    }

    @Test fun followsBoundariesAndSeeksInEitherDirection() {
        val timeline = LyricTimeline(listOf(LyricLine("Last", 12000), LyricLine("First", 2000), LyricLine("Middle", 6000)))
        assertEquals(listOf("First", "Middle", "Last"), timeline.lines.map { it.text })
        assertEquals(-1, timeline.activeIndex(1999))
        assertEquals(0, timeline.activeIndex(2000))
        assertEquals(1, timeline.activeIndex(11999))
        assertEquals(2, timeline.activeIndex(12000))
        assertEquals(0, timeline.activeIndex(3000))
    }

    @Test fun mixedLyricsFollowForwardWithoutMovingUntimedSlots() {
        val timeline = LyricTimeline(listOf(LyricLine("Intro"), LyricLine("Later", 9000), LyricLine("Earlier", 1000)))
        assertEquals(listOf("Intro", "Earlier", "Later"), timeline.lines.map { it.text })
        assertEquals(1, timeline.activeIndex(1000))
        assertEquals(2, timeline.activeIndex(10000))
        val repeated = LyricTimeline(parseLyrics("[00:01][00:09]Chorus\n[00:04]Verse\nUntimed note"))
        assertEquals(listOf(0, 1, 2), listOf(1000, 4000, 9000).map(repeated::activeIndex))
        assertEquals("Untimed note", repeated.lines.last().text)
        assertEquals(-1, LyricTimeline(listOf(LyricLine("Plain text"))).activeIndex(30000))
        assertFalse(LyricTimeline(emptyList()).hasTiming)
    }
}
