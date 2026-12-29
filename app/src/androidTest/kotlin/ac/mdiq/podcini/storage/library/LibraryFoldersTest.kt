package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryFoldersTest {
    @Test fun nestedRootsRescansFailuresAndRemovalPreserveIdentity() = runBlocking {
        InstrumentationRegistry.getInstrumentation().uiAutomation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
        WorkManager.getInstance(context).cancelUniqueWork("library-folders").result.get()
        WorkManager.getInstance(context).cancelUniqueWork("library-folders-periodic").result.get()
        val provider = Uri.parse("content://studio.camille.podcini.foldertest")
        android.util.Log.i("FolderTest", "Seeding provider")
        val uri = Uri.parse(context.contentResolver.call(provider, "seed", context.packageName, null)!!.getString("uri"))
        android.util.Log.i("FolderTest", "Provider seeded")
        val before = realm.query(Episode::class).find().map { it.id }.toSet()
        val previousPrefs = realm.copyFromRealm(appPrefsFlow!!.value)
        try {
            android.util.Log.i("FolderTest", "Connecting")
            // Adopt a pre-feature local feed and its established episode ID in place.
            val legacyId = ac.mdiq.podcini.shared.getEntityId()
            val mediaId = ac.mdiq.podcini.shared.getEntityId()
            upsert(Feed().apply { this.id = legacyId; isLocal = true; downloadUrl = uri.toString(); title = "Legacy folder" }) {}
            upsert(Episode().apply {
                this.id = mediaId; feedId = legacyId; title = "Track.wav"
                fileUrl = DocumentsContract.buildDocumentUriUsingTree(uri, "root/Music/Night/Track.wav").toString()
                position = 1234; addComment("Preserve legacy", addition = false)
            }) {}
            upsert(appPrefsFlow!!.value) { it.libraryFoldersMigrated = false }
            LibraryFolders.migrate()
            val id = LibraryFolders.connect(uri, music = true)
            val rootPlaylist = folderPlaylist(id)
            assertEquals(rootPlaylist.id, folderPlaylist(id).id)
            android.util.Log.i("FolderTest", "Connected")
            WorkManager.getInstance(context).cancelUniqueWork("library-folders").result.get()
            android.util.Log.i("FolderTest", "Scanning")
            LibraryFolders.scanAll()
            android.util.Log.i("FolderTest", "Scanned")
            val root = realm.query(LibraryFolder::class, "id == $0", id).first().find()!!
            assertEquals("ready", root.status)
            assertEquals(1, root.mediaCount)
            assertEquals("complete", LibraryFolders.progress.value.phase)
            assertEquals(4, LibraryFolders.progress.value.foldersTotal)
            assertEquals(4, LibraryFolders.progress.value.foldersDone)
            assertEquals(1, LibraryFolders.progress.value.mediaTotal)
            assertEquals(1, LibraryFolders.progress.value.mediaDone)
            val media = realm.query(Episode::class).find().single { it.id !in before }
            assertTrue(media.tags.none { it.contains("Music") || it.contains("Night") })
            assertEquals("music", media.contentKind)
            assertEquals(mediaId, media.id)
            assertEquals(1234, media.position)
            assertEquals("Preserve legacy", media.comment)
            fun readCount() = context.contentResolver.call(provider, "readCount", null, null)!!.getInt("count")
            readCount()
            LibraryFolders.scanAll()
            assertEquals(0, readCount())
            context.contentResolver.call(provider, "touchTrack", null, null)
            LibraryFolders.scanAll()
            assertTrue(readCount() > 1)
            val episodeId = media.id
            assertEquals(listOf(episodeId), playlistItems(rootPlaylist).map { it.id })
            val musicDirectory = LibraryFolders.identity(DocumentsContract.buildDocumentUriUsingTree(uri, "root/Music"))
            val emptyDirectory = LibraryFolders.identity(DocumentsContract.buildDocumentUriUsingTree(uri, "root/Empty"))
            val musicPlaylist = folderPlaylist(id, musicDirectory)
            assertEquals("Music", musicPlaylist.name)
            assertEquals(listOf(episodeId), playlistItemsFlow(musicPlaylist.id).first().map { it.id })
            assertTrue(playlistItems(folderPlaylist(id, emptyDirectory)).isEmpty())
            upsert(media) { it.position = 1234; it.playedPosition = 2345; it.addComment("Preserve me", addition = false); it.tags.add("Tags/Keep") }
            val nested = DocumentsContract.buildTreeDocumentUri(uri.authority, "root/Music")
            LibraryFolders.connect(nested)
            WorkManager.getInstance(context).cancelUniqueWork("library-folders").result.get()
            android.util.Log.i("FolderTest", "Scanning")
            LibraryFolders.scanAll()
            android.util.Log.i("FolderTest", "Scanned")
            assertEquals(1, realm.query(Episode::class).find().count { it.id !in before })
            assertEquals(2, LibraryFolders.progress.value.rootsDone)
            assertEquals(4, LibraryFolders.progress.value.foldersTotal)
            assertEquals(1, LibraryFolders.progress.value.mediaTotal)
            assertEquals(1, LibraryFolders.progress.value.mediaDone)
            assertEquals(2, realm.query(LibraryLocation::class, "episodeId == $0", episodeId).count().find().toInt())
            val retained = realm.query(Episode::class, "id == $0", episodeId).first().find()!!
            assertEquals("music", retained.contentKind)
            assertEquals(1234, retained.position); assertEquals(2345, retained.playedPosition); assertEquals("Preserve me", retained.comment)
            context.contentResolver.call(provider, "fail", "true", null)
            android.util.Log.i("FolderTest", "Scanning")
            LibraryFolders.scanAll()
            android.util.Log.i("FolderTest", "Scanned")
            assertEquals("unavailable", realm.query(LibraryFolder::class, "id == $0", id).first().find()!!.status)
            assertTrue(realm.query(LibraryLocation::class, "episodeId == $0", episodeId).find().all { it.available })
            assertEquals(0, LibraryFolders.progress.value.mediaTotal)
            assertTrue(LibraryFolders.progress.value.issues > 0)
            context.contentResolver.call(provider, "fail", "false", null)
            val resolver = context.contentResolver
            val night = DocumentsContract.buildDocumentUriUsingTree(uri, "root/Music/Night")
            val opus = DocumentsContract.createDocument(resolver, night, "audio/opus", "Track.opus")!!
            InstrumentationRegistry.getInstrumentation().context.assets.open("media-tags/fixture.opus").use { input ->
                resolver.openOutputStream(opus, "wt")!!.use { output -> input.copyTo(output) }
            }
            resolver.call(provider, "removeMedia", null, null)
            LibraryFolders.scanAll()
            LibraryFolders.scanAll()
            val converted = realm.query(Episode::class).find().single { it.id !in before }
            assertEquals(episodeId, converted.id)
            assertEquals(LibraryFolders.identity(opus), LibraryFolders.identity(Uri.parse(converted.fileUrl)))
            assertEquals("Preserve me", converted.comment)
            assertEquals(1234, converted.position)
            assertTrue(converted.tags.contains("Tags/Keep"))
            resolver.call(provider, "failOpen", "true", null)
            val play = ActionButton(converted, typeInit = ButtonTypes.PLAY_ONE)
            play.onClick()
            assertEquals(ButtonTypes.PLAY_ONE, play.type)
            LibraryFolders.scanAll()
            assertEquals(converted.fileUrl, realm.query(Episode::class, "id == $0", episodeId).first().find()!!.fileUrl)
            assertTrue(realm.query(LibraryLocation::class, "episodeId == $0 AND available == true", episodeId).count().find() > 0)
            resolver.call(provider, "failOpen", "false", null)
            // Repair an identity cleared by an older playback lookup.
            upsert(converted) { it.fileUrl = null }
            LibraryFolders.scanAll()
            assertEquals(episodeId, realm.query(Episode::class).find().single { it.id !in before }.id)
            assertNotNull(realm.query(Episode::class, "id == $0", episodeId).first().find()!!.fileUrl)
            resolver.call(provider, "loading", "true", null)
            LibraryFolders.scanAll()
            assertEquals("partial", realm.query(LibraryFolder::class, "id == $0", id).first().find()!!.status)
            val available = realm.query(LibraryLocation::class, "episodeId == $0 AND available == true", episodeId)
            assertEquals(2L, available.count().find())
            resolver.call(provider, "loading", "false", null)
            val updatedPlaylist = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(30_000) { playlistItemsFlow(musicPlaylist.id).first { it.size == 2 } }
            }
            val flac = DocumentsContract.createDocument(resolver, night, "audio/flac", "Track.flac")!!
            InstrumentationRegistry.getInstrumentation().context.assets.open("media-tags/fixture.flac").use { input ->
                resolver.openOutputStream(flac, "wt")!!.use { output -> input.copyTo(output) }
            }
            LibraryFolders.scanAll()
            assertEquals("Two existing formats are distinct files", 2, realm.query(Episode::class).find().count { it.id !in before })
            assertEquals(2, updatedPlaylist.await().size)
            assertEquals(2, playlistItems(rootPlaylist).size)
            DocumentsContract.deleteDocument(resolver, flac)
            DocumentsContract.deleteDocument(resolver, opus)
            android.util.Log.i("FolderTest", "Scanning")
            LibraryFolders.scanAll()
            android.util.Log.i("FolderTest", "Scanned")
            assertTrue(realm.query(LibraryLocation::class, "episodeId == $0", episodeId).find().none { it.available })
            assertNotNull(realm.query(Episode::class, "id == $0", episodeId).first().find())
            assertTrue(playlistItemsFlow(rootPlaylist.id).first().isEmpty())
            suspend fun visible() = episodeId in incrementalLibraryCatalogue(realm, flowOf(97 to emptyList<String>())).first().facets
            assertFalse("Removed files must leave Music and smart playlists", visible())
            realm.write {
                query(LibraryLocation::class, "episodeId == $0 AND name == $1", episodeId, "Track.opus").first().find()!!.available = true
            }
            assertTrue("One available location restores a track with overlapping roots", visible())
            context.contentResolver.call(provider, "readonly", "true", null)
            android.util.Log.i("FolderTest", "Scanning")
            LibraryFolders.scanAll()
            android.util.Log.i("FolderTest", "Scanned")
            assertFalse(realm.query(LibraryFolder::class, "id == $0", id).first().find()!!.writable)
            assertTrue(runCatching { LibraryFolders.setDefault(id) }.isFailure)
            context.contentResolver.call(provider, "readonly", "false", null)
            LibraryFolders.setDefault(id)
            assertTrue(appPrefsFlow!!.value.useCustomMediaFolder || realm.query(AppPrefs::class).first().find()!!.useCustomMediaFolder)
            assertTrue(runCatching { LibraryFolders.disconnect(id) }.isFailure)
            LibraryFolders.setDefault(null)
            LibraryFolders.disconnect(id)
            assertNotNull(realm.query(Episode::class, "id == $0", episodeId).first().find())
        } finally {
            WorkManager.getInstance(context).cancelUniqueWork("library-folders").result.get()
            upsert(previousPrefs) {}
            realm.write {
                query(PlayQueue::class).find().filter { it.folderRootId.contains("foldertest") }.forEach { delete(it) }
                query(LibraryLocation::class).find().filter { it.folderId.contains("foldertest") }.forEach { delete(it) }
                query(MediaTagState::class).find().filter { it.uri.contains("foldertest") }.forEach { delete(it) }
                query(LibraryFolder::class).find().filter { it.id.contains("foldertest") }.forEach { delete(it) }
                query(Episode::class).find().filter { it.id !in before }.forEach { delete(it) }
                query(Feed::class).find().filter { it.downloadUrl?.contains("foldertest") == true }.forEach { delete(it) }
            }
        }
    }
}
