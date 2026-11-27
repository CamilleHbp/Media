package ac.mdiq.podcini.storage.model

import org.junit.Assert.*
import org.junit.Test

class LibraryRulesTest {
    @Test fun hierarchyRespectsNamesAndNamespaces() {
        assertTrue(tagMatches("topic:science/space/moon", "topic:science"))
        assertTrue(tagMatches("Science/Space", "science"))
        assertFalse(tagMatches("topic:science-fiction", "topic:science"))
        assertFalse(tagMatches("other:science/space", "topic:science"))
        assertFalse(tagMatches("science/space", "science", descendants = false))
        assertFalse(tagMatches("science", ""))
        assertEquals(listOf("topic:science", "topic:science/space", "topic:science/space/moon"), tagParents("topic:science/space/moon"))
    }

    @Test fun queueAlwaysAdvancesAndOnlyWrapsWhenRepeatIsEnabled() {
        val ids = listOf(7L, 2L, 9L)
        assertEquals(2L, nextListeningId(ids, 7L, false))
        assertEquals(9L, nextListeningId(ids, 2L, false))
        assertNull(nextListeningId(ids, 9L, false))
        assertEquals(7L, nextListeningId(ids, 9L, true))
        assertEquals(7L, nextListeningId(listOf(7L), 7L, true))
        assertNull(nextListeningId(listOf(7L), 7L, false))
        assertNull(nextListeningId(emptyList(), null, true))
        assertEquals(7L, nextListeningId(ids, null, false))
    }

    @Test fun repeatCyclesOffPlaylistCurrentItemOff() {
        val off = ListeningRepeatMode.from(false, false)
        assertEquals(ListeningRepeatMode.OFF, off)
        assertEquals(ListeningRepeatMode.from(true, false), off.next())
        assertEquals(ListeningRepeatMode.from(false, true), off.next().next())
        assertEquals(off, off.next().next().next())
        assertEquals(ListeningRepeatMode.ONE, ListeningRepeatMode.from(true, true))
    }
}
