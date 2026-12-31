package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only explicitly enabled fields form the patch; mixed and untouched values are preserved. */
@Composable
fun BulkMetadataDialog(ids: List<Long>, onDismiss: () -> Unit) {
    val labels = linkedMapOf("TITLE" to R.string.bulk_title, "ARTIST" to R.string.bulk_artist,
        "ALBUM" to R.string.bulk_album, "ALBUMARTIST" to R.string.bulk_album_artist,
        "TRACKNUMBER" to R.string.bulk_track, "DISCNUMBER" to R.string.bulk_disc)
    var initial by remember(ids) { mutableStateOf<Map<String, String?>?>(null) }
    var enabled by rememberSaveable(ids) { mutableStateOf(emptyList<String>()) }
    var edits by rememberSaveable(ids) { mutableStateOf(hashMapOf<String, String>()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(ids) {
        initial = withContext(Dispatchers.IO) {
            val values = ids.mapNotNull { id -> realm.query(Episode::class, "id == $0", id).first().find()?.let {
                mapOf("TITLE" to it.title.orEmpty(), "ARTIST" to it.artist, "ALBUM" to it.album,
                    "ALBUMARTIST" to it.albumArtist, "TRACKNUMBER" to it.trackNumber.takeIf { n -> n > 0 }?.toString().orEmpty(),
                    "DISCNUMBER" to it.discNumber.takeIf { n -> n > 0 }?.toString().orEmpty())
            } }
            labels.keys.associateWith { key -> values.map { it[key].orEmpty() }.distinct().singleOrNull() }
        }
    }
    fun value(key: String) = edits[key] ?: initial?.get(key).orEmpty()
    val invalid = enabled.any { key -> key in listOf("TRACKNUMBER", "DISCNUMBER") && value(key).isNotBlank() &&
        (value(key).toIntOrNull()?.let { it > 0 } != true) }
    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnBackPress = !saving, dismissOnClickOutside = !saving)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(8.dp), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight(),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.bulk_edit_metadata), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.archive_selected_count, ids.size), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(enabled = !saving, onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.cancel_label)) }
                }
                HorizontalDivider()
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.bulk_metadata_hint), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                    if (initial == null || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    listOf("ARTIST", "ALBUM", "ALBUMARTIST", "TRACKNUMBER", "DISCNUMBER", "TITLE").forEach { key ->
                        val label = stringResource(labels.getValue(key))
                        val checked = key in enabled
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked,
                                enabled = !saving && initial != null, role = Role.Checkbox,
                                onValueChange = { enabled = if (it) enabled + key else enabled - key }),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                                    Text(label, style = MaterialTheme.typography.titleMedium)
                                    if (!checked) Text(initial?.get(key)?.ifEmpty { stringResource(R.string.bulk_empty) }
                                        ?: stringResource(R.string.bulk_mixed), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(stringResource(R.string.bulk_change), style = MaterialTheme.typography.labelLarge,
                                    color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                Checkbox(checked, onCheckedChange = null, enabled = !saving && initial != null)
                            }
                            if (checked) OutlinedTextField(value(key), { edits = HashMap(edits).apply { put(key, it) } },
                                Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = !saving, singleLine = true,
                                label = { Text(label) }, placeholder = { Text(stringResource(R.string.bulk_new_value)) },
                                supportingText = { Text(stringResource(R.string.bulk_clear_hint)) },
                                isError = key in listOf("TRACKNUMBER", "DISCNUMBER") && value(key).isNotBlank() && value(key).toIntOrNull()?.let { it > 0 } != true)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    if (invalid) Text(stringResource(R.string.bulk_number_error), color = MaterialTheme.colorScheme.error)
                    if (error) Text(stringResource(R.string.file_tags_action_failed), color = MaterialTheme.colorScheme.error)
                }
                Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.bulk_file_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = !saving && initial != null && enabled.isNotEmpty() && !invalid, onClick = {
                        saving = true; error = false
                        val patch = enabled.associateWith { key -> value(key).trim().takeIf { it.isNotEmpty() }?.let(::listOf).orEmpty() }
                        scope.launch {
                            try { MediaTagRepository.edit(ids, metadata = patch); onDismiss() }
                            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { error = true }
                            finally { saving = false }
                        }
                    }) { Text(stringResource(R.string.bulk_apply)) }
                }
            }
        }
    }
    }
}


@Composable
fun LibrarySelectionBar(count: Int, onClose: () -> Unit, onAll: () -> Unit, onNone: () -> Unit,
                        onMetadata: () -> Unit, onTags: () -> Unit, modifier: Modifier = Modifier,
                        downloads: List<Episode>, onRemove: (List<Episode>) -> Unit,
                        allSelected: Boolean = false, onAbove: (() -> Unit)? = null, onBelow: (() -> Unit)? = null) {
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    @Composable
    fun editActions() {
        SelectionIconAction(androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.baseline_label_24), stringResource(R.string.edit_tags), enabled = count > 0, onClick = onTags)
        SelectionIconAction(Icons.Default.Edit, stringResource(R.string.bulk_edit_metadata), enabled = count > 0, onClick = onMetadata)
    }
    Surface(modifier, color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        BoxWithConstraints {
            val stacked = maxWidth < 360.dp || fontScale >= 1.3f
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    SelectionIconAction(Icons.Default.Close, stringResource(R.string.archive_selection_done), onClick = onClose)
                    Text(stringResource(R.string.archive_selected_count, count), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    SelectionIconAction(Icons.Default.Check, stringResource(if (allSelected) R.string.bulk_select_none else R.string.archive_select_all),
                        onClick = if (allSelected) onNone else onAll)
                    if (!stacked) editActions()
                    SelectionRangeMenu(onNone.takeIf { count > 0 && !allSelected }, onAbove, onBelow, downloads, onRemove)
                }
                if (stacked) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { editActions() }
            }
        }
    }
}

@Composable
internal fun SelectionRangeMenu(onNone: (() -> Unit)?, onAbove: (() -> Unit)?, onBelow: (() -> Unit)?,
                                downloads: List<Episode>, onRemove: (List<Episode>) -> Unit) {
    if (onNone == null && onAbove == null && onBelow == null && downloads.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box {
        SelectionIconAction(Icons.Default.MoreVert, stringResource(R.string.bulk_selection_options), onClick = { expanded = true })
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            listOf(R.string.bulk_select_none to onNone, R.string.archive_select_above to onAbove,
                R.string.archive_select_below to onBelow).forEach { (label, action) ->
                if (action != null) DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                    expanded = false
                    action()
                })
            }
            if (downloads.isNotEmpty()) DropdownMenuItem(
                text = { Text(removeDownloadsLabel(downloads.size), color = MaterialTheme.colorScheme.error) },
                onClick = { expanded = false; onRemove(downloads) })

        }
    }
}
