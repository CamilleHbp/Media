package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.ui.compose.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import ac.mdiq.podcini.ui.compose.ReferenceKey
import ac.mdiq.podcini.ui.compose.collectRealmStateWithLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalListenHeaderVisible = staticCompositionLocalOf<MutableState<Boolean>?> { null }
internal val LocalPlayerInSidePane = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenScreen() {
    val controls = LocalPlayerControls.current
    LaunchedEffect(controls) { controls?.restoreDismissedPlayer() }
    val queue by actQueueFlow.collectAsStateWithLifecycle()
    val items by remember { playlistItemsFlow(LISTENING_QUEUE_ID) }.collectRealmStateWithLifecycle(initialValue = null)
    val player by theatres[actPlayerId].mPlayerFlow.collectAsStateWithLifecycle()
    val current by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val error by player?.playbackErrorFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val currentEntry by player?.currentQueueEntryId?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(0L) }
    val entries by remember { realm.query(ac.mdiq.podcini.storage.model.QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).asFlow() }.collectRealmStateWithLifecycle(initialValue = null)
    val orderedEntries = entries?.list.orEmpty()
    val cursor = orderedEntries.indexOfFirst { it.id == currentEntry }
    var showEarlier by androidx.compose.runtime.saveable.rememberSaveable(queue.sessionGeneration) { mutableStateOf(false) }
    val visibleEntries = if (cursor < 0 || showEarlier) orderedEntries else orderedEntries.drop(cursor + 1)
    val byId = items.orEmpty().associateBy { it.id }
    val visible = visibleEntries.filter { it.episodeId in byId }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val headerVisibility = LocalListenHeaderVisible.current
    val playerInSidePane = LocalPlayerInSidePane.current
    LaunchedEffect(listState, headerVisibility, editing) {
        snapshotFlow { editing || listState.firstVisibleItemIndex == 0 }
            .collect { headerVisibility?.value = it }
    }
    val details = remember { MutableStateFlow<List<Episode>>(emptyList()) }
    LaunchedEffect(ReferenceKey(items)) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            details.value = items.orEmpty()
        }
    }
    BackHandler(editing) { editing = false }
    BackHandler(episodeForInfo != null) { episodeForInfo = null }
    if (save) PlaylistEditorDialog(items = items.orEmpty(), savingQueue = true) { save = false }
    Box(Modifier.fillMaxSize()) {
        Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            ArchiveTopBar(stringResource(R.string.listening_now_playing)) {
                NotificationBell()
                AppSettingsButton()
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.archive_more)) }
                    DropdownMenu(menu, { menu = false }) {
                        if (!items.isNullOrEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.playlist_save_queue)) }, onClick = { menu = false; save = true })
                        if (editing || (items?.size ?: 0) > 1) DropdownMenuItem(text = { Text(stringResource(if (editing) R.string.playlist_done else R.string.playlist_edit_order)) }, onClick = { menu = false; editing = !editing })
                        if (editing || !items.isNullOrEmpty()) HorizontalDivider()
                        DropdownMenuItem(text = { Text(stringResource(R.string.archive_history)) }, onClick = { menu = false; navTo(Facets(QuickAccess.History.name)) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.statistics_label)) }, onClick = { menu = false; navTo(Statistics) })
                    }
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (current == null && !items.isNullOrEmpty()) {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        ListeningPlayerToolbar(onPanel = false)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { ListeningModeControls(onPanel = false) }
                    }
                }
                if (error) Text(stringResource(R.string.listening_unavailable), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                if (queue.undoAvailable) TextButton(onClick = { scope.launch {
                    player?.pause(false)
                    val restored = withContext(Dispatchers.IO) { undoListeningQueue() }
                    if (restored != null) PlaybackStarter(restored).shouldStreamThisTime(null).setStartNow(false).start(0)
                } }, modifier = Modifier.padding(horizontal = 12.dp)) { Text(stringResource(R.string.listening_undo)) }
                if (editing) {
                    if (!playerInSidePane) CurrentItemPlayer(playerId = actPlayerId)
                    TextButton(onClick = { editing = false }) { Text(stringResource(R.string.playlist_done)) }
                    OrderingList(items.orEmpty(), queue)
                } else when {
                    items == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                    items!!.isEmpty() && current == null -> {
                        val count by remember { realm.query(Episode::class).count().asFlow() }.collectAsStateWithLifecycle(initialValue = null)
                        if (count == 0L) {
                            val folder = androidx.activity.compose.rememberLauncherForActivityResult(ac.mdiq.podcini.storage.utils.AddLocalFolder()) { uri ->
                                if (uri != null) runOnIOScope {
                                    try {
                                        ac.mdiq.podcini.sourcing.feed.loadLocalFolder(uri)
                                        withContext(Dispatchers.Main) { openLibrary(ac.mdiq.podcini.storage.model.LibraryDestination("folders")) }
                                    } catch (e: Exception) { ac.mdiq.podcini.utils.UserError.Storage.report("Listen", e) }
                                }
                            }
                            Column(Modifier.verticalScroll(rememberScrollState())) { FirstLibraryActions { folder.launch(null) } }
                        } else if (count != null) ArchiveEmpty(R.string.listening_empty, R.string.listening_empty_hint, R.string.archive_browse_library) { selectPrimary(Library) }
                    }
                    else -> EpisodeLazyColumn(visible.mapNotNull { byId[it.episodeId] }, curQueue = queue, lazyListState = listState, queueEntryIds = visible.map { it.id },
                        headerContent = {
                            if (!playerInSidePane) CurrentItemPlayer(playerId = actPlayerId)
                            if (cursor > 0) TextButton(onClick = { showEarlier = !showEarlier }, modifier = Modifier.padding(horizontal = 12.dp)) {
                                Text(if (showEarlier) stringResource(R.string.browse_hide_earlier) else stringResource(R.string.browse_show_earlier, cursor))
                            }
                        })
                }
            }
        }
        if (episodeForInfo != null) EpisodeScreen(episodeForInfo!!, listFlow = details, allowOpenFeed = true)
    }
}

@Composable
internal fun AppSettingsButton() {
    IconButton(onClick = {
        ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack.apply {
            clear()
            add(ac.mdiq.podcini.ui.screens.prefscreens.PFNav.Portal)
        }
        navTo(Settings)
    }) {
        Icon(ImageVector.vectorResource(R.drawable.ic_settings), stringResource(R.string.archive_settings))
    }
}
