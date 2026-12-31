package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.library.openFolder
import ac.mdiq.podcini.storage.library.mediaParentFolder
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.displayName
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.specs.EnqueueLocation
import ac.mdiq.podcini.storage.specs.Rating
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map

internal enum class EpisodeActionGroup(val label: Int) {
    Listen(R.string.archive_listen), Library(R.string.library), Files(R.string.episode_files_history)
}

@Composable
internal fun EpisodeActionTabs(group: EpisodeActionGroup, onSelect: (EpisodeActionGroup) -> Unit) {
    SecondaryTabRow(selectedTabIndex = group.ordinal) {
        listOf(EpisodeActionGroup.Listen, EpisodeActionGroup.Library).forEach { tab ->
            Tab(selected = tab == group, onClick = { onSelect(tab) }, text = { Text(stringResource(tab.label)) })
        }
    }
}

@Composable
internal fun EpisodeDisclosure(label: Int, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (open) R.string.filter_expanded else R.string.filter_collapsed)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }
        .heightIn(min = 48.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
    }
    if (open) content()
}

@Composable
internal fun EpisodeQueueButton(episode: Episode) {
    val queue by actQueueFlow.collectAsStateWithLifecycle()
    val count by remember(queue.id, episode.id) {
        realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1", queue.id, episode.id).count().asFlow()
    }.collectAsStateWithLifecycle(initialValue = null)
    val queued = (count ?: 0L) > 0L
    var changing by remember(queue.id, episode.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val action = stringResource(if (queued) R.string.remove_from_all_queues else R.string.episode_add_listening_queue)
    TextButton(enabled = count != null && !changing, modifier = Modifier.widthIn(max = 132.dp).semantics {
        contentDescription = action
        selected = queued
    }, onClick = {
        changing = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (queued) removeFromQueue(queue, listOf(episode))
                    else addToQueue(listOf(episode), queue, EnqueueLocation.BACK)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { ac.mdiq.podcini.utils.UserError.Save.report("EpisodeQueue", e) }
            finally { changing = false }
        }
    }) { Text(stringResource(if (queued) R.string.in_queue else R.string.archive_add_queue)) }
}

/** The same entry point for long-press and overflow, with advanced controls disclosed on demand. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpisodeActionSheet(
    episode: Episode,
    onDismiss: () -> Unit,
    onChoosePlaylist: () -> Unit,
    playlist: PlayQueue? = null,
    queueEntryId: Long? = null,
    onDetails: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    groupActions: @Composable ColumnScope.(EpisodeActionGroup) -> Unit,
) {
    var group by rememberSaveable(episode.id) { mutableStateOf(EpisodeActionGroup.Listen) }
    var editTags by remember(episode.id) { mutableStateOf(false) }
    if (editTags) MediaTagsDialog(listOf(episode.id)) { editTags = false }
    val savedEpisode by remember(episode.id) {
        realm.query(Episode::class, "id == $0", episode.id).first().asFlow().map { it.obj }
    }.collectAsStateWithLifecycle(initialValue = episode)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val media = savedEpisode ?: episode
    val fileUrl = media.fileUrl.orEmpty()
    val parentFolder by produceState<Uri?>(null, media.id, fileUrl) {
        value = null
        val episodeId = media.id
        value = withContext(Dispatchers.IO) { mediaParentFolder(context, episodeId, fileUrl) }
    }
    val entries by remember(episode.id) {
        realm.query(QueueEntry::class, "episodeId == $0", episode.id).asFlow().map { it.list }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val playlists by remember {
        queuesFlow.map { it.list.filter { q -> q.id != LISTENING_QUEUE_ID && q.id != 0L && !q.smart } }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val memberships = playlists.filter { q -> entries.any { it.queueId == q.id } }
    val currentPlaylist = memberships.firstOrNull { it.id == playlist?.id }
    var chooseRemoval by rememberSaveable(episode.id) { mutableStateOf(false) }
    fun remove(playlist: PlayQueue) {
        runOnIOScope { removeFromQueue(playlist, listOf(episode)) }
        onDismiss()
    }
    if (chooseRemoval) {
        AlertDialog(
            onDismissRequest = { chooseRemoval = false },
            title = { Text(stringResource(R.string.playlist_remove)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    memberships.forEach { target ->
                        EpisodeActionRow(target.displayName, R.drawable.ic_playlist_remove) { remove(target) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { chooseRemoval = false }) { Text(stringResource(R.string.cancel_label)) } },
        )
        return
    }
    val favourite = (savedEpisode ?: episode).rating >= Rating.GOOD.code
    val inLater = entries.any { it.queueId == 0L }
    val listeningEntryId = queueEntryId.takeIf { playlist?.id == LISTENING_QUEUE_ID }
    val inListeningQueue = listeningEntryId != null || entries.any { it.queueId == LISTENING_QUEUE_ID }
    val lightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 560.dp,
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = { WindowInsets.safeDrawing },
        properties = ModalBottomSheetProperties(isAppearanceLightStatusBars = lightSurface, isAppearanceLightNavigationBars = lightSurface),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                ArchiveArtwork(episode, Modifier.size(48.dp))
                Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(episode.title ?: stringResource(R.string.archive_no_title), style = MaterialTheme.typography.titleMedium,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    val source = if (media.libraryKind == "music") media.artist.ifBlank { media.albumArtist } else episode.feed?.title ?: episode.parentTitle
                    if (!source.isNullOrBlank()) Text(source, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            }
            if (media.libraryKind == "music") {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                    if (onRemoveDownload != null) EpisodeActionRow(stringResource(R.string.delete_episode_label),
                        R.drawable.ic_delete, destructive = true, onClick = onRemoveDownload)
                    EpisodeActionRow(stringResource(R.string.tags_label), R.drawable.ic_tag, opensChoices = true) { editTags = true }
                    EpisodeActionRow(stringResource(if (favourite) R.string.episode_unfavourite else R.string.episode_favourite),
                        R.drawable.ic_star, active = favourite) {
                        toggleMusicFavourite(media)
                        onDismiss()
                    }
                    EpisodeActionRow(stringResource(R.string.music_append_queue), R.drawable.ic_playlist_play) {
                        runOnIOScope { addToQueue(listOf(media), actQueueFlow.value, EnqueueLocation.BACK) }
                        onDismiss()
                    }
                    EpisodeActionRow(stringResource(R.string.playlist_add), R.drawable.outline_playlist_add_24,
                        opensChoices = true, onClick = onChoosePlaylist)
                }
                return@Column
            }
            EpisodeActionTabs(group) { group = it }
            key(group) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                    when (group) {
                        EpisodeActionGroup.Listen -> {
                            if (onDetails != null) EpisodeActionRow(stringResource(R.string.archive_episode_details), R.drawable.ic_info,
                                onClick = onDetails)
                            if (onRemoveDownload != null) EpisodeActionRow(stringResource(R.string.delete_episode_label),
                                R.drawable.ic_delete, destructive = true, onClick = onRemoveDownload)
                            EpisodeActionRow(stringResource(if (inLater) R.string.context_remove_later else R.string.browse_save_later),
                                R.drawable.baseline_watch_later_24, active = inLater) {
                                runOnIOScope {
                                    val later = realm.query(PlayQueue::class, "id == 0").first().find()
                                        ?: upsert(PlayQueue().apply { id = 0; name = "Listen later"; removeWhenFinished = true }) {}
                                    if (inLater) removeFromQueue(later, listOf(episode))
                                    else addToQueue(listOf(episode), later, EnqueueLocation.BACK)
                                }
                                onDismiss()
                            }
                            EpisodeActionRow(
                                stringResource(if (inListeningQueue) R.string.remove_from_all_queues else R.string.episode_add_listening_queue),
                                if (inListeningQueue) R.drawable.ic_playlist_remove else R.drawable.ic_playlist_play,
                            ) {
                                runOnIOScope {
                                    if (listeningEntryId != null) removeQueueEntry(listeningEntryId)
                                    else if (inListeningQueue) removeFromQueue(actQueueFlow.value, listOf(episode))
                                    else addToQueue(listOf(episode), actQueueFlow.value, EnqueueLocation.BACK)
                                }
                                onDismiss()
                            }
                        }
                        EpisodeActionGroup.Library -> {
                            EpisodeActionRow(stringResource(if (favourite) R.string.episode_unfavourite else R.string.episode_favourite), R.drawable.ic_star, active = favourite) {
                                runOnIOScope { upsert(savedEpisode ?: episode) { it.setRating(if (favourite) Rating.UNRATED else Rating.SUPER) } }
                                onDismiss()
                            }
                            EpisodeActionRow(stringResource(R.string.playlist_add), R.drawable.outline_playlist_add_24, opensChoices = true, onClick = onChoosePlaylist)
                            if (memberships.isNotEmpty()) {
                                val target = currentPlaylist ?: memberships.singleOrNull()
                                EpisodeActionRow(
                                    if (target != null) stringResource(R.string.playlist_remove_named, target.displayName) else stringResource(R.string.playlist_remove_choose),
                                    R.drawable.ic_playlist_remove, opensChoices = target == null,
                                ) {
                                    if (target != null) remove(target) else chooseRemoval = true
                                }
                            }
                            EpisodeActionRow(stringResource(R.string.tags_label), R.drawable.ic_tag, opensChoices = true) { editTags = true }
                            groupActions(group)
                            EpisodeDisclosure(R.string.episode_files_history) {
                                parentFolder?.let { folder ->
                                    EpisodeActionRow(stringResource(R.string.folders_open), R.drawable.ic_folder) {
                                        scope.launch {
                                            val error = openFolder(context, folder)
                                            if (error == null) onDismiss() else Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                                groupActions(EpisodeActionGroup.Files)
                            }
                        }
                        EpisodeActionGroup.Files -> Unit
                    }
                    if (group == EpisodeActionGroup.Listen) groupActions(group)
                }
            }
        }
    }
}

@Composable
internal fun EpisodeActionRow(
    label: String,
    @DrawableRes icon: Int,
    enabled: Boolean = true,
    active: Boolean = false,
    opensChoices: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) { if (active) selected = true }
        .heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Icon(ImageVector.vectorResource(icon), null, Modifier.size(24.dp),
            tint = if (destructive) MaterialTheme.colorScheme.error else if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            color = if (!enabled) MaterialTheme.colorScheme.onSurfaceVariant else if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if (active && !enabled) Icon(ImageVector.vectorResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        if (opensChoices) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
