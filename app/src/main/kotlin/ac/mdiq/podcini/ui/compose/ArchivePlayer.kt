package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.model.Episode
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.*
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.utils.durationStringAdapt
import ac.mdiq.podcini.ui.screens.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
internal fun playbackPosition(player: MediaPlayerBase?): Int {
    val media by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    var position by remember(player) { mutableIntStateOf(player?.curMediaFlow?.value?.position ?: 0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(player, owner, media?.id) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                position = if (player?.castPlayer?.currentMediaItem?.mediaId == media?.id.toString()) player?.displayPosition()?.coerceAtLeast(0) ?: 0 else media?.position ?: 0
                delay(500)
            }
        }
    }
    return position
}

internal fun startArchivePlayback(episode: Episode, player: MediaPlayerBase?, playerId: Int) {
    if (player?.playbackErrorFlow?.value == true) forcePlaybackReset = true
    PlaybackStarter(episode).start(playerId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArchivePlayerChoices() {
    val count by activeTheatresCount.collectAsStateWithLifecycle()
    if (count != 2) return
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        (0..1).forEach { id ->
            val player by theatres[id].mPlayerFlow.collectAsStateWithLifecycle()
            val episode by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
            val status by player?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
            SegmentedButton(selected = actPlayerId == id, onClick = { actPlayerId = id }, shape = SegmentedButtonDefaults.itemShape(id, 2), icon = {}) {
                Column {
                    Text(stringResource(R.string.archive_player_number, id + 1), style = MaterialTheme.typography.labelLarge)
                    Text(episode?.title ?: stringResource(R.string.archive_choose_episode), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(if (episode == null) R.string.archive_player_empty else if (status == PlayerStatusSimple.PLAYING) R.string.archive_playing else R.string.archive_paused), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun ArchiveSeekBar(playerId: Int, onPanel: Boolean = false, positionOverride: IntState? = null) {
    val player by theatres[playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val episode by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val loading by player?.loadingFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val position = positionOverride?.intValue ?: playbackPosition(player)
    var seeking by remember(episode?.id) { mutableStateOf(false) }
    var target by remember { mutableFloatStateOf(0f) }
    val duration = episode?.duration?.coerceAtLeast(0) ?: 0
    val label = stringResource(R.string.archive_position)
    val shownPosition = (if (seeking) target.toInt() else position).coerceAtLeast(0)
    val time = durationStringAdapt(shownPosition)
    val total = durationStringAdapt(duration)
    val spokenTime = if (duration > 0) stringResource(R.string.player_time_of_total, time, total) else time
    Column(Modifier.fillMaxWidth()) {
        Slider(value = shownPosition.coerceAtMost(duration).toFloat(),
            onValueChange = { seeking = true; target = it }, valueRange = 0f..duration.coerceAtLeast(1).toFloat(), enabled = player != null && episode != null && !loading && duration > 0,
            onValueChangeFinished = { player?.seekTo(target.toInt()); seeking = false },
            colors = SliderDefaults.colors(
                thumbColor = if (onPanel) playbackControlColor else MaterialTheme.colorScheme.secondary,
                activeTrackColor = if (onPanel) playbackControlColor else MaterialTheme.colorScheme.secondary,
                inactiveTrackColor = if (onPanel) onPlaybackPanelColor.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainerHighest),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; stateDescription = spokenTime })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(time, style = MaterialTheme.typography.labelMedium, color = if (onPanel) onPlaybackPanelColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant)
            if (duration > 0) Text(total, style = MaterialTheme.typography.labelMedium, color = if (onPanel) onPlaybackPanelColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ArchivePlayerTools(vm: AVPlayerVM) {
    val context = LocalContext.current
    val player by theatres[vm.playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val episode by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val status by player?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
    val playing = status == PlayerStatusSimple.PLAYING
    val loading by player?.loadingFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val failed by player?.playbackErrorFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var speed by remember { mutableStateOf(false) }
    var sleep by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    var bookmarkAt by remember(episode?.id) { mutableStateOf<Long?>(null) }
    var editBookmarkNote by remember(episode?.id) { mutableStateOf(false) }
    var bookmarkNote by remember(episode?.id, episode?.comment) { mutableStateOf(TextFieldValue(episode?.comment.orEmpty())) }
    if (editBookmarkNote) CommentEditingDialog(textState = bookmarkNote, autoSave = false, onTextChange = { bookmarkNote = it }, onDismiss = { editBookmarkNote = false }, onSave = {
        episode?.let { item -> runOnIOScope { upsert(item) { it.addComment(bookmarkNote.text, addition = false) } } }
        editBookmarkNote = false
    })
    val sleepRemaining by produceState(0L) {
        while (isActive) { value = SleepManager.sleepManager?.timeLeft ?: 0; delay(1000) }
    }
    val recordingStart by player?.clipStartFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    if (speed) PlaybackSpeedFullDialog(vm.playerId, indexDefault = 0, maxSpeed = 3f, onDismiss = { speed = false })
    if (sleep) SleepTimerDialog { sleep = false }
    if (volume) VolumeDialog(vm) { volume = false }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(stringResource(R.string.archive_buffering), style = MaterialTheme.typography.bodySmall) }
        if (failed) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.archive_playback_failed), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { episode?.let { startArchivePlayback(it, player, vm.playerId) } }) { Text(stringResource(R.string.archive_retry)) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PlayerUtility(Modifier.weight(1f), stringResource(R.string.archive_speed), enabled = player != null,
                onClick = { speed = true }, value = String.format(java.util.Locale.getDefault(), "%.1f×", vm.curPlaybackSpeed))
            PlayerUtility(Modifier.weight(1f), if (sleepRemaining > 0) durationStringAdapt(sleepRemaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) else stringResource(R.string.player_sleep),
                icon = R.drawable.ic_sleep, onClick = { sleep = true })
            PlayerUtility(Modifier.weight(1f), stringResource(R.string.player_bookmark), icon = R.drawable.archive_bookmark,
                enabled = episode != null && player != null, saved = bookmarkAt != null, onClick = {
                    val item = episode ?: return@PlayerUtility
                    val mark = (player?.getPosition() ?: item.position).coerceAtLeast(0).toLong()
                    val alreadySaved = mark in item.marks
                    scope.launch {
                        upsert(item) { if (mark !in it.marks) it.marks.add(mark) }
                        bookmarkAt = mark
                        val result = snackbar.showSnackbar(context.getString(R.string.archive_bookmark_saved, durationStringAdapt(mark.toInt())), if (alreadySaved) null else context.getString(R.string.archive_undo))
                        if (!alreadySaved && result == SnackbarResult.ActionPerformed) { upsert(item) { it.marks.remove(mark) }; bookmarkAt = null }
                    }
                })
            Box {
                IconButton(enabled = player != null, onClick = { more = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.archive_more)) }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    Text(stringResource(R.string.archive_current_speed, (player?.getPlaybackSpeed() ?: 1f).toString()), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                    if (playing && recordingStart == null) DropdownMenuItem(text = { Text(stringResource(R.string.archive_record_clip)) }, onClick = { more = false; player?.let { active -> val start = active.getPosition().toLong(); active.clipStartFlow.value = start; active.recordClip(start) } })
                    DropdownMenuItem(text = { Text(stringResource(R.string.volume_adaptation)) }, enabled = player != null, onClick = { more = false; volume = true })
                    if (fallbackSpeed > 0.1f && player?.isSpeedForward != true) DropdownMenuItem(text = { Text(if (player?.isFallbackSpeed == true) stringResource(R.string.archive_normal_speed) else stringResource(R.string.archive_alternate_speed, fallbackSpeed.toString())) }, onClick = { more = false; player?.toggleFallbackSpeed(fallbackSpeed) })
                    if (speedforwardSpeed > 0.1f && player?.isFallbackSpeed != true) DropdownMenuItem(text = { Text(if (player?.isSpeedForward == true) stringResource(R.string.archive_normal_speed) else stringResource(R.string.archive_fast_speed, speedforwardSpeed.toString())) }, onClick = { more = false; player?.speedForward(speedforwardSpeed) })
                    if (skipforwardSpeed > 0.1f && player?.isFallbackSpeed != true && player?.isSpeedForward != true && skipforwardSpeed != speedforwardSpeed) DropdownMenuItem(text = { Text(stringResource(R.string.archive_skip_speed, skipforwardSpeed.toString())) }, onClick = { more = false; player?.speedForward(skipforwardSpeed) })
                }
            }
        }
        if (bookmarkAt != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.archive_bookmark_saved, durationStringAdapt(bookmarkAt!!.toInt())), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { editBookmarkNote = true }) { Text(stringResource(R.string.archive_add_note)) }
        }
        if (recordingStart != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { player?.cancelClipRecording() }) { Text(stringResource(R.string.cancel_label)) }
            TextButton(onClick = { player?.let { active -> val start = recordingStart ?: return@let; val end = active.getPosition().toLong(); if (end > start) active.recordClip(start, end); active.clipStartFlow.value = null } }) { Text(stringResource(R.string.archive_finish_recording)) }
        }
        SnackbarHost(snackbar)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveExpandedPlayer(vm: AVPlayerVM, onDetails: () -> Unit, singleColumn: Boolean = false, onLyrics: () -> Unit, video: (@Composable () -> Unit)? = null, previewTab: Int = -1, onPreviewTabChange: ((Int) -> Unit)? = null) {
    val player by theatres[vm.playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val episode by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    var editingSongId by rememberSaveable(vm.playerId) { mutableStateOf<Long?>(null) }
    val editingSong = remember(editingSongId) { editingSongId?.let { episodeById(it) } }
    if (editingSong != null) SongDetailsEditor(editingSong) { editingSongId = null }
    val item = episode
    if (item == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            ArchivePlayerChoices()
            ArchiveEmpty(R.string.archive_choose_episode, R.string.archive_choose_episode_body, R.string.archive_listen) { selectPrimary(Listen); psState = PSState.PartiallyExpanded }
        }
        return
    }
    val queue by actQueueFlow.collectAsStateWithLifecycle()
    val queuedEntries by remember(queue.id) { realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", queue.id).asFlow().map { change -> change.list.toList() } }.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentEntry by player?.currentQueueEntryId?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(0L) }
    val nextEntryId = ac.mdiq.podcini.storage.model.nextListeningId(queuedEntries.map { it.id }, currentEntry, queue.repeatQueue)
    val nextEntry = queuedEntries.firstOrNull { it.id == nextEntryId }
    val next = nextEntry?.let { episodeById(it.episodeId) }
    var localTab by rememberSaveable(vm.playerId, item.id) { mutableIntStateOf(if (item.libraryKind == "music") 1 else 0) }
    val tab = previewTab.takeIf { it in 0..1 } ?: localTab
    val selectTab: (Int) -> Unit = { localTab = it; onPreviewTabChange?.invoke(it) }
    val openQueue = { selectPrimary(Listen); psState = PSState.PartiallyExpanded }
    BoxWithConstraints(Modifier.widthIn(max = 960.dp).fillMaxSize().navigationBarsPadding()) {
        val wide = maxWidth >= 840.dp && !singleColumn || maxWidth >= 600.dp && maxHeight < 600.dp
        val panelHeight = maxHeight * 0.52f
        val playback: @Composable () -> Unit = {
            CurrentItemPlayer(playerId = vm.playerId, mediaContent = video, onOpenPlayer = null, readingLayout = true)
            Column(Modifier.padding(horizontal = 12.dp)) { ArchivePlayerTools(vm) }
        }
        Column(Modifier.fillMaxSize()) {
            if (item.libraryKind == "music" && video == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    MusicPlayerContent(item, vm.playerId, onLyrics, openQueue, embedded = singleColumn,
                        onEditSong = { editingSongId = it })
                }
                return@Column
            } else if (wide) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { playback() }
                    Column(Modifier.weight(1f).fillMaxHeight()) { PlayerReadingPreview(item, player, tab, selectTab, onDetails, onLyrics) }
                }
            } else {
                Column(Modifier.fillMaxWidth().heightIn(max = panelHeight).verticalScroll(rememberScrollState())) { playback() }
                Column(Modifier.weight(1f).fillMaxWidth()) { PlayerReadingPreview(item, player, tab, selectTab, onDetails, onLyrics) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.listening_queue), onClick = openQueue)
                .heightIn(min = 72.dp).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (next != null) ArchiveArtwork(next, Modifier.size(48.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.archive_up_next), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(next?.title ?: stringResource(R.string.archive_queue_finished), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val source = next?.artist?.takeIf { it.isNotBlank() } ?: next?.feed?.title?.takeIf { it.isNotBlank() } ?: next?.parentTitle?.takeIf { it.isNotBlank() }
                    if (source != null) Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(ImageVector.vectorResource(R.drawable.ic_playlist_play), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun PlayerUtility(modifier: Modifier, label: String, icon: Int? = null, value: String? = null,
                          enabled: Boolean = true, saved: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(4.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (saved) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (saved) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (icon != null) Icon(ImageVector.vectorResource(icon), null, Modifier.size(20.dp))
            if (value != null) Text(value, style = MaterialTheme.typography.labelLarge)
            Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}
