package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EnqueueLocation
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.compose.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ac.mdiq.podcini.ui.compose.ReferenceKey
import ac.mdiq.podcini.ui.compose.collectRealmStateWithLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(id: Long) {
    if (id == LISTENING_QUEUE_ID) { ListenScreen(); return }
    if (id == -1L) { UnifiedLibraryScreen(); return }
    val playlist by remember(id) { realm.query(PlayQueue::class, "id == $0", id).asFlow().map { it.list.firstOrNull() } }.collectAsStateWithLifecycle(initialValue = null)
    val loadedItems by remember(id) { playlistItemsFlow(id) }.collectRealmStateWithLifecycle<List<Episode>?>(initialValue = null)
    val items = loadedItems.orEmpty()
    val scope = rememberCoroutineScope()
    val snackbar = remember(id) { SnackbarHostState() }
    var adding by remember(id) { mutableStateOf(false) }
    val addedMessage = stringResource(R.string.playlist_queue_added)

    var menu by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var ordering by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val details = remember { MutableStateFlow<List<Episode>>(emptyList()) }
    LaunchedEffect(ReferenceKey(items)) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            details.value = items
        }
    }
    BackHandler(ordering) { ordering = false }
    BackHandler(episodeForInfo != null) { episodeForInfo = null }
    val favouriteTracks = id == ac.mdiq.podcini.storage.database.FAVOURITE_TRACKS_ID
    val favouritePodcasts = id == ac.mdiq.podcini.storage.database.FAVOURITE_PODCASTS_ID
    if (edit && playlist != null) PlaylistEditorDialog(existing = playlist) { edit = false }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text(stringResource(R.string.playlist_delete)) }, text = { Text(stringResource(R.string.playlist_delete_hint)) },
        confirmButton = { TextButton(onClick = {
            runOnIOScope { realm.write {
                query(Feed::class, "queueId == $0", id).find().forEach { it.queue = query(PlayQueue::class, "id == 0").first().find() }
                delete(query(QueueEntry::class, "queueId == $0", id).find())
                query(PlayQueue::class, "id == $0", id).first().find()?.let { delete(it) }
            } }; deleting = false; navBack()
        }) { Text(stringResource(R.string.playlist_delete)) } }, dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel_label)) } })
    Box(Modifier.fillMaxSize()) {
        Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), snackbarHost = { SnackbarHost(snackbar) }, topBar = {
            ArchiveTopBar(playlist?.displayName ?: stringResource(R.string.library_playlists), back = true) {
                if (playlist?.smart == false && (ordering || items.size > 1)) {
                    if (ordering) TextButton(onClick = { ordering = false }) { Text(stringResource(R.string.playlist_done)) }
                    else IconButton(onClick = { ordering = true }) {
                        Icon(painterResource(R.drawable.ic_drag_darktheme),
                            stringResource(R.string.playlist_edit_order), Modifier.size(18.dp, 24.dp))
                    }
                }
                if (!favouriteTracks && !favouritePodcasts) Box {
                    IconButton(enabled = playlist != null, onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.archive_more)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.playlist_edit)) }, onClick = { menu = false; edit = true })

                        if (id != 0L) HorizontalDivider()
                        if (id != 0L) DropdownMenuItem(text = { Text(stringResource(R.string.playlist_delete), color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; deleting = true })
                    }
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (loadedItems == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (ordering) {
                    playlist?.let { OrderingList(items, it) }
                } else if (items.isEmpty()) {
                    if (!playlist?.folderRootId.isNullOrBlank()) ArchiveEmpty(R.string.playlist_empty, R.string.folder_playlist_hint,
                        R.string.folders_manage) { openLibrary(ac.mdiq.podcini.storage.model.LibraryDestination("folderManage")) }
                    else if (favouritePodcasts) ArchiveEmpty(R.string.podcast_favourites_playlist, R.string.podcast_favourites_hint,
                        R.string.library_podcasts) { selectPrimary(Podcasts, resetToRoot = true) }
                    else if (favouriteTracks) ArchiveEmpty(R.string.music_favourite_tracks, R.string.music_favourite_hint,
                        R.string.browse_tracks) { selectPrimary(Music, resetToRoot = true) }
                    else if (playlist?.smart == true) ArchiveEmpty(R.string.playlist_no_rule_matches, R.string.playlist_change_rules_hint,
                        R.string.playlist_edit) { edit = true }
                    else ArchiveEmpty(R.string.playlist_empty, R.string.playlist_add_items_hint, R.string.archive_browse_library) { selectPrimary(Library) }
                } else {
                    EpisodeLazyColumn(items, curQueue = playlist, headerContent = {
                        Column(Modifier.fillMaxWidth()) {
                            Text(pluralStringResource(R.plurals.browse_media_count, items.size, items.size),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(onClick = {
                                    val first = items.firstOrNull()
                                    if (first != null) playLibraryItem(first) { prepareListPlayback(items, first, playlist = playlist, appendWholeList = true) }
                                }) { Text(stringResource(R.string.playlist_play)) }
                                PlayRandom(items, playlist?.displayName.orEmpty(), id)
                                TextButton(enabled = !adding, onClick = {
                                    adding = true
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) { addToQueue(items, actQueueFlow.value, EnqueueLocation.BACK) }
                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (e: Exception) {
                                            ac.mdiq.podcini.utils.UserError.Save.report("Playlist", e)
                                            return@launch
                                        } finally { adding = false }
                                        snackbar.currentSnackbarData?.dismiss()
                                        snackbar.showSnackbar(addedMessage)
                                    }
                                }) { Text(stringResource(R.string.archive_add_queue)) }
                            }
                            playlist?.takeIf { it.smart }?.let {
                                Text(playlistRuleSummary(it), style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                            }
                        }
                    })
                }
            }
        }
        if (episodeForInfo != null) EpisodeScreen(episodeForInfo!!, listFlow = details, allowOpenFeed = true)
    }
}

fun playLibraryItem(item: Episode, before: (suspend (Episode) -> Unit)? = null) {
    ActionButton(item, typeInit = ButtonTypes.PLAY).onClick(before)
}

@Composable
fun OrderingList(items: List<Episode>, playlist: PlayQueue) {
    val entries by remember(playlist.id) {
        realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", playlist.id).asFlow()
            .map { change -> change.list.map { it.id to it.episodeId } }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val titles = remember(ReferenceKey(items)) { items.associate { it.id to it.title.orEmpty() } }
    val state = rememberLazyListState()
    val handles = remember { mutableMapOf<Long, Rect>() }
    var layout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var dragged by remember { mutableStateOf<Long?>(null) }
    var menuEntry by remember { mutableStateOf<Long?>(null) }
    var pointerY by remember { mutableFloatStateOf(0f) }
    var preview by remember { mutableStateOf<List<Long>?>(null) }
    val savedOrder = remember(entries) { entries.map { it.first } }
    val latestOrder by rememberUpdatedState(savedOrder)
    val indices = remember(savedOrder) { savedOrder.withIndex().associate { it.value to it.index } }
    val byEntry = remember(entries) { entries.toMap() }
    fun move(id: Long, target: Long) {
        if (target != id) runOnIOScope { movePlaylistEntry(playlist.id, id, target) }
    }
    LaunchedEffect(dragged) {
        val id = dragged ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val info = state.layoutInfo
            if (pointerY < info.viewportStartOffset + 48) state.scrollBy(-14f)
            if (pointerY > info.viewportEndOffset - 48) state.scrollBy(14f)
            val nearest = info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2f - pointerY) }?.key as? Long
            val order = preview ?: continue
            if (nearest != null && nearest != id && nearest in order && id in order) {
                preview = order.toMutableList().apply { val to = indexOf(nearest); remove(id); add(to, id) }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().onGloballyPositioned { layout = it }.pointerInput(playlist.id) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            val point = layout?.localToWindow(down.position) ?: return@awaitEachGesture
            val id = handles.entries.firstOrNull { it.value.contains(point) }?.key ?: return@awaitEachGesture
            val initial = latestOrder
            down.consume()
            try {
                while (true) {
                    val change = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (!change.pressed) {
                        if (dragged == null) menuEntry = id
                        val to = preview?.indexOf(id) ?: -1
                        initial.getOrNull(to)?.let { move(id, it) }
                        change.consume()
                        break
                    }
                    pointerY = change.position.y
                    if (dragged == null && kotlin.math.abs(pointerY - down.position.y) > viewConfiguration.touchSlop) {
                        preview = initial
                        dragged = id
                    }
                    change.consume()
                }
            } finally { dragged = null; preview = null }
        }
    }, state = state) {
        items(preview ?: savedOrder, key = { it }) { id ->
            val index = indices[id] ?: return@items
            val title = titles[byEntry[id]].orEmpty()
            val up = stringResource(R.string.playlist_move_up, title)
            val down = stringResource(R.string.playlist_move_down, title)
            DisposableEffect(id) { onDispose { handles.remove(id) } }
            Surface(color = if (dragged == id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { menuEntry = id }, modifier = Modifier.onGloballyPositioned { handles[id] = it.boundsInWindow() }
                            .semantics { customActions = listOfNotNull(
                                savedOrder.getOrNull(index - 1)?.let { CustomAccessibilityAction(up) { move(id, it); true } },
                                savedOrder.getOrNull(index + 1)?.let { CustomAccessibilityAction(down) { move(id, it); true } })
                            }) {
                            Icon(painterResource(R.drawable.ic_drag_darktheme), stringResource(R.string.browse_drag_item, title), Modifier.size(18.dp, 24.dp))
                        }
                        DropdownMenu(menuEntry == id, { menuEntry = null }) {
                            savedOrder.getOrNull(index - 1)?.let { DropdownMenuItem(text = { Text(up) }, onClick = { menuEntry = null; move(id, it) }) }
                            savedOrder.getOrNull(index + 1)?.let { DropdownMenuItem(text = { Text(down) }, onClick = { menuEntry = null; move(id, it) }) }
                        }
                    }
                    Text(title, Modifier.weight(1f).padding(8.dp), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { runOnIOScope { removeQueueEntry(id) } }) {
                        Icon(Icons.Default.Close, stringResource(R.string.playlist_remove_item, title))
                    }
                }
            }
        }
    }
}
