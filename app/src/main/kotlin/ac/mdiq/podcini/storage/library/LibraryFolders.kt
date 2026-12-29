package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.sourcing.feed.DocFile
import ac.mdiq.podcini.sourcing.feed.readLocalMedia
import ac.mdiq.podcini.sourcing.feed.scanSignature
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import ac.mdiq.podcini.storage.tags.tagFileIdentity
import ac.mdiq.podcini.storage.utils.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

object LibraryFolders {
    private val scanState = MutableStateFlow(LibraryScanProgress())
    val progress = scanState.asStateFlow()
    private class Inventory : java.io.Closeable {
        var failures = 0
        private val root = java.nio.file.Files.createTempDirectory(getAppContext().cacheDir.toPath(), "folder-inventory-").toFile()
        private fun file(id: String) = java.io.File(root, java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) })
        fun record(id: String, block: (java.io.DataOutputStream) -> Unit) {
            val target = file(id); val pending = java.io.File(target.path + ".tmp")
            java.io.DataOutputStream(pending.outputStream().buffered()).use(block)
            check(pending.renameTo(target)) { "Cannot commit folder inventory" }
        }
        fun children(id: String): Sequence<DocFile> = sequence {
            val target = file(id)
            if (!target.exists()) throw IOException("Folder listing unavailable")
            var offset = 0L
            while (true) {
                val batch = java.io.RandomAccessFile(target, "r").use { input ->
                    input.seek(offset)
                    val rows = ArrayList<DocFile>(250)
                    while (rows.size < 250 && input.filePointer < input.length())
                        rows.add(DocFile(input.readUTF(), input.readUTF(), Uri.parse(input.readUTF()), input.readLong(), input.readLong()))
                    offset = input.filePointer
                    rows
                }
                if (batch.isEmpty()) break
                yieldAll(batch)
            }
        }
        override fun close() { root.deleteRecursively() }
    }

    private val lock = Mutex()
    private val scanLock = Mutex()
    private fun prefs() = realm.query(AppPrefs::class).first().find()!!
    suspend fun serialized(block: suspend () -> Unit) = lock.withLock { block() }
    fun folders() = realm.query(LibraryFolder::class, "connected == true").asFlow().map { it.list.toList() }
    fun locations(id: String) = realm.query(LibraryLocation::class, "folderId == $0", id).asFlow().map { it.list.toList() }
    fun identity(uri: Uri): String = tagFileIdentity(uri.toString())
    fun rootDocument(uri: Uri): Uri = if (DocumentsContract.isDocumentUri(getAppContext(), uri)) uri else
        DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))

    suspend fun connect(uri: Uri, reconnect: String? = null, music: Boolean = false): String = withContext(Dispatchers.IO) {
        val root = rootDocument(uri)
        val id = identity(root)
        require(reconnect == null || reconnect == id) { getAppContext().getString(ac.mdiq.podcini.R.string.folders_same_root) }
        val resolver = getAppContext().contentResolver
        try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        catch (_: SecurityException) { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        persistedTrees.add(uri)
        val doc = DocumentFile.fromSingleUri(getAppContext(), root) ?: throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_unavailable))
        require(doc.isDirectory && doc.canRead()) { getAppContext().getString(ac.mdiq.podcini.R.string.folders_unavailable) }
        val existing = realm.query(LibraryFolder::class, "id == $0", id).first().find()
        upsert(existing ?: LibraryFolder().apply { this.id = id }) {
            it.uri = root.toString(); it.name = doc.name.orEmpty(); it.connected = true
            it.writable = doc.canWrite(); it.status = "pending"; it.error = ""
        }
        if (music) scanLock.withLock {
            val feed = folderFeed(root.toString(), doc.name.orEmpty())
            if (feed.audioTypeSetting != Feed.AudioType.MUSIC) upsert(feed) { it.audioTypeSetting = Feed.AudioType.MUSIC }
        }
        refresh()
        id
    }

    fun refresh(coalesce: Boolean = false) {
        WorkManager.getInstance(getAppContext()).enqueueUniqueWork("library-folders", if (coalesce) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<LibraryFolderWorker>().build())
    }
    fun schedule() {
        val manager = WorkManager.getInstance(getAppContext())
        manager.enqueueUniquePeriodicWork("library-folders-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<LibraryFolderWorker>(6, TimeUnit.HOURS).build())
        val staleBefore = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(6)
        val needsScan = !prefs().libraryFoldersMigrated ||
            realm.query(LibraryFolder::class, "connected == true AND scannedAt < $0", staleBefore).count().find() > 0
        if (needsScan) manager.enqueueUniqueWork("library-folders", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<LibraryFolderWorker>().build())
    }

    /** Legacy imports are adopted in place; no media or user state is rewritten. */
    suspend fun migrate() {
        if (prefs().libraryFoldersMigrated) return
        val urls = realm.query(Feed::class, "isLocal == true").find().mapNotNull { it.downloadUrl }.toMutableSet()
        realm.query(Volume::class, "isLocal == true").find().map { it.uriString }.filter { it.isNotBlank() }.forEach(urls::add)
        val custom = prefs().customMediaUri
        if (custom.isNotBlank()) urls.add(custom)
        for (url in urls.filter { it.startsWith("content:") }) {
            try {
                val uri = rootDocument(Uri.parse(url)); val id = identity(uri)
                val existing = realm.query(LibraryFolder::class, "id == $0", id).first().find()
                if (existing != null) {
                    if (url == custom) upsert(existing) { it.downloadUri = custom }
                    continue
                }
                val doc = DocumentFile.fromSingleUri(getAppContext(), uri)
                upsert(LibraryFolder().apply {
                    this.id = id; this.uri = uri.toString(); name = doc?.name ?: Uri.decode(url).substringAfterLast('/')
                    writable = doc?.canWrite() == true
                    if (url == custom) downloadUri = custom
                }) {}
            } catch (_: Exception) { /* Invalid legacy URLs remain on their original records. */ }
        }
        upsert(prefs()) { it.libraryFoldersMigrated = true }
    }

    suspend fun disconnect(id: String) = lock.withLock {
        val folder = realm.query(LibraryFolder::class, "id == $0", id).first().find() ?: return@withLock
        require(!prefs().useCustomMediaFolder || folder.downloadUri != prefs().customMediaUri) {
            getAppContext().getString(ac.mdiq.podcini.R.string.folders_change_default_first)
        }
        upsert(folder) { it.connected = false; it.status = "disconnected" }
    }

    suspend fun setDefault(id: String?) = lock.withLock {
        require(realm.query(LibraryFileMove::class, "state != 'done' AND state != 'cancelled'").count().find() == 0L) { getAppContext().getString(ac.mdiq.podcini.R.string.folders_finish_move) }
        val previousClips = runCatching { clipsDir.absPath }.getOrNull()
        if (previousClips != null) realm.write {
            query(Episode::class, "clipStorageUri == ''").find().filter { it.clips.isNotEmpty() }.forEach { it.clipStorageUri = previousClips }
        }
        if (id == null) {
            upsert(prefs()) { it.useCustomMediaFolder = false; it.customMediaUri = ""; it.customFolderUnavailable = false }
        } else {
            val folder = realm.query(LibraryFolder::class, "id == $0 AND connected == true", id).first().find() ?: throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_unavailable))
            val root = folder.uri.toUF()
            require(DocumentFile.fromSingleUri(getAppContext(), Uri.parse(folder.uri))?.canWrite() == true) { getAppContext().getString(ac.mdiq.podcini.R.string.folders_read_only) }
            // Use an explicitly owned directory, never an arbitrary existing child with the same name.
            val destination = if (folder.downloadUri.isNotBlank()) folder.downloadUri.toUF() else {
                val children = root.listChildren().map { it.name }.toSet()
                var name = "Podcini.media"; var suffix = 1
                while (name in children) name = "Podcini.media-${suffix++}"
                root.createDirectory(name)
            }
            require(destination.isDirectory()) { getAppContext().getString(ac.mdiq.podcini.R.string.folders_unavailable) }
            upsert(folder) { it.downloadUri = destination.absPath }
            upsert(prefs()) { it.useCustomMediaFolder = true; it.customMediaUri = destination.absPath; it.customFolderUnavailable = false }
        }
    }

    suspend fun scanAll(onStart: suspend () -> Unit = {}) = withContext(Dispatchers.IO) { scanLock.withLock {
        onStart()
        getAppContext().cacheDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("folder-inventory-") }?.forEach { it.deleteRecursively() }
        migrate()
        val roots = realm.query(LibraryFolder::class, "connected == true").find().map { realm.copyFromRealm(it) }
        if (roots.isEmpty()) { scanState.value = LibraryScanProgress(); return@withLock }
        val mediaByDocument = realm.query(Episode::class, "fileUrl != nil AND fileUrl != ''").find()
            .associate { tagFileIdentity(it.fileUrl!!) to it.id }.toMutableMap()
        val localFeeds = realm.query(Feed::class, "isLocal == true").find().map { it.id }.toSet()
        // Older playback code could clear fileUrl after a single failed open.
        realm.query(Episode::class, "fileUrl == nil OR fileUrl == ''").find().forEach { episode ->
            val uri = episode.identifier ?: episode.downloadUrl
            if (episode.feedId in localFeeds && uri?.startsWith("content:") == true)
                mediaByDocument.putIfAbsent(tagFileIdentity(uri), episode.id)
        }
        val audioByName = mutableMapOf<Pair<String, String>, MutableSet<String>>()
        val managedRoots = realm.query(LibraryFolder::class).find().map { it.downloadUri }.filter { it.isNotBlank() }.map(::tagFileIdentity).toSet()
        val foundFolders = mutableSetOf<String>()
        val foundMedia = mutableSetOf<String>()
        val processedFolders = mutableSetOf<String>()
        val processedMedia = mutableSetOf<String>()
        val successfulMedia = mutableSetOf<String>()
        val failedDocuments = mutableSetOf<String>()
        val inventories = mutableMapOf<String, Inventory>()
        scanState.value = LibraryScanProgress(phase = "discovering", rootsTotal = roots.size)
        try {
            // Enumerate once before reading tags: first imports also get an accurate denominator.
            for (folder in roots) {
                realm.write { query(LibraryFolder::class, "id == $0", folder.id).first().find()?.let { it.status = "scanning"; it.error = "" } }
                val inventory = Inventory()
                inventories[folder.id] = inventory
                val root = Uri.parse(folder.uri)
                val visited = mutableSetOf<String>()
                suspend fun discover(parent: Uri, path: String, appDirectory: Boolean = false) {
                    currentCoroutineContext().ensureActive()
                    val parentId = identity(parent)
                    if (!visited.add(parentId)) return
                    val managed = appDirectory || parentId in managedRoots
                    scanState.value = scanState.value.copy(current = path)
                    try {
                        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getDocumentId(parent))
                        val cursor = getAppContext().contentResolver.query(children,
                            arrayOf("document_id", "_display_name", "mime_type", "_size", "last_modified"), null, null, null)
                            ?: throw IOException("Folder listing unavailable")
                        inventory.record(parentId) { output -> cursor.use { c ->
                            if (c.extras.getBoolean(DocumentsContract.EXTRA_LOADING) || c.extras.containsKey(DocumentsContract.EXTRA_ERROR))
                                throw IOException("Incomplete folder listing")
                            while (c.moveToNext()) {
                                output.writeUTF(c.getString(1).orEmpty()); output.writeUTF(c.getString(2).orEmpty())
                                output.writeUTF(DocumentsContract.buildDocumentUriUsingTree(root, c.getString(0)).toString())
                                output.writeLong(c.getLong(3)); output.writeLong(c.getLong(4))
                            }
                        } }
                        val files = inventory.children(parentId)
                        foundFolders.add(parentId)
                        files.filter { it.type != DocumentsContract.Document.MIME_TYPE_DIR }.forEach { file ->
                            val mime = getMimeType(file.type, file.name).orEmpty()
                            val id = identity(file.uri)
                            if (!managed && mime.startsWith("audio/") && '.' in file.name)
                                audioByName.getOrPut(parentId to file.name.substringBeforeLast('.')) { mutableSetOf() }.add(id)
                            if ((mime.startsWith("audio/") || mime.startsWith("video/")) && (!managed || id in mediaByDocument)) foundMedia.add(id)
                        }
                        scanState.value = scanState.value.copy(foldersTotal = foundFolders.size, mediaTotal = foundMedia.size)
                        for (file in files.filter { it.type == DocumentsContract.Document.MIME_TYPE_DIR }) {
                            if (!(managed && file.name == "clips")) discover(file.uri, "$path / ${file.name}", managed)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        inventory.failures++
                        if (failedDocuments.add(parentId)) scanState.value = scanState.value.copy(issues = scanState.value.issues + 1)
                    }
                }
                discover(root, folder.name)
                scanState.value = scanState.value.copy(rootsDone = scanState.value.rootsDone + 1)
            }
            // Match only a single missing source and a single current audio file in the same directory.
            // Overlapping tree grants can list the same document more than once.
            val replacements = mutableMapOf<String, String>()
            val missing = realm.query(LibraryLocation::class, "directory == false AND appOwned == false").find()
                .filter { it.documentId !in foundMedia && mediaByDocument[it.documentId] == it.episodeId &&
                    getMimeType(null, it.name)?.startsWith("audio/") == true }
                .groupBy { it.parentId to it.name.substringBeforeLast('.') }
            for ((name, locations) in missing) {
                val old = locations.distinctBy { it.documentId }.singleOrNull() ?: continue
                val current = audioByName[name]?.singleOrNull() ?: continue
                if (current !in mediaByDocument) replacements[current] = old.documentId
            }
            scanState.value = scanState.value.copy(phase = "indexing", rootsDone = 0)
            for (folder in roots) {
                currentCoroutineContext().ensureActive()
                val current = realm.query(LibraryFolder::class, "id == $0", folder.id).first().find() ?: continue
                upsert(current) { it.status = "scanning"; it.error = "" }
                scanState.value = scanState.value.copy(current = folder.name)
                try {
                    scan(folder, mediaByDocument, replacements, inventories.getValue(folder.id), alreadyProcessed = { it in successfulMedia },
                        onFolder = { id ->
                            processedFolders.add(id)
                            scanState.value = scanState.value.copy(foldersDone = processedFolders.size)
                        },
                        onMedia = { id, failed ->
                            processedMedia.add(id)
                            if (!failed) successfulMedia.add(id)
                            val newFailure = failed && failedDocuments.add(id)
                            scanState.value = scanState.value.copy(
                                mediaDone = processedMedia.size, issues = scanState.value.issues + if (newFailure) 1 else 0)
                        },
                        onCurrent = { name -> scanState.value = scanState.value.copy(current = name) })
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    upsert(current) { it.status = "unavailable"; it.error = e.message.orEmpty() }
                    if (inventories.getValue(folder.id).failures == 0) scanState.value = scanState.value.copy(issues = scanState.value.issues + 1)
                }
                scanState.value = scanState.value.copy(rootsDone = scanState.value.rootsDone + 1)
            }
            MusicArtworkWorker.request()
            scanState.value = scanState.value.copy(phase = "complete", current = "")
        } finally {
            inventories.values.forEach { it.close() }
            if (scanState.value.active) scanState.value = scanState.value.copy(phase = "interrupted", current = "")
            withContext(NonCancellable) {
                realm.write { query(LibraryFolder::class, "status == 'scanning'").find().forEach { it.status = "pending" } }
            }
        }
    } }

    private fun folderFeed(uri: String, name: String): Feed {
        val query = realm.query(Feed::class, "isLocal == true AND downloadUrl == $0", uri)
        query.first().find()?.let { return it }
        val feed = Feed(uri, null, name).apply { isLocal = true; keepUpdated = false; autoDownload = false }
        addNewFeed(feed)
        return realm.query(Feed::class, "id == $0", feed.id).first().find()!!
    }

    private fun localContentKind(mime: String, metadata: Episode, feed: Feed, previous: String): String = when {
        mime.startsWith("video/") -> "video"
        previous == "music" || feed.audioTypeSetting == Feed.AudioType.MUSIC ||
            metadata.artist.isNotBlank() || metadata.album.isNotBlank() || metadata.albumArtist.isNotBlank() -> "music"
        else -> "audio"
    }

    private suspend fun scan(folder: LibraryFolder, mediaByDocument: MutableMap<String, Long>, replacements: Map<String, String>, inventory: Inventory,
                             alreadyProcessed: (String) -> Boolean, onFolder: (String) -> Unit, onMedia: (String, Boolean) -> Unit, onCurrent: (String) -> Unit) {
        val root = Uri.parse(folder.uri)
        val doc = DocumentFile.fromSingleUri(getAppContext(), root) ?: throw IOException("Folder unavailable")
        if (!doc.isDirectory || !doc.canRead()) throw IOException("Folder access required")
        val generation = System.currentTimeMillis()
        var partial = inventory.failures > 0
        var count = 0
        val visited = mutableSetOf<String>()
        val localFeed = folderFeed(folder.uri, folder.name)
        val managedRoots = realm.query(LibraryFolder::class).find().map { it.downloadUri }.filter { it.isNotBlank() }.map(::tagFileIdentity).toSet()
        suspend fun index(file: DocFile, parentId: String, managed: Boolean, path: String) {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                val documentId = identity(file.uri)
                val directory = file.type == DocumentsContract.Document.MIME_TYPE_DIR
                val mime = getMimeType(file.type, file.name).orEmpty()
                if (!directory && !mime.startsWith("audio/") && !mime.startsWith("video/")) return
                val key = "${folder.id}|$documentId"
                var episodeId = 0L
                var owned = false
                if (!directory) {
                    // An unfinished download or a clip is not a new library item.
                    if (managed && mediaByDocument[documentId] == null) return
                    onCurrent("$path / ${file.name}")
                    var failed = false
                    var finished = true
                    try {
                        val mediaFile = file.copy(type = mime)
                        val known = mediaByDocument[documentId]?.let { realm.query(Episode::class, "id == $0", it).first().find() }
                        val signature = mediaFile.scanSignature(music = known?.contentKind == "music")
                        val listingMatches = signature.isNotEmpty() && known?.localScanSignature == signature &&
                            known.fileUrl == file.uri.toString()
                        if (!listingMatches && !alreadyProcessed(documentId)) {
                            getAppContext().contentResolver.openFileDescriptor(file.uri, "r")?.use { } ?: throw IOException("File unavailable")
                        }
                        val metadata by lazy { readLocalMedia(localFeed, mediaFile) }
                        var forceTags = true
                        val sourceId = replacements[documentId]?.takeIf { source ->
                            val candidateId = mediaByDocument[source]
                            val candidate = candidateId?.let { realm.query(Episode::class, "id == $0", it).first().find() }
                            candidate != null && documentId !in mediaByDocument &&
                                (candidate.duration <= 0 || metadata.duration <= 0 ||
                                    kotlin.math.abs(candidate.duration.toLong() - metadata.duration) <= 2000)
                        }
                        val existingId = mediaByDocument[sourceId ?: documentId]
                        if (existingId != null) {
                            episodeId = existingId
                            val existing = known ?: realm.query(Episode::class, "id == $0", existingId).first().find() ?: return
                            // A download may have moved since discovery; never restore its obsolete location.
                            val previousUri = existing.fileUrl?.takeIf { it.isNotBlank() } ?: existing.identifier ?: existing.downloadUrl.orEmpty()
                            if (tagFileIdentity(previousUri) != (sourceId ?: documentId)) { partial = true; failed = true; return }
                            owned = existing.feedId != localFeed.id && existing.feed?.isLocal != true
                            // RSS remains authoritative for downloaded podcast metadata.
                            if (owned && !alreadyProcessed(documentId) && existing.localScanSignature != signature) {
                                upsert(existing) { it.localScanSignature = signature }
                            }
                            val unchanged = listingMatches &&
                                existing.contentKind == localContentKind(mime, existing, localFeed, existing.contentKind)
                            forceTags = !owned && !unchanged
                            if (!owned && !unchanged && !alreadyProcessed(documentId)) {
                                upsert(existing) {
                                    it.title = metadata.title; it.artist = metadata.artist; it.album = metadata.album
                                    it.albumArtist = metadata.albumArtist; it.trackNumber = metadata.trackNumber
                                    it.discNumber = metadata.discNumber; it.duration = metadata.duration
                                    it.hasEmbeddedPicture = metadata.hasEmbeddedPicture
                                    if (sourceId != null) {
                                        val oldTags = query(MediaTagState::class, "key == $0", sourceId).first().find()
                                        if (oldTags != null && oldTags.episodeId == it.id) {
                                            check(!oldTags.writing) { "Tag write in progress" }
                                            if (oldTags.status != TagSaveStatus.SAVED.name && oldTags.revision > 0 && oldTags.desired.isNotBlank() &&
                                                query(MediaTagState::class, "key == $0", documentId).first().find() == null) {
                                                copyToRealm(MediaTagState().apply {
                                                    this.key = documentId; this.episodeId = existingId; uri = file.uri.toString()
                                                    baseline = oldTags.baseline; desired = oldTags.desired; previous = oldTags.previous
                                                    revision = oldTags.revision; status = TagSaveStatus.PENDING.name
                                                })
                                            }
                                            delete(oldTags)
                                        }
                                        it.identifier = metadata.identifier
                                        it.downloadUrl = metadata.downloadUrl
                                        it.mimeType = mime
                                        it.size = file.length
                                    }
                                    it.fileUrl = file.uri.toString()
                                    it.contentKind = localContentKind(mime, metadata, localFeed, it.contentKind)
                                    it.localScanSignature = mediaFile.scanSignature(music = it.contentKind == "music")
                                    if (it.contentKind == "music") it.pubDate = metadata.pubDate
                                }
                                if (sourceId != null) {
                                    mediaByDocument.remove(sourceId)
                                    mediaByDocument[documentId] = episodeId
                                }
                            }
                        } else {
                            val media = metadata.apply {
                                id = getEntityId(); fileUrl = file.uri.toString()
                                contentKind = localContentKind(mime, this, localFeed, "")
                                localScanSignature = mediaFile.scanSignature(music = contentKind == "music")
                                if (contentKind != "music" && pubDate == 0L) pubDate = file.lastModified
                            }
                            upsert(media) {}; episodeId = media.id; mediaByDocument[documentId] = episodeId
                        }
                        if (!alreadyProcessed(documentId)) MediaTagRepository.refresh(episodeId, force = forceTags, localAudio = !owned && mime.startsWith("audio/"))
                        count++
                    } catch (e: CancellationException) { finished = false; throw e }
                    catch (_: Exception) { partial = true; failed = true; return }
                    finally { if (finished) onMedia(documentId, failed) }
                }
                val old = realm.query(LibraryLocation::class, "key == $0", key).first().find()
                upsert(old ?: LibraryLocation().apply { this.key = key }) {
                    it.folderId = folder.id; it.documentId = documentId; it.parentId = parentId
                    it.uri = file.uri.toString(); it.name = file.name; it.directory = directory
                    it.episodeId = episodeId; it.available = true; it.appOwned = owned; it.generation = generation
                }
            }
        }
        suspend fun walk(parent: Uri, appDirectory: Boolean = false, path: String = folder.name) {
            currentCoroutineContext().ensureActive()
            val parentId = identity(parent)
            val managed = appDirectory || parentId in managedRoots
            if (!visited.add(parentId)) return
            val files = inventory.children(parentId)
            for (file in files) {
                index(file, parentId, managed, path)
                if (file.type == DocumentsContract.Document.MIME_TYPE_DIR && !(managed && file.name == "clips")) {
                    try { walk(file.uri, managed, "$path / ${file.name}") }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { partial = true }
                }
            }
            onFolder(parentId)
        }
        walk(root)
        val writable = doc.canWrite()
        realm.write {
            if (!partial) query(LibraryLocation::class, "folderId == $0 AND generation != $1", folder.id, generation).find().forEach { it.available = false }
            query(LibraryFolder::class, "id == $0", folder.id).first().find()?.let {
                it.status = if (partial) "partial" else "ready"; it.scannedAt = generation
                it.writable = writable; it.mediaCount = count
            }
        }
    }
}

