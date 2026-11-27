package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.PlayQueue
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeLibraryBaselineTest {
    @Test fun measureDatabaseBackedCatalogue() {
        val count = InstrumentationRegistry.getArguments().getString("libraryEpisodes")?.toInt() ?: 1_000
        LargeLibraryFixture(count).use { fixture ->
            val db = fixture.database
            assertEquals(count.toLong(), db.query(Episode::class).count().find())
            assertEquals(fixture.feedCount.toLong(), db.query(Feed::class).count().find())
            assertEquals(fixture.largePodcastSize.toLong(), db.query(Episode::class, "feedId == $0", 10_000L).count().find())
            val start = SystemClock.elapsedRealtimeNanos()
            val catalogue = libraryCatalogue(
                db.query(Episode::class).find().toList(), db.query(Feed::class).find().toList(),
                db.query(PlayQueue::class).find().toList(), 97)
            val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
            assertTrue(catalogue.loaded)
            assertEquals(count, catalogue.facets.size)
            assertEquals(count, catalogue.facets.size)
            Log.i("LargeLibraryBaseline", "episodes=$count catalogueMs=$elapsed")
        }
    }
}
