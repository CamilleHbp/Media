package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackSnapshotTest {
    @Test fun persistedIdsAheadOfTheClockCannotCollideAfterRestartOrRestore() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val db = fixture.database
            migrateListeningLibrary(db)
            val futureId = ac.mdiq.podcini.shared.getEntityId() + 1_000_000L
            db.write { copyToRealm(QueueEntry().apply { id = futureId; queueId = 10; episodeId = 100000 }) }
            val snapshot = PlaybackSnapshot.fromIds(100_000L until 101_000L)
            assertTrue(installPlaybackSnapshot(db, snapshot, 100000, "Restored", 10, true))
            val entries = db.query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find()
            assertEquals(1000, entries.size)
            assertTrue(entries.all { it.id > futureId })
            assertEquals(10L, db.query(QueueEntry::class, "id == $0", futureId).first().find()!!.queueId)
            val restoredFeedId = ac.mdiq.podcini.shared.getEntityId() + 1_000_000L
            db.write { copyToRealm(Feed().apply { id = restoredFeedId; title = "Restored subscription" }) }
            seedEntityIds(db)
            assertTrue(ac.mdiq.podcini.shared.getEntityId() > restoredFeedId)
        }
    }

    @Test fun orderedIdsAreFrozenAndActivationPreservesUndo() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val db = fixture.database
            migrateListeningLibrary(db)
            val source = (100_000L until 101_000L).toMutableList()
            val snapshot = PlaybackSnapshot.fromIds(source + source.first())
            source.reverse(); source.clear()
            assertEquals(1001, snapshot.ids.size)
            assertTrue(installPlaybackSnapshot(db, snapshot, 100_100, "First", 10, true))
            fun ids() = db.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().map { it.episodeId }
            assertEquals((100_000L until 101_000L).toList() + 100_000L, ids())
            val sessionBefore = db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
            assertEquals(100100L, db.query(QueueEntry::class, "id == $0", sessionBefore.currentEntryId).first().find()!!.episodeId)
            val before = ids()
            val replacement = PlaybackSnapshot.fromIds(listOf(100005, 100004, 100003))
            assertTrue(installPlaybackSnapshot(db, replacement, 100005, "Second", 11, false) { 100_100L to 42000 })
            assertEquals(listOf(100005L, 100004L, 100003L), ids())
            val session = db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
            assertEquals(before, session.previousIds.toList()); assertEquals(42000, session.previousPosition)
            assertEquals("First", session.previousName); assertTrue(session.undoAvailable)
            val restore = ListeningRestore(session.previousOrigins.toList(), session.previousName, session.previousCurrentId,
                session.previousPosition, session.previousRepeat, session.previousContinuous, session.updated)
            assertTrue(installPlaybackSnapshot(db, PlaybackSnapshot.fromIds(session.previousIds), before.first(), restore.name, -1, true, restore))
            assertEquals(before, ids())
            assertEquals(42000, db.query(Episode::class, "id == 100100").first().find()!!.position)
            assertFalse(db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!.undoAvailable)
            assertEquals(0L, db.query(QueueEntry::class, "queueId < $0", STAGED_QUEUE_BOUNDARY).count().find())
        }
    }

    @Test fun queueSwitchPreservesOccurrencesAndTemporaryCompletionPolicy() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val db = fixture.database
            migrateListeningLibrary(db)
            val old = PlaybackSnapshot.fromIds(listOf(100000L, 100001L, 100000L))
            val next = PlaybackSnapshot.fromIds(listOf(100002L, 100003L, 100004L))
            for (temporary in listOf(true, false)) {
                assertTrue(installPlaybackSnapshot(db, old, 100001L, "From search", -1, true))
                val name = if (temporary) "Temporary" else "Permanent"
                assertTrue(installPlaybackSnapshot(db, next, 100003L, "Next", -1, true, chooseSave = { origin ->
                    assertEquals("From search", origin)
                    QueueSaveChoice(name, temporary)
                }))
                val saved = db.query(PlayQueue::class, "name == $0", name).first().find()!!
                fun savedIds() = db.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", saved.id).find().map { it.episodeId }
                assertEquals(old.ids, savedIds())
                completePlaylistItem(100001L, saved.id, db)
                assertEquals(if (temporary) listOf(100000L, 100000L) else old.ids, savedIds())
                val session = db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
                assertEquals(100003L, db.query(QueueEntry::class, "id == $0", session.currentEntryId).first().find()!!.episodeId)
                try {
                    installPlaybackSnapshot(db, old, 100000L, "Cancelled", -1, true, chooseSave = { throw CancellationException() })
                    fail("Cancellation should stop playback preparation")
                } catch (_: CancellationException) { }
                assertEquals(next.ids, db.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().map { it.episodeId })
            }
        }
    }

    @Test fun cancelledOrFailedStagingLeavesQueueAndUndoUntouchedAndCleansOrphans() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val db = fixture.database
            migrateListeningLibrary(db)
            installPlaybackSnapshot(db, PlaybackSnapshot.fromIds(listOf(100001)), 100001, "Keep", 10, true)
            val snapshot = PlaybackSnapshot.fromIds(100_000L until 101_000L)
            for (failure in listOf(CancellationException("cancel"), IllegalStateException("failure"))) {
                try {
                    installPlaybackSnapshot(db, snapshot, 100000, "Discard", 11, false) { throw failure }
                    fail("Expected staging failure")
                } catch (expected: Exception) { assertSame(failure, expected) }
                val session = db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
                assertEquals("Keep", session.originName); assertFalse(session.undoAvailable)
                assertEquals(listOf(100001L), db.query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find().map { it.episodeId })
                assertEquals(0L, db.query(QueueEntry::class, "queueId < $0", STAGED_QUEUE_BOUNDARY).count().find())
            }
            val missing = PlaybackSnapshot.fromIds(listOf(100007))
            assertFalse(installPlaybackSnapshot(db, missing, 100007, "Deleted", -1, true) {
                db.write { delete(query(Episode::class, "id == 100007").find()) }
                -1L to 0
            })
            assertEquals("Keep", db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!.originName)
            // Simulate a process dying after a staging transaction.
            db.write { copyToRealm(QueueEntry().apply { id = 9999999; queueId = Long.MIN_VALUE + 5; episodeId = 100005 }) }
            migrateListeningLibrary(db)
            assertEquals(0L, db.query(QueueEntry::class, "queueId < $0", STAGED_QUEUE_BOUNDARY).count().find())
        }
    }
}
