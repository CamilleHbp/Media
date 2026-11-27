package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.Rating
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.Realm
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.nio.file.Files

class PlaylistQueueSyncTest {
    @Test fun migrationLeavesExistingSessionsUnlinkedWithoutChangingTheirEntries() {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "playlist-migration-").toFile()
        val current = createRealmConfiguration(root.absolutePath)
        @Suppress("UNCHECKED_CAST")
        val schema = current.schema as Set<kotlin.reflect.KClass<out io.github.xilinjia.krdb.types.TypedRealmObject>>
        val old = io.github.xilinjia.krdb.RealmConfiguration.Builder(schema).directory(root.absolutePath).name("Podcini.realm").schemaVersion(176).build()
        try {
            var db = Realm.open(old)
            try { db.writeBlocking {
                // Emulate default values supplied for newly added scalar fields.
                copyToRealm(PlayQueue().apply { id = LISTENING_QUEUE_ID; linkedPlaylistId = 0; previousLinkedPlaylistId = 0; originName = "Keep" })
                copyToRealm(Episode().apply { id = 1; position = 42000 })
                copyToRealm(QueueEntry().apply { id = 10; queueId = LISTENING_QUEUE_ID; episodeId = 1; originPlaylistId = 20 })
            } } finally { db.close() }
            db = Realm.open(current)
            try {
                val session = db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
                assertEquals(-1L, session.linkedPlaylistId); assertEquals(-1L, session.previousLinkedPlaylistId)
                assertEquals("Keep", session.originName)
                assertEquals(10L, db.query(QueueEntry::class).first().find()!!.id)
                assertEquals(42000, db.query(Episode::class).first().find()!!.position)
            } finally { db.close() }
        } finally { root.deleteRecursively() }
    }

    private class Fixture : Closeable {
        val directory = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "playlist-sync-").toFile()
        var db = Realm.open(createRealmConfiguration(directory.absolutePath))
        init { db.writeBlocking {
            copyToRealm(PlayQueue().apply { id = LISTENING_QUEUE_ID; libraryModelVersion = 1; name = "Session" })
            copyToRealm(PlayQueue().apply { id = 10; name = "Source" })
            copyToRealm(PlayQueue().apply { id = 11; name = "Smart"; smart = true; ruleFavourite = true })
            (1L..6L).forEach { copyToRealm(Episode().apply { id = it; title = "Item $it"; duration = 100000; position = 12000 }) }
            (1L..2L).forEach { copyToRealm(QueueEntry().apply { id = 100 + it; queueId = 10; episodeId = it; position = it * 10000 }) }
        } }
        fun session() = db.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
        fun entries() = db.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find()
        fun ids() = entries().map { it.episodeId }
        suspend fun start(ids: List<Long> = listOf(1, 2), playlist: Long = 10, first: Long = ids.first()) {
            assertTrue(installPlaybackSnapshot(db, PlaybackSnapshot.fromIds(ids), first, "Source", playlist, true))
        }
        suspend fun sync(ids: List<Long>) = reconcileLinkedPlaylist(db, session().linkedPlaylistId, session().sessionGeneration, ids)
        suspend fun add(id: Long) { db.write { copyToRealm(QueueEntry().apply {
            this.id = getEntityId(); queueId = 10; episodeId = id; position = id * 10000
        }) } }
        fun reopen() { db.close(); db = Realm.open(createRealmConfiguration(directory.absolutePath)) }
        override fun close() { db.close(); directory.deleteRecursively() }
    }
    private suspend fun await(check: () -> Boolean) = withTimeout(15000) { while (!check()) delay(25) }

    @Test fun liveManualChangesPreserveCursorPositionAndEntryIdsAcrossRestart() = runBlocking {
        Fixture().use { f ->
            f.start()
            val original = f.entries().map { it.id }
            var observer = launch(Dispatchers.Default) { observePlaylistQueueSync(f.db) }
            try {
                f.add(3)
                await { f.ids() == listOf(1L, 2L, 3L) }
                assertEquals(original, f.entries().take(2).map { it.id })
                assertEquals(original.first(), f.session().currentEntryId)
                assertEquals(12000, f.db.query(Episode::class, "id == 1").first().find()!!.position)
                observer.cancelAndJoin()
                f.reopen()
                observer = launch(Dispatchers.Default) { observePlaylistQueueSync(f.db) }
                f.add(4)
                await { f.ids() == listOf(1L, 2L, 3L, 4L) }
                assertEquals(original, f.entries().take(2).map { it.id })
            } finally { observer.cancelAndJoin() }
        }
    }

    @Test fun exclusionsDuplicateExtrasDeferredRemovalAndDeletionRemainLocal() = runBlocking {
        Fixture().use { f ->
            f.start(); f.sync(listOf(1, 2))
            val current = f.session().currentEntryId
            f.db.write {
                val session = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
                session.playlistExcludedIds.add(2)
                delete(query(QueueEntry::class, "queueId == $0 AND episodeId == 2", LISTENING_QUEUE_ID).find())
                copyToRealm(QueueEntry().apply { id = getEntityId(); queueId = LISTENING_QUEUE_ID; episodeId = 2; position = 30000 })
            }
            f.sync(listOf(1)); f.sync(listOf(1, 2, 3))
            assertEquals(listOf(1L, 2L, 3L), f.ids())
            assertEquals(-1L, f.entries()[1].originPlaylistId)
            f.sync(listOf(3))
            assertEquals(current, f.session().currentEntryId)
            assertEquals(listOf(1L, 2L, 3L), f.ids())
            f.db.write {
                query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!.currentEntryId = f.entries().last().id
            }
            f.sync(listOf(3))
            assertEquals(listOf(2L, 3L), f.ids())
            val before = f.entries().map { it.id }
            f.db.write { delete(query(PlayQueue::class, "id == 10").find()) }
            f.sync(emptyList())
            assertEquals(-1L, f.session().linkedPlaylistId)
            assertEquals(before, f.entries().map { it.id })
        }
    }

    @Test fun undoRestoresLinkOverridesAndRejectsOldGeneration() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.db.write { query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!.let {
                it.playlistExcludedIds.add(4); it.playlistOrderOverridden = true
                it.unshuffledEntryIds.addAll(f.entries().reversed().map { e -> e.id })
            } }
            val oldGeneration = f.session().sessionGeneration
            f.start(listOf(5, 6), -1)
            reconcileLinkedPlaylist(f.db, 10, oldGeneration, listOf(1, 2, 3))
            assertEquals(listOf(5L, 6L), f.ids())
            val s = f.session()
            val restore = ListeningRestore(s.previousOrigins.toList(), s.previousName, s.previousCurrentId,
                s.previousPosition, s.previousRepeat, s.previousContinuous, s.updated, s.previousEntryIndex,
                s.previousLinkedPlaylistId, s.previousPlaylistSourceIds.toList(), s.previousPlaylistExcludedIds.toSet(),
                s.previousPlaylistOrderOverridden, s.previousUnshuffledIndices.toList())
            assertTrue(installPlaybackSnapshot(f.db, PlaybackSnapshot.fromIds(s.previousIds), 1, "Undo", -1, true, restore))
            assertEquals(10L, f.session().linkedPlaylistId)
            assertTrue(f.session().playlistOrderOverridden)
            assertTrue(4L in f.session().playlistExcludedIds)
            assertEquals(f.entries().reversed().map { it.id }, f.session().unshuffledEntryIds.toList())
            f.sync(listOf(1, 2, 3, 4))
            assertEquals(listOf(1L, 2L, 3L), f.ids())
        }
    }

    @Test fun smartMembershipChangesAreObservedWithoutReplacingCurrentItem() = runBlocking {
        Fixture().use { f ->
            f.db.write { query(Episode::class, "id == 1").first().find()!!.setRating(Rating.GOOD) }
            f.start(listOf(1), 11)
            val current = f.session().currentEntryId
            val observer = launch(Dispatchers.Default) {
                observePlaylistQueueSync(f.db) { id -> playlistItemsFlow(id, f.db, incrementalLibraryCatalogue(f.db, flowOf(97 to emptyList()))) }
            }
            try {
                await { f.session().playlistExcludedIds.contains(1) }
                f.db.write { query(Episode::class, "id == 2").first().find()!!.setRating(Rating.GOOD) }
                await { f.ids().contains(2) }
                f.db.write { query(Episode::class, "id == 1").first().find()!!.setRating(Rating.UNRATED) }
                await { !f.session().playlistSourceIds.contains(1) }
                assertEquals(current, f.session().currentEntryId)
                assertEquals(12000, f.db.query(Episode::class, "id == 1").first().find()!!.position)
                val next = f.entries().first { it.episodeId == 2L }.id
                f.db.write { query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!.currentEntryId = next }
                await { f.ids() == listOf(2L) }
                f.db.write { query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!.currentEntryId = 0 }
                f.db.write { query(Episode::class, "id == 3").first().find()!!.setRating(Rating.GOOD) }
                await { f.ids().contains(3) }
                assertEquals(0L, f.session().currentEntryId)
            } finally { observer.cancelAndJoin() }
        }
    }

    @Test fun concurrentReplacementMakesStaleReconciliationHarmless() = runBlocking {
        Fixture().use { f ->
            f.start()
            val generation = f.session().sessionGeneration
            coroutineScope {
                launch { repeat(20) { reconcileLinkedPlaylist(f.db, 10, generation, listOf(1, 2, 3)) } }
                launch { f.start(listOf(5, 6), -1) }
            }
            assertEquals(listOf(5L, 6L), f.ids())
            assertEquals(-1L, f.session().linkedPlaylistId)
        }
    }
}
