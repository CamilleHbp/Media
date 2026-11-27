package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.sourcing.feed.FeedUpdater
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.specs.EpisodeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class FeedBatchWriteTest {
    @Test fun refreshAcrossBatchBoundariesPreservesPlaybackAndIdentity() = runBlocking {
        kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
        val sourceId = getEntityId()
        val originalId = getEntityId()
        val source = Feed().apply {
            id = sourceId; title = "Batch regression"; downloadUrl = "https://example.invalid/$sourceId/feed"
            limitEpisodesCount = 0; prefStreamOverDownload = true
        }
        try {
            upsert(source) {}
            upsert(Episode().apply {
                id = originalId; feedId = sourceId; identifier = "batch-0"; title = "Episode 0"
                setPlayState(EpisodeState.PROGRESS); position = 120_000; duration = 600_000
                addComment("Retain this note", addition = false)
            }) {}
            withTimeout(10_000) { while (getFeed(sourceId) == null) delay(25) }
            source.episodes = (0..500).map { index -> Episode().apply {
                identifier = "batch-$index"; title = "Episode $index"; pubDate = 1_700_000_000_000L + index
                description = "Updated metadata"; duration = 900_000
            } }.toMutableList()
            FeedUpdater.updateFeedFull(source)
            assertEquals(501L, realm.query(Episode::class, "feedId == $0", sourceId).count().find())
            val original = episodeById(originalId)!!
            assertEquals(120_000, original.position)
            assertEquals(600_000, original.duration)
            assertEquals("Retain this note", original.comment)
            assertEquals("Updated metadata", original.description)
            FeedUpdater.updateFeedFull(source)
            assertEquals(501L, realm.query(Episode::class, "feedId == $0", sourceId).count().find())
            assertEquals(originalId, realm.query(Episode::class, "feedId == $0 AND identifier == $1", sourceId, "batch-0").first().find()!!.id)
        } finally {
            realm.write {
                delete(query(Episode::class, "feedId == $0", sourceId).find())
                delete(query(Feed::class, "id == $0", sourceId).find())
            }
        }
    }
}
