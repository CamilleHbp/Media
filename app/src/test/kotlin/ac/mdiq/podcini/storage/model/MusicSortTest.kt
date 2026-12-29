package ac.mdiq.podcini.storage.model

import ac.mdiq.podcini.storage.library.musicTitleKey
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.*
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSortTest {
    @Test fun musicStartsAtTitleAndRestoresExplicitOrder() {
        val prefs = decodeBrowsePreferences("{}")
        assertEquals(EPISODE_TITLE_ASC.code, prefs.sectionDestination("music").sort)
        val restored = decodeBrowsePreferences(libraryJson.encodeToString(prefs.copy(musicSort = ARTIST_DESC.code)))
        assertEquals(ARTIST_DESC.code, restored.sectionDestination("music").sort)
        assertEquals(DATE_DESC.code, restored.sectionDestination("podcasts").sort)
    }

    @Test fun accentsAndCaseDoNotSeparateTitles() {
        assertEquals("a cote", musicTitleKey("À CÔTE\u0301"))
        assertEquals(listOf("À bord", "Azur", "Été", "Fin"), listOf("Fin", "Azur", "Été", "À bord").sortedBy(::musicTitleKey))
    }
}
