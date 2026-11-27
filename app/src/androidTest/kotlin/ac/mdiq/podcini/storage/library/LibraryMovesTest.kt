package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class LibraryMovesTest {
    @Test fun verifiedMovePreservesIdentityAndCollision() = runBlocking {
        kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
        val base = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "move-test-${UUID.randomUUID()}").apply { mkdirs() }
        val source = File(base, "source.wav").apply { writeBytes(ByteArray(9000) { (it % 123).toByte() }) }
        val target = File(base, "target/Podcast").apply { mkdirs() }
        val collision = File(target, "episode.wav").apply { writeText("keep existing collection") }
        val id = getEntityId(); val jobId = UUID.randomUUID().toString()
        try {
            upsert(Episode().apply { this.id = id; title = "Move test"; fileUrl = source.path; mimeType = "audio/wav"; position = 567; tags.add("Tags/Retain"); addComment("Note", addition = false) }) {}
            upsert(LibraryFileMove().apply { this.id = jobId; episodeId = id; this.source = source.path; targetRoot = target.parent!!; relativeDirectory = "Podcast"; name = "episode.wav" }) {}
            assertTrue(LibraryMoves.run())
            val result = realm.query(Episode::class, "id == $0", id).first().find()!!
            assertEquals(567, result.position); assertEquals("Note", result.comment); assertTrue(result.tags.contains("Tags/Retain"))
            assertFalse(source.exists()); assertEquals("keep existing collection", collision.readText())
            assertArrayEquals(ByteArray(9000) { (it % 123).toByte() }, File(result.fileUrl!!).readBytes())
            assertEquals("done", realm.query(LibraryFileMove::class, "id == $0", jobId).first().find()!!.state)
            assertTrue(LibraryMoves.run())
        } finally {
            realm.write {
                query(LibraryFileMove::class, "id == $0", jobId).first().find()?.let { delete(it) }
                query(Episode::class, "id == $0", id).first().find()?.let { delete(it) }
            }
            base.deleteRecursively()
        }
    }
    @Test fun pausedJournalAndFailedCopyKeepOriginal() = runBlocking {
        kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
        val base = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "move-failure-${UUID.randomUUID()}").apply { mkdirs() }
        val source = File(base, "source.wav").apply { writeText("original media") }
        val blocked = File(base, "not-a-directory").apply { writeText("existing file") }
        val id = getEntityId(); val jobId = UUID.randomUUID().toString()
        try {
            upsert(Episode().apply { this.id = id; fileUrl = source.path; mimeType = "audio/wav" }) {}
            upsert(LibraryFileMove().apply {
                this.id = jobId; episodeId = id; this.source = source.path; targetRoot = blocked.path
                relativeDirectory = "Media"; name = "episode.wav"; paused = true
            }) {}
            assertTrue(LibraryMoves.run())
            assertEquals("pending", realm.query(LibraryFileMove::class, "id == $0", jobId).first().find()!!.state)
            realm.write { query(LibraryFileMove::class, "id == $0", jobId).first().find()!!.paused = false }
            assertFalse(LibraryMoves.run())
            assertEquals("original media", source.readText())
            assertEquals(source.path, realm.query(Episode::class, "id == $0", id).first().find()!!.fileUrl)
            assertTrue(realm.query(LibraryFileMove::class, "id == $0", jobId).first().find()!!.error.isNotBlank())
            realm.write { query(LibraryFileMove::class, "id == $0", jobId).first().find()!!.targetRoot = File(base, "recovered").apply { mkdirs() }.path }
            assertTrue(LibraryMoves.run())
            assertFalse(source.exists())
        } finally {
            realm.write {
                query(LibraryFileMove::class, "id == $0", jobId).first().find()?.let { delete(it) }
                query(Episode::class, "id == $0", id).first().find()?.let { delete(it) }
            }
            base.deleteRecursively()
        }
    }
    @Test fun changedSourceAfterCommitIsKeptForRecovery() = runBlocking {
        kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
        val base = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "move-recovery-${UUID.randomUUID()}").apply { mkdirs() }
        val source = File(base, "source").apply { writeText("changed after commit") }
        val destination = File(base, "destination").apply { writeText("verified earlier copy") }
        val id = UUID.randomUUID().toString()
        try {
            upsert(LibraryFileMove().apply { this.id = id; this.source = source.path; this.destination = destination.path; state = "committed" }) {}
            assertFalse(LibraryMoves.run())
            assertTrue(source.exists()); assertEquals("verified earlier copy", destination.readText())
            assertEquals("committed", realm.query(LibraryFileMove::class, "id == $0", id).first().find()!!.state)
        } finally {
            realm.write { query(LibraryFileMove::class, "id == $0", id).first().find()?.let { delete(it) } }
            base.deleteRecursively()
        }
    }
}
