package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.library.EpisodeSnapshotPagingSource
import ac.mdiq.podcini.storage.library.EpisodeRow
import ac.mdiq.podcini.storage.model.Episode
import androidx.paging.PagingSource
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test
import ac.mdiq.podcini.storage.library.RealmLibraryRepository
import ac.mdiq.podcini.storage.model.LibraryDestination
import kotlinx.coroutines.flow.first

class LibraryPagingTest {
    @Test fun playlistRowsIgnoreEpisodeWritesAndExcludeTheListeningSession() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val events = Channel<List<ac.mdiq.podcini.storage.library.PlaylistRow>>(Channel.UNLIMITED)
            val job = launch { RealmLibraryRepository(fixture.database).playlists().collect { events.send(it) } }
            try {
                val initial = withTimeout(10_000) { events.receive() }
                assertEquals(2, initial.size)
                fixture.database.write { query(Episode::class).find().forEach { it.position = 1234 } }
                assertNull(withTimeoutOrNull(750) { events.receive() })
                fixture.database.write {
                    copyToRealm(ac.mdiq.podcini.storage.model.PlayQueue().apply { id = LISTENING_QUEUE_ID; name = "Session" })
                    query(ac.mdiq.podcini.storage.model.PlayQueue::class, "id == 10").first().find()!!.name = "Renamed playlist"
                }
                val renamed = withTimeout(10_000) { events.receive() }
                assertEquals(2, renamed.size)
                assertEquals("Renamed playlist", renamed.first { it.id == 10L }.displayName)
                assertEquals("Fixture manual", initial.first { it.id == 10L }.displayName)
            } finally { job.cancelAndJoin(); events.close() }
        }
    }

    @Test fun podcastRowsAreIndependentOfEpisodesAndObserveSubscriptionEdits() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val events = Channel<List<ac.mdiq.podcini.storage.library.PodcastRow>>(Channel.UNLIMITED)
            val job = launch { RealmLibraryRepository(fixture.database).podcasts().collect { events.send(it) } }
            try {
                val initial = withTimeout(10_000) { events.receive() }
                assertTrue(initial.isNotEmpty())
                fixture.database.write { query(Episode::class).find().forEach { it.position = 1234 } }
                assertNull(withTimeoutOrNull(750) { events.receive() })
                val id = initial.first().id
                fixture.database.write { query(ac.mdiq.podcini.storage.model.Feed::class, "id == $0", id).first().find()!!.customTitle = "A renamed subscription" }
                val renamed = withTimeout(10_000) { events.receive() }
                assertEquals("A renamed subscription", renamed.first { it.id == id }.title)
                assertNotEquals("A renamed subscription", initial.first { it.id == id }.title)
                fixture.database.write { query(ac.mdiq.podcini.storage.model.Feed::class, "id == $0", id).first().find()!!.isLocal = true }
                assertFalse(withTimeout(10_000) { events.receive() }.any { it.id == id })
            } finally { job.cancelAndJoin(); events.close() }
        }
    }

    @Test fun scopedRowsObserveSortingWithoutDependingOnAggregateEmissions() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val events = Channel<List<Episode>>(Channel.UNLIMITED)
            val facets = (100_000L..100_004L).associateWith { ac.mdiq.podcini.storage.model.LibraryMedia(it) }
            val job = launch { RealmLibraryRepository(fixture.database).catalogueEpisodes(LibraryDestination(sort = 2), facets).collect { events.send(it) } }
            try {
                assertEquals(5, withTimeout(10_000) { events.receive() }.size)
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.pubDate = Long.MAX_VALUE }
                assertEquals(100001L, withTimeout(10_000) { events.receive() }.first().id)
                fixture.database.write { query(Episode::class, "id == 100001").first().find()!!.position = 1000 }
                assertNull(withTimeoutOrNull(750) { events.receive() })
            } finally { job.cancelAndJoin(); events.close() }
        }
    }

    @Test fun largePodcastFirstPageDoesNotBuildTheGlobalCatalogue() = runBlocking {
        LargeLibraryFixture(100_000).use { fixture ->
            assertEquals(1_000, RealmLibraryRepository(fixture.database).podcasts().first().size)
            val started = android.os.SystemClock.elapsedRealtimeNanos()
            val episodes = RealmLibraryRepository(fixture.database)
                .podcastEpisodes(LibraryDestination("podcast", feedId = 10_000L), 97).first()
            assertEquals(20_000, episodes.size)
            val page = EpisodeSnapshotPagingSource(fixture.database, episodes)
                .load(PagingSource.LoadParams.Refresh(null, 100, true)) as PagingSource.LoadResult.Page<ac.mdiq.podcini.storage.library.EpisodeCursor, EpisodeRow>
            assertEquals(100, page.data.size)
            assertTrue(page.data.all { it.feedId == 10_000L })
            android.util.Log.i("LibraryPagingPerf", "library=100000 podcast=20000 firstPageMs=" +
                (android.os.SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0)
            Unit
        }
    }

    @Test fun pagesStayBoundedAndSnapshotOrderSurvivesDeletion() = runBlocking {
        LargeLibraryFixture(1_000).use { fixture ->
            val database = fixture.database
            val snapshot = database.query(Episode::class, "TRUEPREDICATE SORT(id ASC)").find()
            val source = EpisodeSnapshotPagingSource(database, snapshot)
            val first = source.load(PagingSource.LoadParams.Refresh(null, 100, true)) as PagingSource.LoadResult.Page<ac.mdiq.podcini.storage.library.EpisodeCursor, EpisodeRow>
            assertEquals(100, first.data.size)
            assertNull(first.prevKey)
            assertEquals(100, first.nextKey!!.offset)
            database.write { delete(query(Episode::class, "id == $0", 100_000L).find()) }
            val second = source.load(PagingSource.LoadParams.Append(first.nextKey!!, 50, true)) as PagingSource.LoadResult.Page<ac.mdiq.podcini.storage.library.EpisodeCursor, EpisodeRow>
            assertEquals(50, second.data.size)
            assertEquals(100_100L, second.data.first().id)
            assertEquals(100, second.itemsBefore)
            val previous = source.load(PagingSource.LoadParams.Prepend(second.prevKey!!, 50, true)) as PagingSource.LoadResult.Page<ac.mdiq.podcini.storage.library.EpisodeCursor, EpisodeRow>
            assertEquals(100_050L, previous.data.first().id)
            assertEquals(100_099L, previous.data.last().id)
        }
    }
}
