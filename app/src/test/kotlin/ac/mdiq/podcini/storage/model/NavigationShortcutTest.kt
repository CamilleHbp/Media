package ac.mdiq.podcini.storage.model

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class NavigationShortcutTest {
    @Test fun existingPreferencesKeepShortcutDisabled() {
        val prefs = decodeBrowsePreferences("""{"start":"folders","homeCards":false}""")
        assertNull(prefs.navigationShortcut)
        assertEquals("folders", prefs.start)
        assertFalse(prefs.homeCards)
    }

    @Test fun nestedFolderShortcutSurvivesRestartAndCanBeRemovedWithoutLosingPins() {
        val target = LibraryDestination("folders", folderId = "content://provider/tree/root", documentId = "root/Audio/French", title = "French")
        val pin = LibraryPin("navigation", "My audio", target)
        val prefs = LibraryBrowsePreferences(pins = listOf(pin), navigationShortcut = pin)
        val restored = decodeBrowsePreferences(libraryJson.encodeToString(prefs))
        assertEquals(pin, restored.navigationShortcut)
        val disabled = decodeBrowsePreferences(libraryJson.encodeToString(restored.copy(navigationShortcut = null)))
        assertNull(disabled.navigationShortcut)
        assertEquals(listOf(pin), disabled.pins)
    }
    @Test fun multiplePinsMigrateWithoutReplacingLegacyAndKeepOrderAfterRestart() {
        val first = LibraryPin("navigation", "Folders", LibraryDestination("folders"))
        val second = LibraryPin("", "Tags", LibraryDestination("tags"))
        val prefs = LibraryBrowsePreferences(navigationShortcut = first).pinToDrawer(second)
        assertNull(prefs.navigationShortcut)
        assertEquals(2, prefs.drawerPins().size)
        assertEquals(2, prefs.pinToDrawer(second).drawerPins().size)
        val order = prefs.drawerOrder().reversed()
        val restored = decodeBrowsePreferences(libraryJson.encodeToString(prefs.copy(navigationOrder = order)))
        assertEquals(order, restored.drawerOrder())
        val removed = restored.removeDrawerPin(first.id)
        assertEquals(listOf(second.destination), removed.drawerPins().map { it.destination })
        assertFalse(removed.drawerOrder().contains("pin:navigation"))
        assertTrue(removed.drawerOrder().containsAll(listOf("listen", "music", "podcasts", "search")))
    }
}
