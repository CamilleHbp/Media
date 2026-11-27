package ac.mdiq.podcini.ui.compose

import org.junit.Assert.*
import org.junit.Test

class ReferenceKeyTest {
    private class DatabaseValue {
        override fun equals(other: Any?): Boolean = error("Must not read database fields")
        override fun hashCode(): Int = error("Must not read database fields")
    }

    @Test fun snapshotKeysNeverCompareOrHashDatabaseEntities() {
        val snapshot = listOf(DatabaseValue())
        val sameContents = snapshot.toMutableList()
        assertEquals(ReferenceKey(snapshot), ReferenceKey(snapshot))
        assertEquals(ReferenceKey(snapshot).hashCode(), ReferenceKey(snapshot).hashCode())
        assertNotEquals(ReferenceKey(snapshot), ReferenceKey(sameContents))
        assertEquals(ReferenceKey(null), ReferenceKey(null))
    }
}
