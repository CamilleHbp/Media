package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditSongDetailsButton(onClick: () -> Unit) {
    val label = stringResource(R.string.music_edit_track)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick) { Icon(Icons.Default.Edit, label) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongDetailsEditor(song: Episode, onDismiss: () -> Unit) {
    val originalTitle = rememberSaveable(song.id) { song.title.orEmpty() }
    val originalArtist = rememberSaveable(song.id) { song.artist }
    val originalAlbum = rememberSaveable(song.id) { song.album }
    var title by rememberSaveable(song.id) { mutableStateOf(originalTitle) }
    var artist by rememberSaveable(song.id) { mutableStateOf(originalArtist) }
    var album by rememberSaveable(song.id) { mutableStateOf(originalAlbum) }
    var saving by remember(song.id) { mutableStateOf(false) }
    var saveFailed by rememberSaveable(song.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val patch = buildMap {
        if (title.trim() != originalTitle.trim()) put("TITLE", listOf(title.trim()))
        if (artist.trim() != originalArtist.trim()) put("ARTIST", listOf(artist.trim()).filter(String::isNotEmpty))
        if (album.trim() != originalAlbum.trim()) put("ALBUM", listOf(album.trim()).filter(String::isNotEmpty))
    }
    val canSave = !saving && (title.isNotBlank() || "TITLE" !in patch) && patch.isNotEmpty()
    val saveLabel = stringResource(R.string.save)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !saving,
            dismissOnClickOutside = !saving,
        ),
    ) {
        Box(
            Modifier.fillMaxWidth().safeDrawingPadding().imePadding().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(enabled = !saving, onClick = onDismiss) {
                            Icon(Icons.Default.Close, stringResource(R.string.cancel_label))
                        }
                        Text(
                            stringResource(R.string.music_edit_track),
                            Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                        )
                        TooltipBox(
                            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                            tooltip = { PlainTooltip { Text(saveLabel) } },
                            state = rememberTooltipState(),
                        ) {
                            FilledTonalIconButton(enabled = canSave, onClick = {
                                saving = true
                                saveFailed = false
                                scope.launch {
                                    try {
                                        MediaTagRepository.edit(listOf(song.id), metadata = patch)
                                        onDismiss()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        saveFailed = true
                                    } finally {
                                        saving = false
                                    }
                                }
                            }) { Icon(Icons.Default.Check, saveLabel) }
                        }
                    }
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                            .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val titleMissing = title.isBlank() && "TITLE" in patch
                        OutlinedTextField(
                            title, { title = it }, Modifier.fillMaxWidth(), enabled = !saving, singleLine = true,
                            label = { Text(stringResource(R.string.bulk_title)) },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                            isError = titleMissing,
                            supportingText = if (titleMissing) {
                                { Text(stringResource(R.string.music_track_title_required)) }
                            } else null,
                        )
                        OutlinedTextField(
                            artist, { artist = it }, Modifier.fillMaxWidth(), enabled = !saving, singleLine = true,
                            label = { Text(stringResource(R.string.bulk_artist)) },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                        )
                        OutlinedTextField(
                            album, { album = it }, Modifier.fillMaxWidth(), enabled = !saving, singleLine = true,
                            label = { Text(stringResource(R.string.bulk_album)) },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        )
                        if (saveFailed) Text(
                            stringResource(R.string.music_track_save_failed),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
