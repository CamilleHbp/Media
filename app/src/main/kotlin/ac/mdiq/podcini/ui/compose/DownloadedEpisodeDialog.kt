package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.model.Episode
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
fun DownloadedEpisodeDialog(episode: Episode, confirmImmediately: Boolean = false, onDismiss: () -> Unit, onRemove: () -> Unit) {
    var confirming by remember(episode.id, confirmImmediately) { mutableStateOf(confirmImmediately) }
    AlertDialog(
        onDismissRequest = { if (confirming && !confirmImmediately) confirming = false else onDismiss() },
        title = { Text(stringResource(if (confirming) R.string.download_remove_title else R.string.downloaded_label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(episode.title ?: stringResource(R.string.archive_no_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(if (confirming) R.string.download_remove_message else R.string.download_saved_offline))
                if (!confirming && episode.size > 0) Text(
                    stringResource(R.string.download_saved_size, Formatter.formatFileSize(LocalContext.current, episode.size)),
                    style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            if (confirming) TextButton(onClick = onRemove) {
                Text(stringResource(R.string.delete_episode_label), color = MaterialTheme.colorScheme.error)
            } else TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
        dismissButton = {
            if (confirming) TextButton(onClick = { if (confirmImmediately) onDismiss() else confirming = false }) { Text(stringResource(R.string.cancel_label)) }
            else TextButton(onClick = { confirming = true }) {
                Text(stringResource(R.string.delete_episode_label), color = MaterialTheme.colorScheme.error)
            }
        }
    )
}

@Composable
internal fun removeDownloadsLabel(count: Int) = pluralStringResource(R.plurals.remove_selected_downloads, count, count)

@Composable
internal fun RemoveDownloadsDialog(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(removeDownloadsLabel(count)) },
        text = { Text(stringResource(R.string.remove_selected_downloads_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(removeDownloadsLabel(count), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } }
    )
}
