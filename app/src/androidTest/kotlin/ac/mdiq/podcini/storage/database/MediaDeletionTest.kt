package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.Episode
import android.content.ContentValues
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class MediaDeletionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before fun initialize() = runBlocking { kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() } }

    private suspend fun withEpisode(url: String, test: suspend (Episode) -> Unit) {
        val episode = upsert(Episode().apply { id = getEntityId(); title = "Deletion regression"; fileUrl = url }) {}
        try { test(episode) } finally {
            realm.write { query(Episode::class, "id == $0", episode.id).first().find()?.let { delete(it) } }
        }
    }

    @Test fun deletesPathsAndFileUrisIncludingDetachedEpisodes() = runBlocking {
        for (asUri in listOf(false, true)) {
            val file = File(context.cacheDir, "delete # café $asUri.mp3").apply { writeText("audio") }
            try {
                withEpisode(if (asUri) Uri.fromFile(file).toString() else file.absolutePath) { episode ->
                    // The action's snapshot may predate the completed download.
                    val stale = realm.copyFromRealm(episode).apply { fileUrl = null }
                    val result = deleteMedia(stale)
                    assertFalse(file.exists())
                    assertNull(result.fileUrl)
                    assertNull(episodeById(episode.id)!!.fileUrl)
                }
            } finally { file.delete() }
        }
    }

    @Test fun deleteActionHandlesEpisodesWithoutAFeed() = runBlocking {
        val file = File(context.cacheDir, "delete-feedless.mp3").apply { writeText("audio") }
        try {
            withEpisode(file.absolutePath) { episode ->
                deleteEpisodesWarnLocalRepeat(listOf(episode))
                assertFalse(file.exists())
                assertNull(episodeById(episode.id)!!.fileUrl)
            }
        } finally { file.delete() }
    }

    @Test fun documentFailurePreservesFileAndRecordForRetry() = runBlocking {
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
        val provider = Uri.parse("content://studio.camille.podcini.foldertest")
        val resolver = context.contentResolver
        try {
            val tree = Uri.parse(resolver.call(provider, "seed", context.packageName, null)!!.getString("uri"))
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, "root/Music/Night/Track.wav")
            withEpisode(uri.toString()) { episode ->
                resolver.call(provider, "readonly", "true", null)
                val result = deleteMedia(episode)
                assertEquals(uri.toString(), result.fileUrl)
                assertEquals(uri.toString(), episodeById(episode.id)!!.fileUrl)
                resolver.openInputStream(uri)!!.use { assertTrue(it.read() >= 0) }
                eraseEpisodes(listOf(episode))
                assertNotNull(episodeById(episode.id))
                resolver.call(provider, "readonly", "false", null)
                assertNull(deleteMedia(episode).fileUrl)
                resolver.query(uri, null, null, null, null)?.use { assertEquals(0, it.count) }
            }
        } finally {
            resolver.call(provider, "readonly", "false", null)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    @Test fun deletesMediaStoreContentUri() = runBlocking {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "podcini-deletion-test.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/PodciniTest")
        })!!
        try {
            resolver.openOutputStream(uri)!!.use { it.write("audio".toByteArray()) }
            withEpisode(uri.toString()) { episode ->
                assertNull(deleteMedia(episode).fileUrl)
                resolver.query(uri, null, null, null, null)!!.use { assertEquals(0, it.count) }
            }
        } finally {
            // Android may revoke access to an item as soon as it is deleted.
            runCatching { resolver.delete(uri, null, null) }
        }
    }
}
