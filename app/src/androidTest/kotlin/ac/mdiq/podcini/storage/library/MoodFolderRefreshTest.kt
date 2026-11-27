package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.tags.*
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MoodFolderRefreshTest {
    @Test fun folderRefreshIndexesExternalMoodAlongsidePendingPlaylistTag() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
        val file = File.createTempFile("folder-mood-", ".flac", context.cacheDir)
        var folderId: String? = null
        try {
            AppConfig.awaitInitialized()
            val provider = Uri.parse("content://studio.camille.podcini.foldertest")
            val tree = Uri.parse(resolver.call(provider, "seed", context.packageName, null)!!.getString("uri"))
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, "root/Music")
            val document = DocumentsContract.createDocument(resolver, parent, "audio/flac", "Mood.flac")!!
            instrumentation.context.assets.open("media-tags/fixture.flac").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            fun writeTags(vararg tags: String) {
                NativeTagCodec.write(file, FileTagValues.fromPaths(tags.toList()))
                resolver.openOutputStream(document, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            }
            writeTags("Genre/Pop")
            folderId = LibraryFolders.connect(tree)
            WorkManager.getInstance(context).cancelUniqueWork("library-folders").result.get()
            LibraryFolders.scanAll()
            val item = realm.query(Episode::class).find().single { it.fileUrl?.contains("Mood.flac") == true }
            assertTrue(item.tags.contains("Genre/Pop"))
            realm.write { MediaTagRepository.queue(this, query(Episode::class, "id == $0", item.id).first().find()!!,
                listOf("Genre/Pop", "Tags/Favourite Tracks")) }
            writeTags("Genre/Pop", "Mood/Chill")
            LibraryFolders.scanAll()
            val refreshed = realm.query(Episode::class, "id == $0", item.id).first().find()!!
            assertEquals(setOf("Genre/Pop", "Tags/Favourite Tracks", "Mood/Chill"), refreshed.tags.toSet())
            assertTrue(realm.query(AppAttribs::class).first().find()!!.episodeTagSet.contains("Mood/Chill"))
        } finally {
            folderId?.let { LibraryFolders.disconnect(it) }
            file.delete()
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
}
