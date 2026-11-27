package ac.mdiq.podcini.storage.library

import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/** Read-only Files root for the app-specific media directory. */
class DownloadDocumentsProvider : DocumentsProvider() {
    companion object {
        const val ROOT_ID = "downloads"
        private val rootColumns = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_MIME_TYPES)
        private val fileColumns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    }

    override fun onCreate() = true

    private fun root() = context!!.getExternalFilesDir("media")?.canonicalFile ?: throw FileNotFoundException()
    private fun resolve(id: String): File {
        val root = root()
        if (id == ROOT_ID) return root
        if (!id.startsWith("$ROOT_ID/")) throw FileNotFoundException()
        val path = File(root, id.removePrefix("$ROOT_ID/"))
        if (path != path.canonicalFile || !path.toPath().startsWith(root.toPath()) || !path.exists()) throw FileNotFoundException()
        return path
    }

    override fun queryRoots(projection: Array<out String>?) = MatrixCursor(projection ?: rootColumns).apply {
        val app = context!!.applicationInfo
        newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_ID)
            add(Root.COLUMN_DOCUMENT_ID, ROOT_ID)
            add(Root.COLUMN_TITLE, app.loadLabel(context!!.packageManager))
            add(Root.COLUMN_ICON, app.icon)
            add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY)
            add(Root.COLUMN_MIME_TYPES, "*/*")
        }
    }

    private fun MatrixCursor.include(id: String, file: File) {
        val type = if (file.isDirectory) Document.MIME_TYPE_DIR else
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, id)
            add(Document.COLUMN_DISPLAY_NAME, if (id == ROOT_ID) context!!.applicationInfo.loadLabel(context!!.packageManager) else file.name)
            add(Document.COLUMN_MIME_TYPE, type)
            add(Document.COLUMN_FLAGS, 0)
            add(Document.COLUMN_SIZE, if (file.isFile) file.length() else null)
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
        }
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?) =
        MatrixCursor(projection ?: fileColumns).apply { include(documentId, resolve(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?) =
        MatrixCursor(projection ?: fileColumns).apply {
            val children = resolve(parentDocumentId).listFiles() ?: throw FileNotFoundException()
            for (file in children) if (file == file.canonicalFile && !file.isHidden) include("$parentDocumentId/${file.name}", file)
        }

    override fun findDocumentPath(parentDocumentId: String?, childDocumentId: String): DocumentsContract.Path {
        val start = parentDocumentId ?: ROOT_ID
        val parent = resolve(start)
        val child = resolve(childDocumentId)
        if (!child.toPath().startsWith(parent.toPath())) throw FileNotFoundException()
        val ids = mutableListOf(start)
        if (child != parent) {
            for (part in parent.toPath().relativize(child.toPath())) ids += "${ids.last()}/$part"
        }
        return DocumentsContract.Path(if (parentDocumentId == null) ROOT_ID else null, ids)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val parent = resolve(parentDocumentId)
        val child = resolve(documentId)
        return child != parent && child.toPath().startsWith(parent.toPath())
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(resolve(documentId), ParcelFileDescriptor.MODE_READ_ONLY)
    }
}
