package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class IncrementalLibraryTest {
    @Test fun changesMatchReferenceAndDoNotMutatePublishedSnapshots() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val db = fixture.database
            val events = Channel<io.github.xilinjia.krdb.notifications.ResultsChange<Episode>>(Channel.UNLIMITED)
            val job = launch { db.query(Episode::class).asFlow().collect { events.send(it) } }
            try {
                val index = LibraryAggregateIndex()
                fun feeds() = db.query(Feed::class, "id > 1000").find().toList()
                val lists = db.query(PlayQueue::class).find().toList()
                var change = withTimeout(10_000) { events.receive() }
                assertTrue(index.update(change, feeds(), 97, true))
                val original = index.snapshot(feeds(), lists, emptyList())
                val mapped = index.mappedRows
                db.write { query(Episode::class, "id == 100001").first().find()!!.position = 1000 }
                change = withTimeout(10_000) { events.receive() }
                assertFalse("Position below completion must not publish aggregate changes", index.update(change, feeds(), 97, true))
                assertEquals(1L, index.mappedRows - mapped)
                db.write {
                    query(Episode::class, "id == 100001").first().find()!!.apply {
                        artist = "New artist"; album = "New album"; tags.add("custom/new/child"); position = duration
                    }
                    delete(query(Episode::class, "id == 100002").find())
                    copyToRealm(Episode().apply { id = 888888; feedId = 10000; title = "Inserted"; contentKind = "music"; artist = "New artist"; album = "New album" })
                }
                change = withTimeout(10_000) { events.receive() }
                index.update(change, feeds(), 97, true)
                val now = index.snapshot(feeds(), lists, emptyList())
                val reference = libraryCatalogue(change.list, feeds(), lists, 97)
                assertEquals(reference.facets, now.facets)
                assertEquals(reference.tagCounts, now.tagCounts)
                assertEquals(reference.creators.toSet(), now.creators.toSet())
                assertEquals(reference.albums.associate { it.key to it.itemIds }, now.albums.associate { it.key to it.itemIds })
                assertEquals(reference.tags, now.tags)
                assertTrue(original.facets.containsKey(100002)); assertFalse(original.facets.containsKey(888888))
                db.write { query(Feed::class, "id == 10000").first().find()!!.apply { tags.add("custom/inherited"); author = "Changed publisher" } }
                index.update(change, feeds(), 97, false)
                val inherited = index.snapshot(feeds(), lists, emptyList())
                assertEquals(libraryCatalogue(change.list, feeds(), lists, 97).facets, inherited.facets)
                assertTrue(inherited.facets.getValue(100001).tags.contains("custom/inherited"))
                Unit
            } finally { job.cancelAndJoin(); events.close() }
        }
    }

    @Test fun aggregateFlowIgnoresProgressButPublishesCompletionAndEmptyTags() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val prefs = MutableStateFlow(97 to emptyList<String>())
            val events = Channel<LibraryCatalogue>(Channel.UNLIMITED)
            val job = launch { incrementalLibraryCatalogue(fixture.database, prefs).collect { events.send(it) } }
            try {
                val initial = withTimeout(20_000) { events.receive() }
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.position = 1000 }
                assertNull(withTimeoutOrNull(750) { events.receive() })
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.position = 1_800_000 }
                val completed = withTimeout(10_000) { events.receive() }
                assertTrue(initial.facets.getValue(100001).unfinished)
                assertFalse(completed.facets.getValue(100001).unfinished)
                prefs.value = 97 to listOf("custom/empty")
                assertTrue(withTimeout(10_000) { events.receive() }.tags.contains("custom/empty"))
            } finally { job.cancelAndJoin(); events.close() }
        }
    }

    @Test fun hundredThousandRowsOnlyRemapOneOnProgress() = runBlocking {
        LargeLibraryFixture(100_000).use { fixture ->
            val events = Channel<io.github.xilinjia.krdb.notifications.ResultsChange<Episode>>(Channel.UNLIMITED)
            val job = launch { fixture.database.query(Episode::class).asFlow().collect { events.send(it) } }
            try {
                val index = LibraryAggregateIndex()
                val feeds = fixture.database.query(Feed::class).find().toList()
                index.update(withTimeout(30_000) { events.receive() }, feeds, 97, true)
                val mapped = index.mappedRows
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.position = 2000 }
                assertFalse(index.update(withTimeout(10_000) { events.receive() }, feeds, 97, true))
                assertEquals(1L, index.mappedRows - mapped)
                migrateListeningLibrary(fixture.database)
                val snapshot = PlaybackSnapshot.fromIds(100_000L until 200_000L)
                assertTrue(installPlaybackSnapshot(fixture.database, snapshot, 100000, "Large snapshot", -1, true))
                assertEquals(100_000L, fixture.database.query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).count().find())
                assertEquals(199999L, fixture.database.query(QueueEntry::class, "queueId == $0 SORT(position DESC)", LISTENING_QUEUE_ID).first().find()!!.episodeId)
            } finally { job.cancelAndJoin(); events.close() }
        }
    }
}
