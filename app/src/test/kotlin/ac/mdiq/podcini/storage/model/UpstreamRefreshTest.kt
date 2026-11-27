package ac.mdiq.podcini.storage.model

import io.github.xilinjia.krdb.ext.realmListOf
import org.junit.Assert.*
import org.junit.Test

class UpstreamRefreshTest {
    @Test fun `refresh keeps full descriptions and playback history while updating metadata`() {
        val saved = Episode().apply {
            description = "The full article previously fetched from the episode website."
            position = 12_000
            playedPosition = 24_000
            playbackCompletionTime = 1234
            paymentLink = "https://example.com/support"
        }
        val refreshed = Episode().apply {
            description = "Short RSS summary"
            transcriptMetas = realmListOf(TranscriptMeta("https://example.com/captions.vtt", "text/vtt", "en", null))
            aiContent = true
            paymentLink = ""
        }

        saved.updateFromOther(refreshed)

        assertEquals("The full article previously fetched from the episode website.", saved.description)
        assertEquals("https://example.com/captions.vtt", saved.transcriptMetas.single().url)
        assertEquals(true, saved.aiContent)
        assertEquals("https://example.com/support", saved.paymentLink)
        assertEquals(12_000, saved.position)
        assertEquals(24_000, saved.playedPosition)
        assertEquals(1234L, saved.playbackCompletionTime)
    }

    @Test fun `refresh accepts longer descriptions and retains captions when not provided`() {
        val saved = Episode().apply {
            description = "Summary"
            transcriptMetas = realmListOf(TranscriptMeta("https://example.com/captions.vtt", "text/vtt", "en", null))
        }
        saved.updateFromOther(Episode().apply { description = "A more complete description" })
        assertEquals("A more complete description", saved.description)
        assertEquals(1, saved.transcriptMetas.size)
    }

    @Test fun `medium and AI-only feed changes trigger a refresh without changing preferences`() {
        val saved = Feed().apply { medium = "podcast"; introSkip = 30 }
        val refreshed = Feed().apply { medium = "music"; aiContent = true }
        assertTrue(saved.differentFrom(refreshed))
        saved.updateFromOther(refreshed)
        assertEquals("music", saved.medium)
        assertEquals(true, saved.aiContent)
        assertEquals(30, saved.introSkip)
        assertFalse(saved.differentFrom(refreshed))
        refreshed.aiContent = false
        assertTrue(saved.differentFrom(refreshed))
        refreshed.medium = ""
        saved.updateFromOther(refreshed)
        assertEquals("music", saved.medium)
        assertEquals(false, saved.aiContent)
    }
}
