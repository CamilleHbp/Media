package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.LibraryFolder
import ac.mdiq.podcini.storage.model.LibraryLocation
import ac.mdiq.podcini.storage.tags.tagFileIdentity
import ac.mdiq.podcini.storage.model.Episode
import io.github.xilinjia.krdb.query.Sort
import java.io.File
import java.io.IOException
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun indexedParentFolder(episodeId: Long, fileIdentity: String): Uri? {
    val locations = realm.query(LibraryLocation::class,
        "episodeId == $0 AND documentId == $1 AND available == true", episodeId, fileIdentity).find()
    for (location in locations) {
        val folder = realm.query(LibraryFolder::class, "id == $0 AND connected == true", location.folderId).first().find() ?: continue
        val parent = if (location.parentId == folder.id) folder.uri else
            realm.query(LibraryLocation::class, "key == $0 AND directory == true AND available == true",
                "${folder.id}|${location.parentId}").first().find()?.uri
        if (parent != null) return Uri.parse(parent)
    }
    return null
}

/** Resolve the stored item itself, even if the default download directory has since changed. */
internal fun mediaParentFolder(context: Context, episodeId: Long, location: String): Uri? {
    if (location.isBlank()) return null
    val uri = Uri.parse(location)
    return try {
        when (uri.scheme) {
            null, "file" -> {
                val root = context.getExternalFilesDir("media")?.canonicalFile ?: return null
                val file = File(if (uri.scheme == null) location else uri.path ?: return null).canonicalFile
                if (!file.isFile || !file.toPath().startsWith(root.toPath())) return null
                val relative = file.parentFile?.relativeTo(root)?.path ?: return null
                val id = if (relative.isEmpty()) DownloadDocumentsProvider.ROOT_ID else "${DownloadDocumentsProvider.ROOT_ID}/$relative"
                DocumentsContract.buildDocumentUri("${context.packageName}.downloads", id)
            }
            "content" -> {
                indexedParentFolder(episodeId, tagFileIdentity(location))?.let { return it }
                if (!DocumentsContract.isTreeUri(uri) || !DocumentsContract.isDocumentUri(context, uri)) return null
                val path = DocumentsContract.findDocumentPath(context.contentResolver, uri)?.path ?: return null
                if (path.size < 2 || path.last() != DocumentsContract.getDocumentId(uri)) return null
                DocumentsContract.buildDocumentUriUsingTree(uri, path[path.lastIndex - 1])
            }
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    }
}

// Use saved locations even after a rename, regardless of the visible episode filter.
internal suspend fun openPodcastFolder(context: Context, feedId: Long): Int? = withContext(Dispatchers.IO) {
    val downloads = realm.query(Episode::class, "feedId == $0 AND fileUrl != nil AND fileUrl != ''", feedId)
        .sort("downloadTime", Sort.DESCENDING).find()
    if (downloads.isEmpty()) return@withContext R.string.podcast_folder_empty
    val folder = downloads.firstNotNullOfOrNull { mediaParentFolder(context, it.id, it.fileUrl.orEmpty()) }
        ?: return@withContext R.string.folders_unavailable
    withContext(Dispatchers.Main) { openFolder(context, folder) }
}

/** A null folder selects the Files root backed by Podcini's default download directory. */
internal suspend fun openFolder(context: Context, folder: Uri?): Int? {
    return try {
        val uri = if (folder == null) DocumentsContract.buildRootUri("${context.packageName}.downloads", DownloadDocumentsProvider.ROOT_ID)
        else withContext(Dispatchers.IO) {
            val document = LibraryFolders.rootDocument(folder)
            if (context.contentResolver.getType(document) == DocumentsContract.Document.MIME_TYPE_DIR) document else null
        } ?: return R.string.folders_unavailable
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, if (folder == null) DocumentsContract.Root.MIME_TYPE_ITEM else DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        null
    } catch (e: ActivityNotFoundException) {
        R.string.folders_no_browser
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        R.string.folders_unavailable
    }
}
