package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.specs.Rating
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class EpisodeBatchesTest {
    @Test fun batchSideEffectsSeeFrozenRowsAndCancellationStopsBeforeNextBatch() = runBlocking {
        AppConfig.awaitInitialized()
        val ids = List(501) { getEntityId() }
        try {
            realm.write { ids.forEach { value -> copyToRealm(Episode().apply { id = value; title = "Bulk $value"; duration = 100; position = 50 }) } }
            val items = realm.query(Episode::class, "id IN $0 SORT(id ASC)", ids).find()
            val sizes = mutableListOf<Int>()
            updateEpisodeBatches(items, { it.setRating(Rating.GOOD) }) { batch ->
                sizes.add(batch.size)
                withContext(Dispatchers.Default) { assertTrue(batch.all { it.rating == Rating.GOOD.code && it.position == 50 }) }
            }
            assertEquals(listOf(250, 250, 1), sizes)
            var committed = 0
            val job = launch {
                updateEpisodeBatches(items, { it.title = "Changed" }) { batch -> committed += batch.size; cancel() }
            }
            job.join()
            assertEquals(250, committed)
            assertEquals(250L, realm.query(Episode::class, "id IN $0 AND title == 'Changed'", ids).count().find())
        } finally { realm.write { delete(query(Episode::class, "id IN $0", ids).find()) } }
    }
}
