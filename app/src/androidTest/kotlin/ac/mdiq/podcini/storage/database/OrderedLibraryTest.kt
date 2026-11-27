package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.library.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.reorderWith
import ac.mdiq.podcini.ui.compose.EpisodeSelection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test

class OrderedLibraryTest {
    @Test fun scalarIndexesPreserveEverySortAndBoundResolvedEntities() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val source = fixture.database.query(Episode::class, "TRUEPREDICATE SORT(id ASC)").find()
            for (sort in EpisodeSortOrder.entries) {
                val actual = orderedEpisodes(source, sort)
                assertEquals(source.size, actual.size)
                assertEquals(source.size, actual.indices.map(actual::idAt).toSet().size)
                assertEquals(0, actual.retainedEntities)
                if (sort !in setOf(EpisodeSortOrder.RANDOM, EpisodeSortOrder.RANDOM1, EpisodeSortOrder.VIEWS_SPEED_ASC, EpisodeSortOrder.VIEWS_SPEED_DESC)) {
                    val expected = source.toMutableList().apply { reorderWith(sort) }.map { it.id }
                    assertEquals(sort.name, expected, actual.indices.map(actual::idAt))
                }
                for (i in actual.indices) assertEquals(actual.idAt(i), actual[i].id)
                assertTrue(actual.retainedEntities <= 300)
            }
        }
    }
    @Test fun selectionAndPlaybackKeepFrozenIdsAcrossUnloadedPages() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val items = orderedEpisodes(fixture.database.query(Episode::class).find(), EpisodeSortOrder.EPISODE_TITLE_ASC)
            val selected = EpisodeSelection()
            selected.selectRange(items, 500, 1000)
            selected.deselect(items.idAt(700))
            assertEquals(499, selected.size)
            assertFalse(selected.containsId(items.idAt(700)))
            assertTrue(selected.containsId(items.idAt(999)))
            assertEquals(0, items.retainedEntities)
            val snapshot = capturePlaybackSnapshot(items, fixture.database)
            assertEquals(0, items.retainedEntities)
            fixture.database.write { delete(query(Episode::class, "id == $0", items.idAt(500)).find()) }
            assertEquals(items.idAt(500), snapshot.ids[500])
            assertEquals(items.idAt(500), selected.first().id)
            assertEquals(499, selected.ids().count())
        }
    }
    @Test fun contentChangesReuseOrderAndRelevantSortChangesRebuildIt() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val channel = Channel<List<Episode>>(Channel.UNLIMITED)
            val job = launch { fixture.database.query(Episode::class).orderedFlow(EpisodeSortOrder.EPISODE_TITLE_ASC, database = fixture.database).collect { channel.send(it) } }
            try {
                val first = withTimeout(10000) { channel.receive() } as OrderedEpisodes
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.setRating(ac.mdiq.podcini.storage.specs.Rating.GOOD, 1700000000000L) }
                val row = withTimeout(10000) { channel.receive() } as OrderedEpisodes
                assertSame(first.orderingIdentity, row.orderingIdentity)
                assertNotEquals(first, row)
                assertEquals(0, first.retainedEntities)
                assertEquals(0, row.retainedEntities)
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.position = 10 }
                assertNull(withTimeoutOrNull(500) { channel.receive() })
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.title = "AAA" }
                val sorted = withTimeout(10000) { channel.receive() } as OrderedEpisodes
                assertEquals(100001L, sorted.idAt(0))
                assertNotSame(first.orderingIdentity, sorted.orderingIdentity)
            } finally { job.cancelAndJoin(); channel.close() }
        }
    }

    @Test fun aggregateCheckpointsResumeOnlyTheSameSnapshot() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val root = java.nio.file.Files.createTempDirectory("aggregate-checkpoint").toFile()
            try {
                val change = fixture.database.query(Episode::class).asFlow().first()
                val feeds = fixture.database.query(Feed::class).find().toList()
                val first = LibraryAggregateIndex(root, "fixture")
                first.update(change, feeds, 97, true)
                assertEquals(1000L, first.mappedRows)
                // Simulate interruption before the final batch was committed.
                root.walkTopDown().first { it.name == "750.json" }.delete()
                val resumed = LibraryAggregateIndex(root, "fixture")
                resumed.update(change, feeds, 97, true)
                assertEquals(250L, resumed.mappedRows)
                assertEquals(first.snapshot(feeds, emptyList(), emptyList()).facets, resumed.snapshot(feeds, emptyList(), emptyList()).facets)
                val changedPolicy = LibraryAggregateIndex(root, "fixture")
                changedPolicy.update(change, feeds, 90, true)
                assertEquals(1000L, changedPolicy.mappedRows)
            } finally { root.deleteRecursively() }
        }
    }
    @Test fun unchangedFeedMetadataDoesNotRequestWritesOrOverwritePlayback() {
        val current = Episode().apply { id = 1; identifier = "same"; title = "Title"; duration = 100; position = 50 }
        val incoming = Episode().apply { id = 1; identifier = "same"; title = "Title"; duration = 100 }
        assertFalse(current.hasFeedMetadataChanges(incoming, false, true))
        assertTrue(current.hasFeedMetadataChanges(incoming, true, true))
        incoming.title = "Updated"
        assertTrue(current.hasFeedMetadataChanges(incoming, false, true))
    }
}
