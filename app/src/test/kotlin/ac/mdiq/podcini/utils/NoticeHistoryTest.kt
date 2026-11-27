package ac.mdiq.podcini.utils

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class NoticeHistoryTest {
    @Test fun repeatedFailuresAreGroupedWithoutAnotherInterruption() {
        val first = UserNotice(kind = "Download", time = 1000, episodeId = 42)
        val (initial, notify) = recordNotice(emptyList(), first)
        assertTrue(notify)
        val read = initial.map { it.copy(read = true) }
        val (grouped, repeatedNotification) = recordNotice(read, first.copy(id = "second", time = 2000))
        assertFalse(repeatedNotification)
        assertEquals(1, grouped.size)
        assertEquals(first.id, grouped.single().id)
        assertEquals(2, grouped.single().occurrences)
        assertTrue(grouped.single().read)
    }

    @Test fun differentItemsAndLaterFailuresRemainDistinct() {
        val first = UserNotice(kind = "Download", time = 1000, episodeId = 42)
        val (second, notify) = recordNotice(listOf(first), first.copy(id = "other", episodeId = 43))
        assertTrue(notify)
        assertEquals(2, second.size)
        val (later, laterNotification) = recordNotice(second, first.copy(id = "later", time = 1000 + NOTICE_GROUP_MS + 1))
        assertTrue(laterNotification)
        assertEquals(3, later.size)
    }

    @Test fun retentionIsBoundedAndSurvivesSerialization() {
        val now = NOTICE_RETENTION_MS + 1000
        val notices = (0..60).map { UserNotice(id = "$it", kind = "Sync", time = now - it, read = it % 2 == 0) }
        val saved = retainedNotices(notices + UserNotice(kind = "Playback", time = 0), now)
        assertEquals(50, saved.size)
        assertEquals("0", saved.first().id)
        assertEquals("49", saved.last().id)
        assertEquals(saved, Json.decodeFromString<List<UserNotice>>(Json.encodeToString(saved)))
    }

    @Test fun oldHistoryDoesNotSuppressANewFailure() {
        val old = UserNotice(kind = "Sync", time = 0)
        val (notices, notify) = recordNotice(listOf(old), old.copy(id = "new", time = NOTICE_RETENTION_MS + 1))
        assertTrue(notify)
        assertEquals("new", notices.single().id)
        assertEquals(1, notices.single().occurrences)
    }
}
