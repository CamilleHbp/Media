package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.sourcing.download.EpisodeAdrDLManager
import ac.mdiq.podcini.ui.actions.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.storage.database.playableLocations
import ac.mdiq.podcini.ui.actions.playbackType
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.library.displayRow
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.isPlaybackFinished
import ac.mdiq.podcini.storage.model.playedPercentage
import ac.mdiq.podcini.utils.formatDateTimeFlex
import ac.mdiq.podcini.storage.specs.EnqueueLocation
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.storage.utils.durationStringAdapt
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.screens.*
import ac.mdiq.podcini.utils.NetworkUtils.imageLoader
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

@Composable
internal fun LibraryDrawerButton() {
    val drawer = LocalDrawerController.current ?: return
    IconButton(onClick = drawer::open) {
        Icon(androidx.compose.material.icons.Icons.Filled.Menu, stringResource(R.string.ui_open_drawer))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveTopBar(title: String, back: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { if (back) IconButton(onClick = { navBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.archive_back)) } else LibraryDrawerButton() },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

@Composable
fun ArchiveEmpty(
    @StringRes title: Int,
    @StringRes message: Int,
    @StringRes action: Int? = null,
    @DrawableRes icon: Int? = null,
    onAction: () -> Unit = {}
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.Start) {
            if (icon != null) {
                Icon(
                    imageVector = ImageVector.vectorResource(icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(24.dp))
            }
            Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(message), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) {
                Spacer(Modifier.height(24.dp))
                Button(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(action)) }
            }
        }
    }
}

@Composable
fun ArchiveArtwork(episode: Episode?, modifier: Modifier = Modifier, finished: Boolean = false) {
    PodcastArtwork(episode?.imageLocation(), modifier, finished)
}

@Composable
fun ArchiveEpisodeRow(
    episode: Episode, button: ActionButton, playing: Boolean, current: Boolean,
    selected: Boolean, selecting: Boolean, isExternal: Boolean,
    statusMode: StatusRowMode, showActions: Boolean,
    downloadProgress: Int?, onOpen: () -> Unit, onSelect: () -> Unit,
    onAction: (suspend (Episode) -> Unit)?,
    downloadQueued: Boolean = false,
    showHighlights: Boolean = false,
    fileManagementAllowed: Boolean = true,
    playlist: ac.mdiq.podcini.storage.model.PlayQueue? = null,
    completionPercent: Int = appPrefsFlow!!.value.completionPercent,
    showSource: Boolean = true,
    rowData: ac.mdiq.podcini.storage.library.EpisodeRow? = null
) {
    PagedEpisodeRow(rowData ?: episode.displayRow(), { episode }, { button }, playing, current, selected, selecting,
        isExternal, statusMode, showActions, downloadProgress, onOpen, onSelect, onAction,
        downloadQueued, showHighlights, fileManagementAllowed, playlist, completionPercent, showSource)
}

@Composable
fun PagedEpisodeRow(
    row: ac.mdiq.podcini.storage.library.EpisodeRow, resolveEpisode: () -> Episode, resolveButton: () -> ActionButton, playing: Boolean, current: Boolean,
    selected: Boolean, selecting: Boolean, isExternal: Boolean,
    statusMode: StatusRowMode, showActions: Boolean,
    downloadProgress: Int?, onOpen: () -> Unit, onSelect: () -> Unit,
    onAction: (suspend (Episode) -> Unit)?,
    downloadQueued: Boolean = false,
    showHighlights: Boolean = false,
    fileManagementAllowed: Boolean = true,
    playlist: ac.mdiq.podcini.storage.model.PlayQueue? = null,
    completionPercent: Int = appPrefsFlow!!.value.completionPercent,
    showSource: Boolean = true,
    unused: Unit = Unit,
    queueEntryId: Long? = null,
) {
    val episode by lazy(resolveEpisode)
    val button by lazy(resolveButton)
    var expanded by remember(row.id) { mutableStateOf(false) }
    var rate by remember(row.id) { mutableStateOf(false) }
    var organize by remember(row.id) { mutableStateOf(false) }
    var schedule by remember(row.id) { mutableStateOf(false) }
    val extraActions = remember(row.id) { lazy { buildList {
        add(AddComment()); add(Shelve()); add(AddTodo())
        if (!row.music) add(SetPlaybackState())
        add(SetDueDate()); add(Timer())
    } } }
    if (extraActions.isInitialized()) extraActions.value.forEach { it.ActionOptions() }
    if (rate) ChooseRatingDialog(listOf(episode)) { rate = false }
    if (organize || schedule) CommonPopupCard(onDismiss = { organize = false; schedule = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(stringResource(if (schedule) R.string.archive_schedule else R.string.archive_organize), style = MaterialTheme.typography.titleLarge)
            extraActions.value.filter { if (schedule) it is SetPlaybackState || it is SetDueDate || it is Timer else it is AddComment || it is Shelve || it is AddTodo }.forEach { action ->
                EpisodeAction.onEpisode = episode
                if (action.enabled()) EpisodeActionRow(action.title, action.iconRes) { organize = false; schedule = false; action.performAction(episode) }
            }
        }
    }
    var confirmRemoval by remember(row.id) { mutableStateOf(false) }
    var downloadDetails by remember(row.id) { mutableStateOf(false) }
    if (downloadDetails || confirmRemoval) DownloadedEpisodeDialog(episode, confirmImmediately = confirmRemoval,
        onDismiss = { downloadDetails = false; confirmRemoval = false }, onRemove = {
        confirmRemoval = false
        downloadDetails = false
        runOnIOScope { deleteMedia(episode) }
    })
    var locations by remember(row.id) { mutableStateOf(false) }
    if (locations) MediaLocationsDialog(episode) { locations = false }
    var chooseQueue by remember(row.id) { mutableStateOf(false) }
    val title = row.title.ifBlank { stringResource(R.string.archive_no_title) }
    val primaryLabel = stringResource(
        if (row.music) if (playing) R.string.music_pause_track else R.string.music_play_track
        else if (playing) R.string.archive_pause_episode else R.string.archive_play_episode, title)
    val largeText = LocalConfiguration.current.fontScale >= 1.3f
    val finished = !row.music && row.finished(completionPercent)
    val surface = when { selected -> MaterialTheme.colorScheme.secondaryContainer; current -> MaterialTheme.colorScheme.primaryContainer; finished -> MaterialTheme.colorScheme.surfaceContainerLow; else -> MaterialTheme.colorScheme.surface }
    val downloading = downloadQueued || downloadProgress != null
    val local = row.local
    // RSS/local rows need no asynchronous discovery. Keep their geometry stable on first composition.
    val providerType = row.providerType
    val knownDownloadable = when {
        local || row.downloadUrl.isNullOrBlank() -> false
        providerType != null -> ac.mdiq.podcini.sourcing.typeClientMap[providerType]?.attributes?.supportDownload != false
        ac.mdiq.podcini.sourcing.sourceClients.isEmpty() -> true
        else -> null
    }
    val downloadable = if (knownDownloadable != null) knownDownloadable else {
        val discovered by produceState<Boolean?>(null, row.id, row.downloadUrl) {
            value = ac.mdiq.podcini.storage.library.ProviderCapabilities.downloadable(row, resolveEpisode)
        }
        discovered
    }
    val fileAction = episodeDownloadAction(local, !row.fileUrl.isNullOrBlank() && (row.downloaded || local), downloading,
        !row.downloadUrl.isNullOrBlank(), downloadable == true)
    if (chooseQueue) PlaylistPickerDialog(listOf(episode)) { chooseQueue = false }
    if (expanded) EpisodeActionSheet(episode, playlist = playlist, queueEntryId = queueEntryId, onDismiss = { expanded = false }, onChoosePlaylist = { expanded = false; chooseQueue = true },
        onRemoveDownload = if (fileManagementAllowed && fileAction == EpisodeDownloadAction.REMOVE_DOWNLOAD) {
            { expanded = false; confirmRemoval = true }
        } else null,
        onDetails = { expanded = false; onOpen() }) { group ->
        when (group) {
            EpisodeActionGroup.Listen -> {
                episode.playbackType(single = true)?.let { type ->
                    EpisodeActionRow(stringResource(R.string.play_only_item), R.drawable.ic_play_24dp) {
                        expanded = false
                        ActionButton(episode, typeInit = type).onClick()
                    }
                }
                if (!isExternal) EpisodeActionRow(stringResource(R.string.archive_play_next), R.drawable.ic_playlist_play) {
                    expanded = false
                    runOnIOScope { addToQueue(listOf(episode), actQueueFlow.value, EnqueueLocation.AFTER_CURRENTLY_PLAYING) }
                }
            }
            EpisodeActionGroup.Library -> {
                if (!isExternal) {
                    EpisodeActionRow(stringResource(R.string.set_rating_label), R.drawable.ic_star) { expanded = false; rate = true }
                    EpisodeActionRow(stringResource(R.string.archive_organize), R.drawable.baseline_label_24) { expanded = false; organize = true }
                    if (!row.music) EpisodeActionRow(stringResource(if (finished) R.string.context_mark_unplayed else R.string.archive_mark_played), R.drawable.ic_mark_played) {
                        expanded = false
                        runOnIOScope { upsert(episode) { it.setPlayState(if (finished) EpisodeState.UNPLAYED else EpisodeState.PLAYED, resetPosition = finished) } }
                    }
                    EpisodeActionRow(stringResource(R.string.archive_schedule), R.drawable.baseline_watch_later_24) { expanded = false; schedule = true }
                    EpisodeActionRow(stringResource(R.string.archive_select), R.drawable.ic_check) { expanded = false; onSelect() }
                }
            }
            EpisodeActionGroup.Files -> {
                val downloadType = when (fileAction) {
                    EpisodeDownloadAction.CANCEL -> ButtonTypes.CANCEL
                    EpisodeDownloadAction.REMOVE_DOWNLOAD, EpisodeDownloadAction.DELETE_LOCAL_FILE -> ButtonTypes.DELETE
                    EpisodeDownloadAction.DOWNLOAD -> ButtonTypes.DOWNLOAD
                    null -> null
                }
                if (fileManagementAllowed && downloadType != null) EpisodeActionRow(stringResource(when (downloadType) {
                    ButtonTypes.CANCEL -> R.string.archive_cancel_download
                    ButtonTypes.DELETE -> if (local) R.string.archive_delete_local else R.string.delete_episode_label
                    else -> R.string.download_label
                }), when (downloadType) {
                    ButtonTypes.CANCEL -> R.drawable.ic_cancel
                    ButtonTypes.DELETE -> R.drawable.ic_delete
                    else -> R.drawable.ic_download
                }, destructive = downloadType == ButtonTypes.DELETE) {
                    expanded = false
                    button.item = episode
                    button.typeToCancel = ButtonTypes.DOWNLOAD
                    button.type = downloadType
                    button.onClick()
                }
                EpisodeActionRow(stringResource(R.string.media_available_from), R.drawable.ic_info) { expanded = false; locations = true }
            }
        }
    }
    fun play() {
        if (playing) {
            theatres.filter { it.mPlayerFlow.value?.curMediaFlow?.value?.id == episode.id }.forEach { it.mPlayerFlow.value?.pause(false) }
            return
        }
        if (current) {
            theatres.firstNotNullOfOrNull { theatre ->
                theatre.mPlayerFlow.value?.takeIf { it.curMediaFlow.value?.id == episode.id && it.isPaused }
            }?.let { player ->
                player.play()
                return
            }
        }
        val action = episode.playbackType(button.preferSingle)
        if (row.music && action == null) {
            ac.mdiq.podcini.utils.UserError.Playback.report("MusicBrowser",
                ac.mdiq.podcini.utils.localizedString(R.string.music_track_unavailable))
            return
        }
        button.item = episode
        button.type = action ?: ButtonTypes.TTS_NOW
        button.onClick(onAction)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(surface)
        .combinedClickable(
            role = Role.Button,
            onClickLabel = if (selecting) stringResource(R.string.archive_select) else if (showActions) primaryLabel else stringResource(R.string.archive_episode_details),
            onClick = { if (selecting || !showActions) onOpen() else play() },
            onLongClickLabel = if (isExternal) stringResource(R.string.archive_episode_actions, title)
            else stringResource(if (selecting) R.string.ux_selection_range else R.string.archive_select),
            onLongClick = { if (!isExternal) onSelect() else expanded = true })) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (row.music) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) Checkbox(checked = selected, onCheckedChange = { onOpen() })
            else PodcastArtwork(row.image, Modifier.size(if (row.music) 56.dp else if (largeText) 56.dp else 72.dp), finished = finished && !row.music)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text(title, color = if (finished && !row.music) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, maxLines = if (largeText) 5 else 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                if (showSource) Text(row.source.ifBlank { stringResource(R.string.archive_no_source) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (row.music) {
                    val duration = durationStringAdapt(row.duration)
                    val summary = if (current) stringResource(if (playing) R.string.archive_playing else R.string.archive_paused) + " · " + duration else duration
                    Text(summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val state = buildList {
                        if (current) add(stringResource(if (playing) R.string.archive_playing else R.string.archive_paused))
                        if (downloadQueued) add(stringResource(R.string.download_queue_waiting))
                        if (finished) add(stringResource(R.string.playback_finished))
                        if (row.downloaded) add(stringResource(R.string.archive_downloaded))
                    }.joinToString(" · ")
                    val time = durationStringAdapt((row.duration - row.position).coerceAtLeast(0))
                    Text(listOf(time, state).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    EpisodePlaybackHistory(row)
                }
                if (showHighlights) {
                    val reasons = buildList {
                        if (row.rating >= Rating.GOOD.code) add(stringResource(R.string.archive_liked))
                        if (row.comment.isNotBlank()) add(stringResource(R.string.archive_has_notes))
                        if (row.hasMarks) add(stringResource(R.string.archive_has_bookmarks))
                        if (row.hasClips) add(stringResource(R.string.archive_has_clips))
                    }
                    Text(reasons.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (statusMode == StatusRowMode.Comment && row.comment.isNotBlank()) Text(row.comment, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (statusMode == StatusRowMode.Tags && row.tags.isNotEmpty()) {
                    var tagEditor by remember { mutableStateOf(false) }
                    if (tagEditor) MediaTagsDialog(listOf(row.id)) { tagEditor = false }
                    CompactTagList(row.tags, onTagClick = { if (selecting) onOpen() else tagEditor = true }, onShowAll = { if (selecting) onOpen() else tagEditor = true })
                }
                if (downloadProgress != null) LinearProgressIndicator(progress = { downloadProgress.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            if (!selecting && showActions) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fileManagementAllowed && downloadable == null && fileAction == null && !local) Spacer(Modifier.size(48.dp))
                if (fileManagementAllowed && fileAction != null && !local) {
                    val saved = fileAction == EpisodeDownloadAction.REMOVE_DOWNLOAD
                    val cancel = fileAction == EpisodeDownloadAction.CANCEL
                    val label = stringResource(when {
                        saved -> R.string.episode_download_saved
                        cancel && downloadQueued -> R.string.download_queue_cancel_waiting
                        cancel -> R.string.episode_download_cancel
                        else -> R.string.episode_download_start
                    }, title)
                    FilledTonalIconButton(
                        onClick = {
                            if (saved) downloadDetails = true
                            else {
                                button.item = episode
                                button.typeToCancel = ButtonTypes.DOWNLOAD
                                button.type = if (cancel) ButtonTypes.CANCEL else ButtonTypes.DOWNLOAD
                                button.onClick()
                            }
                        },
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (saved) downloadSavedColor else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (saved) downloadOnSavedColor else MaterialTheme.colorScheme.onSurfaceVariant)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (cancel && !downloadQueued) {
                                if (downloadProgress != null) CircularProgressIndicator(
                                    progress = { downloadProgress.coerceIn(0, 100) / 100f }, modifier = Modifier.size(36.dp), strokeWidth = 2.dp)
                                else CircularProgressIndicator(modifier = Modifier.size(36.dp), strokeWidth = 2.dp)
                            }
                            val icon = when {
                                saved -> R.drawable.ic_downloaded
                                downloadQueued -> R.drawable.baseline_watch_later_24
                                cancel -> R.drawable.ic_cancel
                                else -> R.drawable.ic_download
                            }
                            Icon(episodeRowPainter(icon), label, Modifier.size(24.dp))
                        }
                    }
                }
            }
            if (row.music && !selecting) {
                MusicFavouriteButton(row.rating >= Rating.GOOD.code) { toggleMusicFavourite(episode) }
                var add by remember(row.id) { mutableStateOf(false) }
                var tags by remember(row.id) { mutableStateOf(false) }
                var editDetails by rememberSaveable(row.id) { mutableStateOf(false) }
                if (tags) MediaTagsDialog(listOf(row.id)) { tags = false }
                if (editDetails) SongDetailsEditor(episode) { editDetails = false }
                Box {
                    IconButton(onClick = { add = true }) {
                        Icon(Icons.Default.MoreVert, stringResource(R.string.music_organize_track, title))
                    }
                    DropdownMenu(add, { add = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.music_append_queue)) }, onClick = {
                            add = false
                            runOnIOScope { addToQueue(listOf(episode), actQueueFlow.value, EnqueueLocation.BACK) }
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.playlist_add)) }, onClick = { add = false; chooseQueue = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.tags_label)) }, onClick = { add = false; tags = true })
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.music_edit_track)) },
                            leadingIcon = { Icon(Icons.Default.Edit, null) },
                            onClick = { add = false; editDetails = true },
                        )
                    }
                }
            } else if (!selecting) IconButton(onClick = { expanded = true }) {
                Icon(episodeRowPainter(0), stringResource(R.string.archive_episode_actions, title))
            }
        }
        if (row.duration > 0 && (current || (!row.music && row.playedPosition > 0))) LinearProgressIndicator(
            progress = { ((if (current) row.position else row.playedPosition).toFloat() / row.duration).coerceIn(0f, 1f) },
            color = if (finished) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().height(2.dp))
    }
}


@Composable
private fun EpisodePlaybackHistory(row: ac.mdiq.podcini.storage.library.EpisodeRow) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        row.playedPercentage?.let { percent -> Text(stringResource(R.string.playback_percent_played, percent),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (row.lastPlayedTime > 0) Text(stringResource(R.string.playback_last_played_on, formatDateTimeFlex(row.lastPlayedTime)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EpisodePlaybackHistory(episode: Episode, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        episode.playedPercentage?.let { percent ->
            Text(stringResource(R.string.playback_percent_played, percent), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (episode.lastPlayedTime > 0L) Text(
            stringResource(R.string.playback_last_played_on, formatDateTimeFlex(episode.lastPlayedTime)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ArchiveFilterChips(filter: ac.mdiq.podcini.storage.specs.EpisodeFilter, onRemove: (String) -> Unit, onClear: () -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(filter.propertySet.size) { index ->
            val key = filter.propertySet.elementAt(index)
            val group = ac.mdiq.podcini.storage.specs.EpisodeFilter.EpisodesFilterGroup.entries.firstOrNull { it.properties.any { property -> property.filterId == key } }
            val property = group?.properties?.firstOrNull { it.filterId == key }
            val label = when {
                key.startsWith("tags ") -> stringResource(R.string.filter_tag_summary, tagLabel(key.removePrefix("tags ")))
                key.startsWith("text ") -> stringResource(R.string.filter_text_summary, filter.extractText())
                group == ac.mdiq.podcini.storage.specs.EpisodeFilter.EpisodesFilterGroup.TITLE_TEXT && property != null -> stringResource(R.string.filter_title_summary, stringResource(property.displayName), filter.titleText)
                group == ac.mdiq.podcini.storage.specs.EpisodeFilter.EpisodesFilterGroup.DURATION && property != null -> stringResource(R.string.filter_range_summary,
                    stringResource(when (key) { "lower" -> R.string.filter_below; "middle" -> R.string.filter_between; else -> R.string.filter_above }),
                    (filter.durationFloor / 1000).toString(), if (filter.durationCeiling == Int.MAX_VALUE) stringResource(R.string.filter_unlimited) else (filter.durationCeiling / 1000).toString())
                group != null && property != null -> stringResource(group.nameRes) + ": " + stringResource(property.displayName)
                else -> key.substringAfter(' ', key)
            }
            InputChip(selected = true, onClick = { onRemove(key) }, label = { Text(label) },
                trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.archive_remove_filter, label), Modifier.size(18.dp)) })
        }
        item { TextButton(onClick = onClear) { Text(stringResource(R.string.archive_clear_filters)) } }
    }
}
