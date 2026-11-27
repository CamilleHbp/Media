package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.Realm
import io.github.xilinjia.krdb.RealmConfiguration
import io.github.xilinjia.krdb.types.TypedRealmObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import kotlin.reflect.KClass

class UpstreamFeedMigrationTest {
    @Test fun legacyYoutubeTypesAreRepairedInExistingForkDatabases() {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "upstream-migration-").toFile()
        val current = createRealmConfiguration(root.absolutePath)
        @Suppress("UNCHECKED_CAST")
        val schema = current.schema as Set<KClass<out TypedRealmObject>>
        val old = RealmConfiguration.Builder(schema).directory(root.absolutePath).name("Podcini.realm").schemaVersion(172).build()
        try {
            var db = Realm.open(old)
            try {
                db.writeBlocking {
                    copyToRealm(Feed().apply { id = 1; type = "YOUTUBE"; introSkip = 20 })
                    copyToRealm(Feed().apply { id = 2; type = "RSS" })
                    copyToRealm(Episode().apply { id = 3; feedId = 1; position = 12345; playedPosition = 20000; addComment("Keep this note", addition = false) })
                }
            } finally { db.close() }
            db = Realm.open(current)
            try {
                assertEquals("YouTube", db.query(Feed::class, "id == 1").first().find()!!.type)
                assertEquals(20, db.query(Feed::class, "id == 1").first().find()!!.introSkip)
                assertEquals("RSS", db.query(Feed::class, "id == 2").first().find()!!.type)
                val episode = db.query(Episode::class, "id == 3").first().find()!!
                assertEquals(12345, episode.position)
                assertEquals(20000, episode.playedPosition)
                assertEquals("Keep this note", episode.comment)
            } finally { db.close() }
        } finally { root.deleteRecursively() }
    }
}
