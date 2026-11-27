package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import ac.mdiq.podcini.storage.tags.tagFileIdentity
import ac.mdiq.podcini.storage.utils.*
import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.buffer
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

object LibraryMoves {
    @Volatile private var pauseRequested = false
    private val execution = MutableStateFlow("idle")
    val activity = execution.asStateFlow()
    fun jobs() = realm.query(LibraryFileMove::class, "state != 'cancelled'").asFlow().map { it.list.toList() }
    suspend fun pause() {
        pauseRequested = true
        execution.value = "stopping"
        LibraryFolders.serialized {
            realm.write { query(LibraryFileMove::class, "state != 'done' AND state != 'cancelled'").find().forEach { it.paused = true } }
        }
        execution.value = "idle"
    }
    suspend fun cancel() {
        pauseRequested = true
        execution.value = "stopping"
        LibraryFolders.serialized {
            realm.write {
                query(LibraryFileMove::class, "state != 'done' AND state != 'cancelled'").find().forEach {
                    // Committed references remain valid; an undeletable original is retained.
                    it.state = if (it.state == "committed") "done" else "cancelled"
                }
            }
        }
        execution.value = "idle"
    }
    fun resume() {
        execution.value = "queued"
        pauseRequested = false
        runOnIOScope {
            realm.write { query(LibraryFileMove::class, "paused == true").find().forEach { it.paused = false } }
            WorkManager.getInstance(getAppContext()).enqueueUniqueWork("library-moves", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<LibraryMoveWorker>().build())
        }
    }
    suspend fun prepare() = withContext(Dispatchers.IO) { LibraryFolders.serialized {
        val root = mediaDir.absPath
        val existing = realm.query(LibraryFileMove::class, "state != 'done' AND state != 'cancelled'").find()
        require(existing.isEmpty() || existing.all { it.targetRoot == root }) { getAppContext().getString(ac.mdiq.podcini.R.string.folders_finish_move) }
        val pendingDownloads = appAttribsFlow!!.value.episodeIdsToDownload.toSet()
        val episodes = realm.query(Episode::class).find().filter {
            it.feed?.isLocal != true && !it.fileUrl.isNullOrBlank() && it.id !in pendingDownloads &&
                (it.downloadUrl?.startsWith("https://") == true || it.downloadUrl?.startsWith("http://") == true)
        }
        for (episode in episodes) {
            val source = episode.fileUrl!!
            val target = root.toUF()
            // Actual child identity rather than a URI string prefix (SAF tree URIs differ).
            val alreadyHere = target.listChildren().filter { it.isDirectory() }.any { dir ->
                dir.listChildren().any { tagFileIdentity(it.absPath) == tagFileIdentity(source) }
            }
            if (!alreadyHere) add(episode.id, source, root, generateFileName(episode.feed?.title ?: "Media"), episode.getMediafilename(), false)
            val targetClips = target.listChildren().firstOrNull { it.name == "clips" && it.isDirectory() }?.listChildren().orEmpty()
            for (clip in episode.clips) {
                val sourceClip = episode.getClipFile(clip)
                if (sourceClip.exists() && targetClips.none { tagFileIdentity(it.absPath) == tagFileIdentity(sourceClip.absPath) })
                    add(episode.id, sourceClip.absPath, root, "clips", "recorded_${episode.id}_$clip", true)
            }
        }
        resume()
    } }
    private suspend fun add(episode: Long, source: String, root: String, directory: String, name: String, asset: Boolean) {
        if (realm.query(LibraryFileMove::class, "source == $0 AND targetRoot == $1 AND state != 'cancelled'", source, root).first().find() != null) return
        upsert(LibraryFileMove().apply {
            id = UUID.randomUUID().toString(); episodeId = episode; this.source = source; targetRoot = root
            relativeDirectory = directory; this.name = name; this.asset = asset
        }) {}
    }
    private fun hash(file: UnifiedFile): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.source().buffer().use { source ->
            val bytes = ByteArray(64 * 1024)
            while (true) { val count = source.read(bytes); if (count < 0) break; digest.update(bytes, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    suspend fun run(): Boolean = withContext(Dispatchers.IO) {
        execution.value = "running"
        try {
        val jobs = realm.query(LibraryFileMove::class, "state != 'done' AND state != 'cancelled' AND paused == false").find().map { realm.copyFromRealm(it) }
        for (job in jobs) {
            if (pauseRequested) return@withContext true
            currentCoroutineContext().ensureActive()
            try {
                // Finish or safely journal a single file before responding to cancellation.
                withContext(NonCancellable) { LibraryFolders.serialized { if (!pauseRequested) MediaTagRepository.serialized { move(job) } } }
            } catch (e: Exception) {
                realm.write { query(LibraryFileMove::class, "id == $0", job.id).first().find()?.let { it.error = e.message.orEmpty() } }
                return@withContext false
            }
        }
        LibraryFolders.refresh()
        true
        } finally { if (execution.value != "stopping") execution.value = "idle" }
    }
    private suspend fun move(job: LibraryFileMove) {
        val source = job.source.toUF()
        var destination = job.destination.takeIf { it.isNotBlank() }?.toUF()
        if (job.state != "committed") {
            val episode = realm.query(Episode::class, "id == $0", job.episodeId).first().find() ?: throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_move_missing))
            if (!job.asset && tagFileIdentity(episode.fileUrl.orEmpty()) != tagFileIdentity(job.source)) throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_move_changed))
            val pending = MediaTagRepository.state(episode)
            if (pending != null && pending.status in listOf("PENDING", "CONFLICT", "NEEDS_ACCESS", "FAILED")) throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_tags_pending))
            val root = job.targetRoot.toUF()
            val dir = root.listChildren().firstOrNull { it.name == job.relativeDirectory && it.isDirectory() } ?: root.createDirectory(job.relativeDirectory)
            if (destination == null) {
                val conflict = dir.listChildren().any { it.name == job.name }
                // A collision is never overwritten, including a previous unjournaled partial copy.
                val name = if (conflict) "${job.id}-${job.name}" else job.name
                destination = dir.createFile(episode.mimeType ?: "application/octet-stream", name)
                val uri = destination.absPath
                realm.write { query(LibraryFileMove::class, "id == $0", job.id).first().find()!!.destination = uri }
            }
            source.copyTo(destination)
            if (source.size() != destination.size() || hash(source) != hash(destination)) throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_copy_failed))
            val uri = destination.absPath
            realm.write {
                val item = query(Episode::class, "id == $0", job.episodeId).first().find() ?: throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_move_missing))
                if (!job.asset) {
                    item.fileUrl = uri
                    query(LibraryLocation::class, "episodeId == $0", job.episodeId).find().forEach { it.available = false }
                }
                val row = query(LibraryFileMove::class, "id == $0", job.id).first().find()!!
                row.state = "committed"; row.error = ""
            }
        }
        // After a crash, reverify both copies before deleting the source.
        if (source.exists()) {
            val dest = destination ?: throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_move_missing))
            if (hash(source) != hash(dest)) throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_move_changed))
            if (!source.delete()) throw IOException(getAppContext().getString(ac.mdiq.podcini.R.string.folders_cleanup_failed))
        }
        realm.write { query(LibraryFileMove::class, "id == $0", job.id).first().find()!!.state = "done" }
        if (job.asset) {
            val remaining = realm.query(LibraryFileMove::class, "episodeId == $0 AND asset == true AND state != 'done' AND state != 'cancelled'", job.episodeId).count().find()
            if (remaining == 0L) {
                val clips = job.targetRoot.toUF().listChildren().first { it.name == "clips" }
                realm.write { query(Episode::class, "id == $0", job.episodeId).first().find()?.clipStorageUri = clips.absPath }
            }
        }
    }
}

class LibraryMoveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AppConfig.awaitInitialized()
        return if (LibraryMoves.run()) Result.success() else Result.failure()
    }
}
