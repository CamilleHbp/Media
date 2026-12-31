package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.storage.library.episodeIdAt
import ac.mdiq.podcini.storage.library.displayRow
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.compose.collectAsLazyPagingItems
import ac.mdiq.podcini.storage.library.EpisodeSnapshotPagingSource
import ac.mdiq.podcini.storage.database.appPrefsFlow

import ac.mdiq.podcini.storage.database.prepareListPlayback
import ac.mdiq.podcini.storage.database.LISTENING_QUEUE_ID
import ac.mdiq.podcini.storage.model.displayName
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem

import ac.mdiq.podcini.R
import ac.mdiq.podcini.sourcing.download.DownloadStatus
import ac.mdiq.podcini.sourcing.download.Downloader.Companion.downloadStatesFlow
import ac.mdiq.podcini.sourcing.download.EpisodeAdrDLManager
import ac.mdiq.podcini.utils.NetworkUtils.mobileAllowEpisodeDownload
import ac.mdiq.podcini.utils.NetworkUtils.networkMonitor
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.playback.PlayerStatusSimple
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.shared.nowInMillis
import ac.mdiq.podcini.sourcing.clientByEpisode
import ac.mdiq.podcini.storage.database.addRemoteToMiscSyndicate
import ac.mdiq.podcini.storage.database.addToAssQueue
import ac.mdiq.podcini.storage.database.addToQueue
import ac.mdiq.podcini.storage.database.deleteEpisodesWarnLocalRepeat
import ac.mdiq.podcini.storage.database.deleteMedia
import ac.mdiq.podcini.storage.database.episodeById
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.smartRemoveFromQueues
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.specs.MediaType
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.storage.utils.durationStringFull
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.actions.EpisodeAction
import ac.mdiq.podcini.ui.actions.NoAction
import ac.mdiq.podcini.ui.actions.SwipeActions
import ac.mdiq.podcini.ui.screens.FeedDetails
import ac.mdiq.podcini.ui.screens.FeedScreenMode
import ac.mdiq.podcini.ui.screens.handleBackSubScreens
import ac.mdiq.podcini.ui.screens.navTo
import ac.mdiq.podcini.utils.EventFlow
import ac.mdiq.podcini.utils.FlowEvent
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.NetworkUtils.imageLoader
import ac.mdiq.podcini.utils.formatDateTimeFlex
import ac.mdiq.podcini.utils.formatLargeInteger
import ac.mdiq.podcini.utils.formatShortFileSize
import ac.mdiq.podcini.utils.stripDateTimeLines
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "EpisodesVM"

var showSwipeActionsDialog by mutableStateOf(false)

@Composable
fun EpisodeListInfoBar(
    episodes: List<Episode>,
    infoText: String,
    swipeActions: SwipeActions? = null,
    showRandom: Boolean = true
) {
    if (episodes.isEmpty()) return

    InforBar(swipeActions) {
        Text(infoText, style = MaterialTheme.typography.bodyMedium)
        if (showRandom) {
            Spacer(Modifier.weight(0.1f))
            PlayRandom(episodes)
        }
    }
}

@Composable
fun InforBar(swipeActions: SwipeActions?, content: @Composable (RowScope.()->Unit)) {
    Row {
        if (swipeActions != null) {
            Icon(imageVector = ImageVector.vectorResource(swipeActions.left.iconRes), tint = buttonColor, contentDescription = stringResource(R.string.ui_left_action), modifier = Modifier.width(24.dp).height(24.dp).clickable { showSwipeActionsDialog = true })
            Icon(imageVector = ImageVector.vectorResource(R.drawable.baseline_arrow_left_alt_24), tint = textColor, contentDescription = stringResource(R.string.ui_left), modifier = Modifier.width(24.dp).height(24.dp))
        }
        Spacer(modifier = Modifier.weight(1f))
        content()
        Spacer(modifier = Modifier.weight(1f))
        if (swipeActions != null) {
            Icon(imageVector = ImageVector.vectorResource(R.drawable.baseline_arrow_right_alt_24), tint = textColor, contentDescription = stringResource(R.string.ui_right), modifier = Modifier.width(24.dp).height(24.dp))
            Icon(imageVector = ImageVector.vectorResource(swipeActions.right.iconRes), tint = buttonColor, contentDescription = stringResource(R.string.ui_right_action), modifier = Modifier.width(24.dp).height(24.dp).clickable { showSwipeActionsDialog = true })
        }
    }
}

enum class LayoutMode(val code: Int) {
    Normal(0), WideImage(1), FeedTitle(2);
}

enum class StatusRowMode {
    Normal, Comment, Tags, Todos;
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun EpisodeLazyColumn(episodes: List<Episode>, feed: Feed? = null, isExternal: Boolean = false, curQueue: PlayQueue? = null,
                      lazyListState: LazyListState = rememberLazyListState(), scrollToOnStart: Int = -1,
                      layoutMode: Int = LayoutMode.Normal.code,
                      showCoverImage: Boolean = true, forceFeedImage: Boolean = false, showSource: Boolean = true,
                      statusRowMode: StatusRowMode = StatusRowMode.Normal,
                      swipeActions: SwipeActions? = null,
                      refreshCB: (()->Unit)? = null, selectModeCB: ((Boolean)->Unit)? = null,
                      showActionButtons: Boolean = true, preferSingleAction: Boolean = false, showHighlights: Boolean = false,
                      actionButtonType: ButtonTypes? = null, preparePlayback: (suspend (Episode) -> Unit)? = null,
                      playbackOrigin: String? = null, fileManagementAllowed: Boolean = true,
                      librarySelection: Boolean = false, selectionScope: Any? = null,
                      selectionRequest: Int = 0, showSelectionControl: Boolean = true, onSelectionRequestHandled: () -> Unit = {},
                      queueEntryIds: List<Long>? = null,
                      trailingListPadding: androidx.compose.ui.unit.Dp = 0.dp,
                      headerContent: (@Composable () -> Unit)? = null, onFirstPage: (() -> Unit)? = null) {

    val pageFlow = remember(ReferenceKey(episodes)) {
        Pager(PagingConfig(pageSize = 50, initialLoadSize = 100, prefetchDistance = 25,
            maxSize = 300, enablePlaceholders = true)) { EpisodeSnapshotPagingSource(realm, episodes) }.flow
    }
    val pagedRows = pageFlow.collectAsLazyPagingItems()
    androidx.activity.compose.ReportDrawnWhen { pagedRows.loadState.refresh is androidx.paging.LoadState.NotLoading }
    LaunchedEffect(pagedRows.loadState.refresh, onFirstPage) {
        if (pagedRows.loadState.refresh is androidx.paging.LoadState.NotLoading) {
            androidx.compose.runtime.withFrameNanos { }
            onFirstPage?.invoke()
        }
    }
    var selectionHeight by remember { mutableStateOf(56.dp) }
    val selectionDensity = androidx.compose.ui.platform.LocalDensity.current
    var selectMode by remember(selectionScope) { mutableStateOf(false) }
    val selected = remember(selectionScope) { EpisodeSelection() }
    val scope = rememberCoroutineScope()
    var longPressIndex by remember(selectionScope) { mutableIntStateOf(-1) }
    val context by rememberUpdatedState(LocalContext.current)
    val activeQueue by actQueueFlow.collectAsStateWithLifecycle()
    val listPrefs by appPrefsFlow!!.collectAsStateWithLifecycle()
    
    
    val localTime = remember { nowInMillis() }


    var leftSwipeCB: ((Episode)->Unit)? = null
    var rightSwipeCB: ((Episode)->Unit)? = null
    val leftActionState = remember { mutableStateOf<EpisodeAction>(NoAction()) }
    val rightActionState = remember { mutableStateOf<EpisodeAction>(NoAction()) }
    if (swipeActions != null) {
        leftActionState.value = swipeActions.left
        rightActionState.value = swipeActions.right
        leftSwipeCB = {
            if (leftActionState.value is NoAction) showSwipeActionsDialog = true
            else leftActionState.value.performAction(it)
        }
        rightSwipeCB = {
            if (rightActionState.value is NoAction) showSwipeActionsDialog = true
            else rightActionState.value.performAction(it)
        }
        if (showSwipeActionsDialog) swipeActions.SwipeActionsSettingDialog(onDismiss = { showSwipeActionsDialog = false })
    }

    var showChooseRatingDialog by remember { mutableStateOf(false) }
    var showAddCommentDialog by remember { mutableStateOf(false) }
    var metadataIds by remember { mutableStateOf<List<Long>?>(null) }
    var selectionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    LaunchedEffect(selectionRequest) {
        if (selectionRequest > 0) {
            if (!selectMode) {
                selectionJob?.cancel()
                selected.clear(); longPressIndex = -1; selectMode = true; selectModeCB?.invoke(true)
            }
            onSelectionRequestHandled()
        }
    }
    DisposableEffect(selectionScope) { onDispose { selectionJob?.cancel() } }
    BackHandler(enabled = selectMode) { selectionJob?.cancel(); selected.clear(); selectMode = false; selectModeCB?.invoke(false) }
    var showEditTagsDialog by remember { mutableStateOf(false) }
    var showIgnoreDialog by remember { mutableStateOf(false) }
    var futureState by remember { mutableStateOf(EpisodeState.UNSPECIFIED) }
    var showPlayStateDialog by remember { mutableStateOf(false) }
    var showPutToQueueDialog by remember { mutableStateOf(false) }
    var showShelveDialog by remember { mutableStateOf(false) }
    var showMulticastDialog by remember { mutableStateOf(false) }
    var showEraseDialog by remember { mutableStateOf(false) }
    val clientEpisodes = remember { mutableListOf<Episode>() }
    var showAddEpisodesDialog by remember { mutableStateOf(false) }

    @Composable
    fun OpenDialogs() {
        if (showAddEpisodesDialog) ConfirmAddToFeed(onDismiss = { showAddEpisodesDialog = false }) { toFeed->
            val existing = toFeed.episodes
            for (episode in clientEpisodes) {
                if (existing.firstOrNull { it.identifyingValue == episode.identifyingValue } != null) continue
                Logd(TAG) { "addToFeed adding new episode: ${episode.title}" }
                episode.id = getEntityId()
                episode.feedId = toFeed.id
                upsertBlk(episode) {}
            }
            EventFlow.postStickyEvent(FlowEvent.FeedUpdatingEvent(false))
        }
        if (showChooseRatingDialog) ChooseRatingDialog(selected) { showChooseRatingDialog = false }
        if (showAddCommentDialog) {
            var editCommentText by remember { mutableStateOf(TextFieldValue("") ) }
            CommentEditingDialog(textState = editCommentText, autoSave = false, onTextChange = { editCommentText = it }, onDismiss = { showAddCommentDialog = false },
                onSave = { val items = selected.frozen(); runOnIOScope { ac.mdiq.podcini.storage.database.updateEpisodeBatches(items, { it.addComment(editCommentText.text) }) } })
        }
        metadataIds?.let { ids -> BulkMetadataDialog(ids) { metadataIds = null } }
        if (showEditTagsDialog) MediaTagsDialog(selected.ids().toList()) { showEditTagsDialog = false }
        if (showPlayStateDialog) PlayStateDialog(selected, onDismiss = { showPlayStateDialog = false }, futureCB = { futureState = it }, ignoreCB = { showIgnoreDialog = true })
        if (showPutToQueueDialog) PutToQueueDialog(selected) { showPutToQueueDialog = false }
        if (showShelveDialog) ShelveDialog(selected) { showShelveDialog = false }
        if (showMulticastDialog) MulticastDialog(selected) { showMulticastDialog = false }

        if (showEraseDialog && feed != null) EraseEpisodesDialog(selected, feed, onDismiss = { showEraseDialog = false })
        if (showIgnoreDialog) IgnoreEpisodesDialog(selected, onDismiss = { showIgnoreDialog = false })
        if (futureState in listOf(EpisodeState.AGAIN, EpisodeState.FOREVER, EpisodeState.LATER)) FutureStateDialog(selected, futureState, onDismiss = { futureState = EpisodeState.UNSPECIFIED })
    }

    OpenDialogs()

    DisposableEffect(episodeForInfo?.id) {
        if (episodeForInfo != null) handleBackSubScreens.add(TAG)
        else handleBackSubScreens.remove(TAG)
        onDispose { handleBackSubScreens.remove(TAG) }
    }
    BackHandler(enabled = handleBackSubScreens.contains(TAG)) {
        Logd(TAG) { "BackHandler" }
        episodeForInfo = null
    }

    var refreshing by remember { mutableStateOf(false)}
    PullToRefreshBox(modifier = Modifier.fillMaxSize(), isRefreshing = refreshing, indicator = {}, onRefresh = {
        refreshing = true
        refreshCB?.invoke()
        refreshing = false
    }) {
//        val rowHeightPx = with(LocalDensity.current) { 56.dp.toPx() }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                Logd(TAG) { "LifecycleEventObserver: $event" }
                when (event) {
                    Lifecycle.Event.ON_START -> {}
                    Lifecycle.Event.ON_STOP -> {}
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        LaunchedEffect(episodes.size, scrollToOnStart) {
            val lifecycleState = lifecycleOwner.lifecycle.currentState
            Logd(TAG) { "LaunchedEffect(scrollToOnStart) ${episodes.size} $scrollToOnStart ${lazyListState.firstVisibleItemIndex} $lifecycleState" }
            if (episodes.size > 5 && lifecycleState >= Lifecycle.State.RESUMED && scrollToOnStart >= 0) lazyListState.scrollToItem(scrollToOnStart)
        }

        val useFeedImage = remember(feed?.useEpisodeImage) { feed?.useFeedImage() == true }

        val titleMaxLines = if (layoutMode == LayoutMode.Normal.code) { if (statusRowMode == StatusRowMode.Comment) 1 else 2 } else 3
//        val density = LocalDensity.current
        val imageWidth = if (layoutMode == LayoutMode.WideImage.code) 150.dp else 56.dp
        val imageHeight = if (layoutMode == LayoutMode.WideImage.code) 100.dp else 56.dp

        val downloadQueue by ac.mdiq.podcini.sourcing.download.DownloadQueue.entries.collectAsStateWithLifecycle()
        val downloadsById = remember(downloadQueue) { downloadQueue.associateBy { it.id } }
        val downloadsByUrl = remember(downloadQueue) { downloadQueue.associateBy { it.url } }
        val player0 by theatres[0].mPlayerFlow.collectAsStateWithLifecycle()
        val player1 by theatres[1].mPlayerFlow.collectAsStateWithLifecycle()
        val statusSimple0 by player0?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
        val statusSimple1 by player1?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
        val curMedia0 by player0?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
        val curMedia1 by player1?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }

        val currentEntry by player0?.currentQueueEntryId?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(0L) }
        //        Logd(TAG) { "outside of LazyColumn" }
        CompositionLocalProvider(LocalEpisodeRowPainters provides rememberEpisodeRowPainters()) {
        LazyColumn(state = lazyListState, modifier = Modifier.fillMaxSize().padding(top = if (selectMode) selectionHeight else 0.dp).padding(start = 8.dp, end = 8.dp + trailingListPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (headerContent != null) item(key = "library-header", contentType = "header") { headerContent() }
            if (librarySelection && showSelectionControl && !selectMode && episodes.isNotEmpty()) item(key = "select-media") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SelectionIconAction(Icons.Default.Check, stringResource(R.string.bulk_select_items), onClick = {
                        selected.clear(); longPressIndex = -1; selectMode = true; selectModeCB?.invoke(true)
                    })
                }
            }
            items(count = episodes.size, key = { queueEntryIds?.getOrNull(it) ?: episodes.episodeIdAt(it) }, contentType = { "episode" }) { index ->
                val id = episodes.episodeIdAt(index)
                val loaded = (if (index < pagedRows.itemCount) pagedRows[index] else null)?.takeIf { it.id == id }
                var previous by remember(id) { mutableStateOf<ac.mdiq.podcini.storage.library.EpisodeRow?>(null) }
                if (loaded != null && previous != loaded) androidx.compose.runtime.SideEffect { previous = loaded }
                val row = loaded ?: previous
                if (row == null) {
                    Spacer(Modifier.fillMaxWidth().height(100.dp))
                    return@items
                }
                val entryId = queueEntryIds?.getOrNull(index)
                val active = when (row.id) { curMedia0?.id -> curMedia0; curMedia1?.id -> curMedia1; else -> null }
                val episode by lazy { active ?: episodes[index] }
                val download = downloadsById[row.id] ?: downloadsByUrl[row.downloadUrl]
                val actionButton = remember(row.id, entryId, preferSingleAction, actionButtonType) {
                    lazy { ActionButton(episode, feed = feed, preferSingle = preferSingleAction,
                        typeInit = actionButtonType?.takeUnless { it == ButtonTypes.NULL } ?: ButtonTypes.PLAY).apply { queueEntryId = entryId } }
                }
                val isSelected = selectMode && selected.containsId(row.id)
                fun toggleSelected(e: Episode) {
                    selectionJob?.cancel()
                    if (!selected.containsId(e.id)) selected.add(e, episodes, index)
                    else selected.deselect(e.id)
                    longPressIndex = index
                }

                EpisodeSwipeRow(enabled = swipeActions != null && !selectMode, onSwipe = { right ->
                    if (right) rightSwipeCB?.invoke(episode) else leftSwipeCB?.invoke(episode)
                }) {
                    PagedEpisodeRow(
                        row = active?.displayRow()?.copy(rating = row.rating) ?: row, resolveEpisode = { episode }, resolveButton = { actionButton.value }, fileManagementAllowed = fileManagementAllowed, playlist = curQueue,
                        completionPercent = listPrefs.completionPercent, queueEntryId = entryId,
                        playing = (entryId == null || entryId == currentEntry) && ((curMedia0?.id == row.id && statusSimple0 == PlayerStatusSimple.PLAYING) || (curMedia1?.id == row.id && statusSimple1 == PlayerStatusSimple.PLAYING)),
                        current = (entryId == null || entryId == currentEntry) && (curMedia0?.id == row.id || curMedia1?.id == row.id),
                        selected = isSelected, selecting = selectMode, isExternal = isExternal,
                        statusMode = statusRowMode, showActions = showActionButtons, showHighlights = showHighlights, showSource = showSource,
                        downloadProgress = download?.progress,
                        downloadQueued = download?.let { it.progress == null } == true,
                        onOpen = { if (selectMode) toggleSelected(episode) else episodeForInfo = episode },
                        onSelect = {
                            selectionJob?.cancel()
                            if (selectMode && longPressIndex >= 0 && longPressIndex != index) {
                                val start = minOf(longPressIndex, index)
                                val end = maxOf(longPressIndex, index) + 1
                                selectionJob = scope.launch { selected.selectRange(episodes, start, end) }
                            } else {
                                if (!selected.containsId(row.id)) selected.add(episode, episodes, index)
                                longPressIndex = index
                            }
                            selectMode = true
                            selectModeCB?.invoke(true)
                        },
                        onAction = { item ->
                            if (preparePlayback != null) preparePlayback(item)
                            else prepareListPlayback(episodes, item, playbackOrigin, curQueue)
                        }
                    )
                }
            }
        }
        }
        val anchor = longPressIndex.takeIf { it in episodes.indices }
        fun selectRange(start: Int, end: Int) {
            selectionJob?.cancel()
            selectionJob = scope.launch { selected.selectRange(episodes, start, end) }
        }
        val above: (() -> Unit)? = anchor?.let { { selectRange(0, it + 1) } }
        val below: (() -> Unit)? = anchor?.let { { selectRange(it, episodes.size) } }
        var pendingRemoval by remember(selectionScope) { mutableStateOf<List<Episode>>(emptyList()) }
        val files = if (selectMode && fileManagementAllowed && !isExternal && selected.isNotEmpty()) {
            key(selectionScope, selected.revision) {
                val snapshot = remember { selected.frozen() }
                val available by produceState(initialValue = emptyList<Episode>()) {
                    val ids = withContext(Dispatchers.Default) { snapshot.ids().toList() }
                    realm.query(Episode::class, "id IN $0 AND fileUrl != nil AND fileUrl != ''", ids)
                        .asFlow(listOf("fileUrl", "feedId", "downloadUrl")).collect { change ->
                            value = withContext(Dispatchers.Default) { change.list.toList() }
                        }
                }
                available
            }
        } else emptyList()
        val downloads = remember(files) { files.filter { it.isRemovableDownload() } }
        if (pendingRemoval.isNotEmpty()) RemoveDownloadsDialog(pendingRemoval.size,
            onDismiss = { pendingRemoval = emptyList() },
            onConfirm = {
                val confirmed = pendingRemoval
                pendingRemoval = emptyList()
                selectionJob?.cancel()
                selected.clear()
                selectMode = false
                selectModeCB?.invoke(false)
                runOnIOScope {
                    for (snapshot in confirmed) {
                        val current = episodeById(snapshot.id) ?: continue
                        if (current.fileUrl == snapshot.fileUrl && current.isRemovableDownload()) deleteMedia(current)
                    }
                }
            })
        if (selectMode && librarySelection) {
            LibrarySelectionBar(selected.size,
                onClose = { selectionJob?.cancel(); selected.clear(); selectMode = false; selectModeCB?.invoke(false) },
                onAll = { selectionJob?.cancel(); selectionJob = scope.launch { selected.selectRange(episodes, 0, episodes.size) } },
                onNone = { selectionJob?.cancel(); selected.clear() },
                onMetadata = { metadataIds = selected.ids().toList() }, onTags = { showEditTagsDialog = true },
                downloads = downloads, onRemove = { pendingRemoval = it },
                allSelected = selected.size == episodes.size,
                onAbove = above, onBelow = below,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .onSizeChanged { selectionHeight = with(selectionDensity) { it.height.toDp() } })
        }
        if (selectMode && !librarySelection) {
            Row(modifier = Modifier.align(Alignment.TopEnd).fillMaxWidth().onSizeChanged { selectionHeight = with(selectionDensity) { it.height.toDp() } }.background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SelectionIconAction(Icons.Default.Close, stringResource(R.string.archive_selection_done), onClick = {
                    selectionJob?.cancel(); selected.clear(); selectMode = false; selectModeCB?.invoke(false)
                })
                Text(stringResource(R.string.archive_selected_count, selected.size), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                SelectionIconAction(Icons.Default.Check, stringResource(if (selected.size == episodes.size) R.string.bulk_select_none else R.string.archive_select_all), onClick = {
                    selectionJob?.cancel()
                    if (selected.size == episodes.size) selected.clear()
                    else selectionJob = scope.launch { selected.selectRange(episodes, 0, episodes.size) }
                })
                SelectionRangeMenu(
                    onNone = if (selected.isNotEmpty() && selected.size < episodes.size) {
                        { selectionJob?.cancel(); selected.clear() }
                    } else null,
                    onAbove = above, onBelow = below, downloads = downloads, onRemove = { pendingRemoval = it })
                @Composable
                fun EpisodeSpeedDial(modifier: Modifier = Modifier) {
                    val listeningIds by remember(activeQueue.id) {
                        realm.query(ac.mdiq.podcini.storage.model.QueueEntry::class, "queueId == $0", activeQueue.id)
                            .asFlow().map { change -> change.list.map { it.episodeId }.toSet() }
                    }.collectAsStateWithLifecycle(initialValue = emptySet())
                    var isExpanded by remember { mutableStateOf(false) }
                    fun onSelected() {
                        isExpanded = false
                        selectModeCB?.invoke(false)
                        selectMode = false
                    }
                    val options = mutableListOf<@Composable () -> Unit>(
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            showPlayStateDialog = true
                            onSelected()
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_mark_played), contentDescription = stringResource(R.string.ui_play_status))
                            Text(stringResource(id = R.string.set_play_state_label)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            showChooseRatingDialog = true
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_star), contentDescription = stringResource(R.string.ui_rating))
                            Text(stringResource(id = R.string.set_rating_label)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            showEditTagsDialog = true
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.baseline_label_24), contentDescription = stringResource(R.string.ui_edit_tags))
                            Text(stringResource(id = R.string.edit_tags)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            showAddCommentDialog = true
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.baseline_comment_24), contentDescription = null)
                            Text(stringResource(id = R.string.add_comments)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            if (mobileAllowEpisodeDownload || !networkMonitor.isNetworkRestricted) EpisodeAdrDLManager.manager.downloadNow(selected, true)
                            else {
                                commonConfirms.add(CommonConfirmAttrib(
                                    title = context.getString(R.string.confirm_mobile_download_dialog_title),
                                    message = context.getString(if (networkMonitor.isNetworkRestricted && networkMonitor.isVpnOverWifi) R.string.confirm_mobile_download_dialog_message_vpn else R.string.confirm_mobile_download_dialog_message),
                                    confirmRes = R.string.confirm_mobile_download_dialog_download_later,
                                    cancelRes = R.string.cancel_label,
                                    neutralRes = R.string.confirm_mobile_download_dialog_allow_this_time,
                                    onConfirm = { EpisodeAdrDLManager.manager.download(selected) },
                                    onNeutral = { EpisodeAdrDLManager.manager.downloadNow(selected, true) }))
                            }
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_download), contentDescription = stringResource(R.string.download))
                            Text(stringResource(id = R.string.download_label)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            runOnIOScope { selected.forEach { addToAssQueue(listOf(it)) } }
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_playlist_play), contentDescription = null)
                            Text(stringResource(id = R.string.add_to_associated_queue)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            runOnIOScope { addToQueue(selected, actQueueFlow.value) }
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_playlist_play), contentDescription = null)
                            Text(stringResource(R.string.archive_add_named_queue, activeQueue.displayName)) } },
                        { if (!isExternal) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            showPutToQueueDialog = true
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_playlist_play), contentDescription = stringResource(R.string.enqueue))
                            Text(stringResource(id = R.string.add_to_queue)) } },
                        { if (!isExternal && listeningIds.any(selected::containsId)) Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            runOnIOScope { for (e in selected) smartRemoveFromQueues(e) }
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_playlist_remove), contentDescription = stringResource(R.string.remove_from_cur_queue))
                            Text(stringResource(id = R.string.remove_from_all_queues)) } }
                    )
                    if (selected.isNotEmpty()) {
                        if (curQueue != null && curQueue.id != LISTENING_QUEUE_ID && !curQueue.smart && !isExternal) {
                            options.add {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                                    onSelected()
                                    runOnIOScope { for (e in selected) smartRemoveFromQueues(e, listOf(curQueue)) }
                                }) {
                                    Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_playlist_remove), contentDescription = stringResource(R.string.remove_from_cur_queue))
                                    Text(stringResource(R.string.playlist_remove_named, curQueue.displayName))
                                }
                            }
                        }
                        if (!isExternal && fileManagementAllowed) options.add {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                                onSelected()
                                runOnIOScope {
                                    realm.write {
                                        val selected_ = query(Episode::class, "id IN $0", selected.map { it.id }.toList()).find()
                                        for (e in selected_) {
                                            for (e1 in selected_) {
                                                if (e.id == e1.id) continue
                                                Logd(TAG) { "set related: ${e.id} ${e1.id}" }
                                                e.related.add(e1)
                                            }
                                        }
                                    }
                                }
                            }) {
                                Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_delete), contentDescription = stringResource(R.string.set_related))
                                Text(stringResource(id = R.string.set_related)) }
                        }
                        if (!isExternal) options.add { Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            showShelveDialog = true
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.baseline_shelves_24), contentDescription = stringResource(R.string.ui_shelve))
                            Text(stringResource(id = R.string.shelve_label)) }
                        }
                        if (isExternal)
                            options.add {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                                    onSelected()
                                    CoroutineScope(Dispatchers.IO).launch {
                                        clientEpisodes.clear()
                                        for (e in selected) {
                                            val client = clientByEpisode(e)
                                            if (client != null) {
                                                e.feedType = client.attributes?.feedType
                                                clientEpisodes.add(e)
                                            } else addRemoteToMiscSyndicate(e)
                                        }
                                        if (clientEpisodes.isNotEmpty()) showAddEpisodesDialog = true
                                    }
                                }) {
                                    Icon(Icons.Filled.AddCircle, contentDescription = stringResource(R.string.ui_reserve))
                                    Text(stringResource(id = R.string.reserve_episodes_label))
                                }
                            }
                        if (downloads.isNotEmpty()) options.add {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                                isExpanded = false
                                pendingRemoval = downloads
                            }) {
                                Icon(ImageVector.vectorResource(R.drawable.ic_delete), contentDescription = null)
                                Text(removeDownloadsLabel(downloads.size))
                            }
                        }
                        val localFiles = remember(files) { files.filter { it.feed?.isLocal == true } }
                        if (localFiles.isNotEmpty()) options.add {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                                onSelected()
                                runOnIOScope { deleteEpisodesWarnLocalRepeat(localFiles) }
                            }) {
                                Icon(ImageVector.vectorResource(R.drawable.ic_delete), contentDescription = null)
                                Text(stringResource(R.string.archive_delete_local))
                            }
                        }
                        if (feed != null && !isExternal) {
                            options.add {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                                    onSelected()
                                    showEraseDialog = true
                                }) {
                                    Icon(imageVector = ImageVector.vectorResource(id = R.drawable.baseline_delete_forever_24), contentDescription = stringResource(R.string.ui_erase))
                                    Text(stringResource(id = R.string.erase_episodes_label))
                                }
                            }
                        }
                        if (!isExternal) options.add { Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.clickable {
                            onSelected()
                            showMulticastDialog = true
                        }) {
                            Icon(imageVector = ImageVector.vectorResource(id = R.drawable.ic_share), contentDescription = stringResource(R.string.multicast_to_devices))
                            Text(stringResource(id = R.string.multicast_to_devices)) }
                        }
                    }
                    if (isExpanded) CommonPopupCard(onDismiss = { isExpanded = false }) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { options.forEachIndexed { _, entry -> entry() } }
                    }
                    SelectionIconAction(Icons.Default.Edit, stringResource(R.string.ux_selection_actions), enabled = selected.isNotEmpty(), onClick = { isExpanded = !isExpanded })
                }
                EpisodeSpeedDial(modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}

private fun Episode.isRemovableDownload(): Boolean =
    !fileUrl.isNullOrBlank() && !downloadUrl.isNullOrBlank() && feed?.isLocal == false
