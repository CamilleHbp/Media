package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.storage.tags.NativeTagCodec
import ac.mdiq.podcini.storage.tags.TagFileAccess
import ac.mdiq.podcini.storage.tags.sha256
import android.net.Uri
import android.provider.DocumentsContract as Docs
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun lyricMimeType(ext: String): String =
    android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"

internal fun readLyricText(input: InputStream): String {
    val limit = 1024 * 1024
    val bytes = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (bytes.size() + count > limit) throw IOException("Lyrics file too large")
        bytes.write(buffer, 0, count)
    }
    return bytes.toString("UTF-8")
}

internal class LyricFiles(val location: String, private val chosenFolder: Uri? = null) {
    private val access = TagFileAccess(location)
    private val resolver get() = getAppContext().contentResolver
    private val mediaName by lazy {
        if (chosenFolder == null || access.localFile != null) access.stat().name
        else {
            val grantedMedia = Docs.buildDocumentUriUsingTree(chosenFolder, Docs.getDocumentId(access.uri))
            TagFileAccess(grantedMedia.toString()).stat().name
        }
    }
    fun name(ext: String) = mediaName.substringBeforeLast('.', mediaName) + "." + ext

    // Use the document tree grant, including an explicitly selected immediate parent for opaque providers.
    private val parent: Uri by lazy {
        val media = access.uri
        val id = Docs.getDocumentId(media)
        val tree = chosenFolder ?: media.takeIf(Docs::isTreeUri) ?: resolver.persistedUriPermissions
            .firstOrNull { it.uri.authority == media.authority && Docs.isTreeUri(it.uri) &&
                id.startsWith(Docs.getTreeDocumentId(it.uri).trimEnd('/') + "/") }?.uri ?: throw IOException("Folder required")
        require(tree.authority == media.authority)
        val root = Docs.getTreeDocumentId(tree)
        val pid = if (chosenFolder != null) root else id.substringBeforeLast('/', root).ifEmpty { root }
        val uri = Docs.buildDocumentUriUsingTree(tree, pid)
        if (find(uri, mediaName) != id) throw IOException("Select the audio folder")
        uri
    }
    private fun find(folder: Uri, name: String): String? {
        val children = Docs.buildChildDocumentsUriUsingTree(folder, Docs.getDocumentId(folder))
        val projection = arrayOf(Docs.Document.COLUMN_DISPLAY_NAME, Docs.Document.COLUMN_DOCUMENT_ID)
        resolver.query(children, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) if (cursor.getString(0) == name) return cursor.getString(1)
            return null
        }
        throw IOException("Folder unavailable")
    }
    private fun sibling(ext: String): Uri? {
        val file = access.localFile
        if (file != null) return File(file.parentFile, name(ext)).takeIf { it.isFile }?.let(Uri::fromFile)
        return find(parent, name(ext))?.let { Docs.buildDocumentUriUsingTree(parent, it) }
    }
    private fun read(uri: Uri): String = resolver.openInputStream(uri)?.use(::readLyricText) ?: throw IOException("Cannot read lyrics")
    fun snapshot(): Map<String, String> = listOf("lrc", "txt", "ttml").mapNotNull { ext ->
        sibling(ext)?.let { ext to read(it) }
    }.toMap()
    fun embedded(): String {
        val file = access.localFile
        if (file != null) return NativeTagCodec.readLyrics(file.absolutePath).orEmpty()
        return resolver.openFileDescriptor(access.uri, "r")?.use { NativeTagCodec.readLyrics("/proc/self/fd/" + it.fd) }.orEmpty()
    }
    fun write(ext: String, text: String, baseline: Map<String, String>?, replace: Boolean): Boolean {
        val old = sibling(ext)
        val original = old?.let(::read)
        if (!replace && (baseline == null && old != null || baseline?.get(ext) != original)) return false
        val file = access.localFile
        if (file != null) {
            val target = File(file.parentFile, name(ext))
            require(target.canonicalFile != file.canonicalFile)
            val temp = File.createTempFile(".podcini-lyrics", ".tmp", file.parentFile)
            try {
                temp.writeText(text)
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally { temp.delete() }
        } else {
            val dest = old ?: Docs.createDocument(resolver, parent, lyricMimeType(ext), name(ext)) ?: throw IOException("Cannot create lyrics")
            try {
                if (old == null && TagFileAccess(dest.toString()).stat().name != name(ext)) {
                    throw IOException("Provider renamed the lyrics file")
                }
                fun put(value: String) = resolver.openOutputStream(dest, "wt")?.use { it.write(value.encodeToByteArray()) }
                    ?: throw IOException("Cannot write lyrics")
                put(text)
                if (read(dest) != text) throw IOException("Incomplete lyrics write")
            } catch (failure: Exception) {
                runCatching {
                    if (original != null) resolver.openOutputStream(dest, "wt")?.use { it.write(original.encodeToByteArray()) }
                    else Docs.deleteDocument(resolver, dest)
                }
                throw failure
            }
        }
        return true
    }
}

internal fun lyricHash(value: String) = value.byteInputStream().use(::sha256)

