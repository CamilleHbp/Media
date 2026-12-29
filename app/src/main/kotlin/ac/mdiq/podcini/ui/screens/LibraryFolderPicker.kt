package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.library.LibraryFolders
import ac.mdiq.podcini.storage.library.folderPlaylist
import ac.mdiq.podcini.storage.utils.AddLocalFolder
import ac.mdiq.podcini.ui.compose.LabelSwitch
import ac.mdiq.podcini.utils.UserError
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal suspend fun openFolderPlaylist(rootId: String, documentId: String = rootId) {
    try {
        navTo(Queues(folderPlaylist(rootId, documentId).id))
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { UserError.Storage.report("FolderPlaylist", e) }
}

@Composable
internal fun rememberLibraryFolderPicker(music: Boolean = false, onLibraryAdded: () -> Unit = {}): (Boolean) -> Unit {
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<Uri?>(null) }
    var asPlaylist by rememberSaveable { mutableStateOf(false) }
    fun connect(uri: Uri, playlist: Boolean) {
        scope.launch {
            try {
                val root = LibraryFolders.connect(uri, music = music)
                if (playlist) openFolderPlaylist(root) else onLibraryAdded()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { UserError.Storage.report("LibraryFolderPicker", e) }
        }
    }
    val picker = rememberLauncherForActivityResult(AddLocalFolder()) { uri ->
        if (uri != null) {
            if (asPlaylist) connect(uri, true) else selected = uri
        }
    }
    selected?.let { uri ->
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text(stringResource(R.string.folders_add)) },
            text = { Column {
                LabelSwitch(R.string.folder_playlist_also, asPlaylist) { asPlaylist = it }
                Text(stringResource(R.string.folder_playlist_hint))
            } },
            confirmButton = { TextButton(onClick = { selected = null; connect(uri, asPlaylist) }) {
                Text(stringResource(R.string.folders_add))
            } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(stringResource(R.string.cancel_label)) } })
    }
    return { playlist -> asPlaylist = playlist; picker.launch(null) }
}
