package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.model.QueueEntry
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.Realm
import java.io.Closeable
import java.nio.file.Files

/** A private database: never opens or replaces the application's installed library. */
internal class LargeLibraryFixture(val episodeCount: Int) : Closeable {
    private val root = Files.createTempDirectory(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "large-library-").toFile()
    val database = Realm.open(createRealmConfiguration(root.absolutePath))
    val feedCount = minOf(1_000, episodeCount / 2)
    val largePodcastSize = minOf(20_000, episodeCount / 2)

    init {
        require(episodeCount in setOf(1_000, 10_000, 100_000, 300_000))
        try {
            database.writeBlocking {
                repeat(feedCount) { index ->
                    copyToRealm(Feed().apply {
                        id = 10_000L + index
                        title = "Podcast $index"
                        author = "Creator ${index % 100}"
                        tags.add("custom/fixture")
                    })
                }
                copyToRealm(PlayQueue().apply { id = 10; name = "Fixture manual" })
                copyToRealm(PlayQueue().apply { id = 11; name = "Fixture favourites"; smart = true; ruleFavourite = true })
            }
            val descriptionText = "A deterministic description with searchable English and French words. Épisode musique histoire. ".repeat(24)
            for (start in 0 until episodeCount step 250) database.writeBlocking {
                for (index in start until minOf(start + 250, episodeCount)) {
                    copyToRealm(Episode().apply {
                        id = 100_000L + index
                        feedId = if (index < largePodcastSize) 10_000L else 10_001L + (index - largePodcastSize) % (feedCount - 1)
                        title = "Episode ${index / 2}"
                        contentKind = "podcast"
                        description = descriptionText
                        pubDate = 1_700_000_000_000L + (index / 4) * 60_000L
                        duration = 1_800_000
                        position = if (index % 3 == 0) 300_000 else 0
                        playedPosition = position
                        lastPlayedTime = if (position > 0) pubDate + 1_000 else 0
                        if (index % 5 == 0) setRating(ac.mdiq.podcini.storage.specs.Rating.GOOD, 1_700_000_000_000L)
                        downloadUrl = "https://example.invalid/fixture/$index.mp3"
                        if (index % 7 == 0) tags.add("custom/fixture/topic")
                        if (index % 10 == 0) { contentKind = "music"; artist = "Artist ${index % 20}"; album = "Album ${index % 50}" }
                    })
                    if (index < 100) copyToRealm(QueueEntry().apply {
                        id = 1_000_000L + index; queueId = 10; episodeId = 100_000L + index; position = index * 10_000L
                    })
                }
            }
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    override fun close() {
        try { database.close() } finally { root.deleteRecursively() }
    }
}
