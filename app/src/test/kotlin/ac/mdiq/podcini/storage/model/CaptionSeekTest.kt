package ac.mdiq.podcini.storage.model

import io.github.xilinjia.krdb.ext.realmListOf
import org.junit.Assert.*
import org.junit.Test

class CaptionSeekTest {
    private fun episode() = Episode().apply {
        captionCues = realmListOf(
            CaptionCue(1_000, 1_900, "First"),
            CaptionCue(2_000, 2_900, "Second"),
            CaptionCue(3_000, 3_900, "Third"),
            CaptionCue(4_000, 4_900, "Fourth")
        )
    }

    @Test fun `a forward seek catches up across several captions immediately`() {
        assertEquals(3, episode().captionIndexAt(4_200, 0))
        assertEquals(2, episode().captionIndexAt(3_000, 0))
    }

    @Test fun `backward seeks and stale indexes recover after replacing captions`() {
        val episode = episode()
        assertEquals(0, episode.captionIndexAt(1_500, 3))
        assertEquals(1, episode.captionIndexAt(2_500, 99))
        assertEquals(-1, episode.captionIndexAt(500, 0))
        assertEquals(3, episode.captionIndexAt(50_000, -1))
        episode.captionCues.clear()
        assertEquals(-1, episode.captionIndexAt(50_000, 3))
    }

    @Test fun `a caption offset change is observable as a changed episode`() {
        val before = episode()
        val after = episode().apply { transcriptStartPos = 30_000 }
        assertNotEquals(before, after)
        assertNotEquals(before.hashCode(), after.hashCode())
    }
}
