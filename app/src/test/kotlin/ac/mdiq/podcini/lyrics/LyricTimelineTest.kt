package ac.mdiq.podcini.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricTimelineTest {
    @Test fun followsBoundariesAndSeeksInEitherDirection() {
        val timeline = LyricTimeline(listOf(LyricLine("Last", 12000), LyricLine("First", 2000), LyricLine("Middle", 6000)))
        assertEquals(listOf("First", "Middle", "Last"), timeline.lines.map { it.text })
        assertEquals(-1, timeline.activeIndex(1999))
        assertEquals(0, timeline.activeIndex(2000))
        assertEquals(1, timeline.activeIndex(11999))
        assertEquals(2, timeline.activeIndex(12000))
        assertEquals(0, timeline.activeIndex(3000))
    }

    @Test fun untimedPassagesDoNotBecomeActiveOrDisturbTimedIndices() {
        val timeline = LyricTimeline(listOf(LyricLine("Intro"), LyricLine("Later", 9000), LyricLine("Earlier", 1000)))
        assertEquals(2, timeline.activeIndex(1000))
        assertEquals(1, timeline.activeIndex(10000))
        assertEquals(-1, LyricTimeline(listOf(LyricLine("Plain text"))).activeIndex(30000))
        assertFalse(LyricTimeline(emptyList()).hasTiming)
    }
}
