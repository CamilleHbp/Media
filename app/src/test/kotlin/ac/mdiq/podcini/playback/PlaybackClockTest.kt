package ac.mdiq.podcini.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackClockTest {
    @Test fun stalledOffloadTimestampDoesNotFreezeTheReader() {
        val clock = PlaybackClock()
        clock.update(39597, 0, true, 1f, reset = true)
        assertEquals(39637, clock.update(40597, 40, true, 1f))
        assertEquals(69597, clock.update(39597, 30000, true, 1f))
        assertEquals(70597, clock.update(39800, 31000, true, 1f))
        assertEquals(71597, clock.update(71597, 32000, true, 1f))
    }

    @Test fun seekPauseResumeAndSpeedChangesAnchorAtTheEvent() {
        val clock = PlaybackClock()
        clock.update(60500, 500, true, 1f)
        assertEquals(32000, clock.update(32000, 1000, true, 1f, reset = true))
        assertEquals(37000, clock.update(32000, 6000, false, 1f))
        assertEquals(37000, clock.update(32000, 17000, true, 1f))
        assertEquals(38000, clock.update(32000, 18000, true, 2f))
        assertEquals(40000, clock.update(32000, 19000, true, 2f))
        assertEquals(0, clock.update(0, 20000, false, 1f, reset = true))
    }
}
