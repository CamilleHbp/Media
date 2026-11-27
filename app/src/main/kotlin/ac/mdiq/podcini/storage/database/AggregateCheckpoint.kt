package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.LibraryMedia
import ac.mdiq.podcini.storage.model.libraryJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

@Serializable
internal data class AggregateRecord(val media: LibraryMedia, val image: String?, val albumArtist: String)

/** Atomic 250-row checkpoints. A changed database identity/version makes old batches ineligible. */
internal class AggregateCheckpoint(root: File, identity: String) {
    private val directory = File(root, java.security.MessageDigest.getInstance("SHA-256")
        .digest(identity.toByteArray()).joinToString("") { "%02x".format(it) })
    init {
        root.mkdirs()
        root.listFiles()?.filter { it != directory }?.forEach { it.deleteRecursively() }
        directory.mkdirs()
    }
    fun read(offset: Int): List<AggregateRecord>? = runCatching {
        val file = File(directory, "$offset.json")
        if (file.exists()) libraryJson.decodeFromString<List<AggregateRecord>>(file.readText()) else null
    }.getOrNull()
    fun write(offset: Int, records: List<AggregateRecord>) {
        val pending = File(directory, "$offset.pending")
        pending.writeText(libraryJson.encodeToString(records))
        check(pending.renameTo(File(directory, "$offset.json"))) { "Cannot commit aggregate checkpoint" }
    }
}
