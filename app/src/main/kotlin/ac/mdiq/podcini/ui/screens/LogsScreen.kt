package ac.mdiq.podcini.ui.screens

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

import androidx.compose.material.icons.automirrored.filled.ArrowBack

import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.R
import ac.mdiq.podcini.ui.compose.ArchiveEmpty
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.activity.ShareReceiverActivity.Companion.addEpisode
import ac.mdiq.podcini.activity.ShareReceiverActivity.Companion.handleShared
import ac.mdiq.podcini.shared.nowInMillis
import ac.mdiq.podcini.sourcing.download.RequestType
import ac.mdiq.podcini.sourcing.feed.FeedUpdater
import ac.mdiq.podcini.storage.database.feedsMap
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.model.DownloadResult
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.ShareLog
import ac.mdiq.podcini.storage.model.SubscriptionLog
import ac.mdiq.podcini.storage.specs.Rating.Companion.fromCode
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.compose.CommonDialogSurface
import ac.mdiq.podcini.ui.compose.CommonPopupCard
import ac.mdiq.podcini.ui.compose.ConfirmAddToFeed
import ac.mdiq.podcini.ui.compose.ConfirmDialog
import ac.mdiq.podcini.ui.compose.EpisodeLazyColumn
import ac.mdiq.podcini.ui.compose.EpisodeScreen
import ac.mdiq.podcini.ui.compose.LayoutMode
import ac.mdiq.podcini.ui.compose.borderColor
import ac.mdiq.podcini.ui.compose.episodeForInfo
import ac.mdiq.podcini.ui.compose.textColor
import ac.mdiq.podcini.utils.EventFlow
import ac.mdiq.podcini.utils.FlowEvent
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.formatDateTimeFlex
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.DividerDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xilinjia.krdb.query.Sort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.days

enum class LogsModes(val label: Int) {
    Downloads(R.string.downloads_label),
    Shares(R.string.logs_shares),
    Deletions(R.string.logs_deletions)
}

class LogsVM: ViewModel() {
    internal var shareLogs by mutableStateOf<List<ShareLog>>(listOf())

    internal var deletionLogs by mutableStateOf<List<SubscriptionLog>>(listOf())

    internal var downloadLogs by mutableStateOf<List<DownloadResult>>(listOf())
    internal var mode by mutableStateOf(LogsModes.Downloads)

    var showSuccessLogs by mutableStateOf(false)

    init {
        viewModelScope.launch {
            val trimTime = nowInMillis() - 30.days.inWholeMilliseconds
            realm.write {
                val items = query(DownloadResult::class).query("completionTime < $trimTime").find()
                if (items.isNotEmpty()) delete(items)
            }
            snapshotFlow { mode }.distinctUntilChanged().collectLatest { m ->
                when (m) {
                    LogsModes.Shares -> realm.query(ShareLog::class).sort("id", Sort.DESCENDING).asFlow().distinctUntilChanged().map { it.list }.collect { v->
                        val logs = withContext(Dispatchers.Default) { v.toList().distinctBy { it.url }.toList() }
                        shareLogs = logs
                    }
                    LogsModes.Downloads -> realm.query(DownloadResult::class).sort("completionTime",  Sort.DESCENDING).asFlow().distinctUntilChanged().map { it.list }.collect { v->
                        val logs = withContext(Dispatchers.Default) { v.toList().distinctBy { it.feedfileId } }
                        downloadLogs = logs
                    }
                    LogsModes.Deletions -> realm.query(SubscriptionLog::class).sort("cancelDate", Sort.DESCENDING).asFlow().distinctUntilChanged().map { it.list }.collect { v->
                        deletionLogs = v
                    }
                    else -> {}
                }
            }
        }
    }
    internal fun clearAllLogs() {
        deletionLogs = listOf()
        shareLogs = listOf()
        downloadLogs = listOf()
    }
}

@ExperimentalMaterial3Api
@Composable
fun LogsScreen(initialMode: LogsModes? = null) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context by rememberUpdatedState(LocalContext.current)
    val drawerController = LocalDrawerController.current

    val vm: LogsVM = viewModel()
    val hasLogs = when (vm.mode) {
        LogsModes.Downloads -> vm.downloadLogs.isNotEmpty()
        LogsModes.Shares -> vm.shareLogs.isNotEmpty()
        LogsModes.Deletions -> vm.deletionLogs.isNotEmpty()
    }
    val hasVisibleLogs = when (vm.mode) {
        LogsModes.Downloads -> vm.downloadLogs.any { vm.showSuccessLogs == it.isSuccessful }
        LogsModes.Shares -> vm.shareLogs.any { vm.showSuccessLogs == (it.status == ShareLog.Status.SUCCESS.code) }
        LogsModes.Deletions -> hasLogs
    }
    LaunchedEffect(initialMode) {
        if (initialMode != null) {
            vm.showSuccessLogs = false
            vm.mode = initialMode
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> {}
                Lifecycle.Event.ON_START -> {}
                Lifecycle.Event.ON_STOP -> {}
                Lifecycle.Event.ON_DESTROY -> {}
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun copyToClipboard(message: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(context.getString(R.string.download_error_details), message)
        clipboard.setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 32) EventFlow.postEvent(FlowEvent.MessageEvent(context.getString(R.string.copied_to_clipboard)))
    }

    @Composable
    fun SharedDetailDialog(status: ShareLog, onDismiss: () -> Unit) {
        val message = when (status.status) {
            ShareLog.Status.ERROR.code -> status.details
            ShareLog.Status.SUCCESS.code -> stringResource(R.string.download_successful)
            ShareLog.Status.EXISTING.code -> stringResource(R.string.share_existing)
            else -> ""
        }
        CommonPopupCard(onDismiss = { onDismiss() }) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(stringResource(R.string.download_error_details), color = textColor, modifier = Modifier.padding(bottom = 3.dp))
                Text(message, color = textColor)
                Row(Modifier.padding(top = 10.dp)) {
                    Spacer(Modifier.weight(0.5f))
                    Text(stringResource(R.string.copy_to_clipboard), color = textColor, modifier = Modifier.clickable { copyToClipboard(message) })
                    Spacer(Modifier.weight(0.3f))
                    Text(stringResource(R.string.OK), color = textColor, modifier = Modifier.clickable { onDismiss() })
                    Spacer(Modifier.weight(0.2f))
                }
            }
        }
    }

    @Composable
    fun SharedLogView() {
        val lazyListState = rememberLazyListState()
        val showSharedDialog = remember { mutableStateOf(false) }
        val sharedlogState = remember { mutableStateOf(ShareLog()) }
        if (showSharedDialog.value) SharedDetailDialog(status = sharedlogState.value, onDismiss = { showSharedDialog.value = false })

        var addAsNew by remember { mutableStateOf(false) }
        var sharedEpisode by remember { mutableStateOf<Episode?>(null) }
        var existing by remember { mutableStateOf<List<Episode>?>(null) }
        var sharedUrl by remember { mutableStateOf("") }
        var theLog by remember { mutableStateOf<ShareLog?>(null) }
        if (sharedEpisode != null && sharedUrl.isNotBlank()) {
            when {
                addAsNew -> ConfirmAddToFeed(onDismiss = { sharedUrl = "" }) { toFeed -> addEpisode(sharedEpisode!!, sharedUrl, toFeed) { sharedUrl = "" } }
                existing.isNullOrEmpty() -> ConfirmAddToFeed(onDismiss = { sharedUrl = "" }) { toFeed -> addEpisode(sharedEpisode!!, sharedUrl, toFeed) { sharedUrl = "" } }
                else -> CommonDialogSurface(onDismiss = { sharedUrl = "" }) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.fillMaxWidth().height(400.dp).padding(bottom = 50.dp)) {
                            EpisodeLazyColumn(existing!!, layoutMode = LayoutMode.FeedTitle.code, forceFeedImage = true, showActionButtons = false)
                        }
                        Row(modifier = Modifier.align(Alignment.BottomEnd)) {
                            Button(modifier = Modifier.padding(end = 20.dp), onClick = {
                                if (theLog != null) upsertBlk(theLog!!) {
                                    it.details = "share log cleared"
                                    it.status = ShareLog.Status.SUCCESS.code
                                }
                                sharedUrl = ""
                            }) { Text(stringResource(R.string.clear_log)) }
                            Button(onClick = { addAsNew = true }) { Text(stringResource(R.string.add_as_new)) }
                        }
                    }
                    episodeForInfo?.let { EpisodeScreen(it) }
                }
            }
        }

        val logs = remember(vm.shareLogs, vm.showSuccessLogs) { vm.shareLogs.filter { vm.showSuccessLogs == (it.status == ShareLog.Status.SUCCESS.code) } }
        LazyColumn(state = lazyListState, modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(logs) { log ->
                Column(modifier = Modifier.fillMaxWidth().clickable {
                    Logd(TAG) { "shared log url: ${log.url}" }
                    if (log.status in listOf(ShareLog.Status.ERROR.code, ShareLog.Status.MISSING.code)) {
                        addAsNew = false
                        sharedEpisode = null
                        existing = null
                        theLog = log
                        Logt(TAG, localizedString(R.string.message_handling_shared_url))
                        runOnIOScope {
                            handleShared(log.url!!, context as MainActivity, false, log) { cl, ex ->
                                sharedEpisode = cl
                                sharedUrl = log.url!!
                                existing = ex
                            }
                        }
                        return@clickable
                    }
                    var hasError = false
                    when (log.type) {
                        ShareLog.ShareType.Media.name -> {
                            val episode = realm.query(Episode::class).query("title == $0", log.title).first().find()
                            if (episode != null) navTo(EpisodeInfo(episodeId = episode.id))
                            else hasError = true
                        }
                        "Podcast", ShareLog.ShareType.Feed.name -> {
                            val feed = realm.query(Feed::class, "eigenTitle == $0 AND author == $1", log.title ?: "", log.author ?: "").first().find()
                            if (feed != null) navTo(FeedDetails(feedId = feed.id, modeName = FeedScreenMode.Info.name))
                            else hasError = true
                        }
                        else -> {
                            showSharedDialog.value = true
                            sharedlogState.value = log
                        }
                    }
                    if (hasError) {
                        runOnIOScope {
                            Logt(TAG, localizedString(R.string.message_handling_shared_url))
                            val log_ = upsertBlk(log) { it.status = ShareLog.Status.MISSING.code }
                            vm.shareLogs = listOf()
                            handleShared(log_.url!!, context as MainActivity, false, log_) { episode, matches ->
                                sharedEpisode = episode
                                existing = matches
                                theLog = log_
                                addAsNew = false
                                sharedUrl = log_.url!!
                            }
                        }
                    }
                }) {
                    Row {
                        Icon(if (log.status == ShareLog.Status.SUCCESS.code) Icons.Filled.Info else Icons.Filled.Warning, null,
                            tint = if (log.status == ShareLog.Status.SUCCESS.code) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Text(formatDateTimeFlex(log.id), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        var deleting by remember { mutableStateOf(false) }
                        IconButton(onClick = { deleting = true }) { Icon(ImageVector.vectorResource(R.drawable.ic_delete), stringResource(R.string.delete_label)) }
                        if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text(stringResource(R.string.ux_delete_log)) },
                            text = { Text(stringResource(R.string.ux_delete_log_body)) },
                            confirmButton = { TextButton(onClick = {
                                val id = log.id
                                runOnIOScope { realm.write { query(ShareLog::class, "id == $0", id).first().find()?.let { delete(it) } } }
                                deleting = false
                            }) { Text(stringResource(R.string.delete_label)) } },
                            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel_label)) } })
                    }
                    Text(log.title ?: stringResource(R.string.archive_no_title), color = textColor)
                    Text(log.url ?: stringResource(R.string.ui_unavailable), color = textColor)
                    Row {
                        val statusText = stringResource(when (log.status) {
                            ShareLog.Status.SUCCESS.code -> R.string.ux_share_success
                            ShareLog.Status.EXISTING.code -> R.string.ux_share_existing
                            ShareLog.Status.MISSING.code -> R.string.ux_share_missing
                            else -> R.string.ux_share_error
                        })
                        Text(statusText, color = textColor)
                        Spacer(Modifier.weight(1f))
                        Text(stringResource(when (log.type) { "Podcast", ShareLog.ShareType.Feed.name -> R.string.library_podcasts; ShareLog.ShareType.Media.name -> R.string.library_items; else -> R.string.ui_unknown_type }), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    @Composable
    fun DeletionDetailDialog(log: SubscriptionLog, onDismiss: () -> Unit) {
        CommonPopupCard(onDismiss = { onDismiss() }) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(stringResource(R.string.download_error_details), color = textColor, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 3.dp))
                Text(stringResource(R.string.title), color = textColor,  style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(log.title, color = textColor, modifier = Modifier.padding(bottom = 5.dp))
                Text(stringResource(R.string.comments), color = textColor,  style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(log.comment.ifEmpty { stringResource(R.string.archive_no_queue) }, color = textColor, modifier = Modifier.padding(bottom = 5.dp))
                Text(stringResource(R.string.description_label), color = textColor,  style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(log.description?:stringResource(R.string.archive_no_queue), color = textColor, modifier = Modifier.padding(bottom = 5.dp))
                Text(stringResource(R.string.ui_url), color = textColor,  style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(log.url ?:stringResource(R.string.archive_no_queue), color = textColor, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 5.dp))
                Text(stringResource(R.string.ui_link), color = textColor,  style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(log.link ?: stringResource(R.string.archive_no_queue), color = textColor, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 10.dp)) {
                    Spacer(Modifier.weight(0.3f))
                    Text(stringResource(R.string.OK), color = textColor, modifier = Modifier.clickable { onDismiss() })
                    Spacer(Modifier.weight(0.2f))
                }
            }
        }
    }

    @Composable
     fun DeletionLogView() {
        val lazyListState = rememberLazyListState()
        var dialogParam by remember { mutableStateOf<SubscriptionLog?>(null) }
        if (dialogParam != null) DeletionDetailDialog(log = dialogParam!!, onDismiss = { dialogParam = null })

        LazyColumn(state = lazyListState, modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.deletionLogs) { log ->
                Row (verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, end = 10.dp).clickable { dialogParam = log }) {
                    val iconRes = remember { fromCode(log.rating).res  }
                    Icon(imageVector = ImageVector.vectorResource(iconRes), tint = MaterialTheme.colorScheme.tertiary, contentDescription = stringResource(R.string.ui_rating), modifier = Modifier.background(MaterialTheme.colorScheme.tertiaryContainer).width(40.dp).height(40.dp).padding(end = 15.dp))
                    Column {
                        Text(log.type + ": " + formatDateTimeFlex(log.id) + " -- " + formatDateTimeFlex(log.cancelDate), color = textColor)
                        Text(log.title, color = textColor)
                    }
                }
            }
        }
    }

    @Composable
    fun DownlaodDetailDialog(status: DownloadResult, onDismiss: () -> Unit) {
        var showTechnicalDetails by remember(status.id) { mutableStateOf(false) }
        var url by remember { mutableStateOf("unknown") }
        var feed by remember(status.feedfileId) { mutableStateOf<Feed?>(null) }
        var media by remember(status.feedfileId) { mutableStateOf<Episode?>(null) }
        Logd(TAG) { "DownlaodDetailDialog ${status.feedfileType} status.feedfileId: ${status.feedfileId}" }
        LaunchedEffect(status.feedfileId) {
            when (status.feedfileType) {
                RequestType.FEEDMEDIA.code -> {
                    media = realm.query(Episode::class).query("id == $0", status.feedfileId).first().find()
                    if (media != null) url = media!!.downloadUrl ?: ""
                }
                RequestType.FEED.code -> {
                    feed = feedsMap[status.feedfileId]
                    if (feed != null) url = feed!!.downloadUrl ?: ""
                }
            }
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.download_error_details)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(status.title, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(status.reason?.res ?: R.string.download_error_error_unknown))
                    TextButton(onClick = { showTechnicalDetails = !showTechnicalDetails }) {
                        Text(stringResource(if (showTechnicalDetails) R.string.download_hide_details else R.string.download_technical_details))
                    }
                    if (showTechnicalDetails) {
                        val message = stringResource(status.reason?.res ?: R.string.download_error_error_unknown) + "\n" + status.reasonDetailed + "\n" + url
                        SelectionContainer {
                            Text(status.reasonDetailed + "\n\n" + url, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { copyToClipboard(message) }) { Text(stringResource(R.string.copy_to_clipboard)) }
                    }
                    if (feed != null || media != null) TextButton(onClick = {
                        if (feed != null) navTo(FeedDetails(feedId = feed!!.id, modeName = FeedScreenMode.Info.name))
                        else media?.let { navTo(EpisodeInfo(episodeId = it.id)) }
                        onDismiss()
                    }) { Text(stringResource(R.string.open)) }
                }
            },
            confirmButton = {
                if (!status.isSuccessful && (feed != null || media != null)) TextButton(onClick = {
                    if (feed != null) runOnIOScope { FeedUpdater(listOf(feed!!)).start() }
                    else media?.let { ActionButton(it, typeInit = ButtonTypes.DOWNLOAD).onClick() }
                    onDismiss()
                }) { Text(stringResource(R.string.retry)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
        )
    }

    @Composable
     fun DownloadLogView() {
        val lazyListState = rememberLazyListState()
        var showDialog by remember { mutableStateOf(false) }
        var dialogParam by remember { mutableStateOf(DownloadResult()) }
        if (showDialog) DownlaodDetailDialog(status = dialogParam, onDismiss = { showDialog = false })

        val logs = remember(vm.downloadLogs, vm.showSuccessLogs) { vm.downloadLogs.filter { vm.showSuccessLogs == it.isSuccessful } }
        LazyColumn(state = lazyListState, modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(logs) { status ->
                Column(modifier = Modifier.fillMaxWidth().clickable {
                    showDialog = true
                    dialogParam = status
                }) {
                    Row {
                        Icon(if (status.isSuccessful) Icons.Filled.Info else Icons.Filled.Warning, null,
                            tint = if (status.isSuccessful) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(end = 8.dp))
                        val statusText = remember(status.id) {
                            "" + when (status.feedfileType) {
                                RequestType.FEED.code -> context.getString(R.string.download_type_feed)
                                RequestType.FEEDMEDIA.code -> context.getString(R.string.download_type_media)
                                else -> ""
                            } + " · " + formatDateTimeFlex(status.completionTime)
                        }
                        Text(statusText, color = textColor)
                    }
                    Text(status.title.ifEmpty { stringResource(R.string.download_log_title_unknown) }, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!status.isSuccessful) Text(stringResource(status.reason?.res ?: R.string.download_error_error_unknown), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    val showDeleteConfirmDialog = remember { mutableStateOf(false) }

    @Composable
     fun MyTopAppBar() {
        val showSuccessLabel = stringResource(R.string.ux_show_success_logs)
        Column {
            TopAppBar(title = { Text(stringResource(R.string.logs)) }, navigationIcon = { IconButton(onClick = { navBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.archive_back)) } },
                actions = {
                    if (hasLogs && vm.mode in listOf(LogsModes.Downloads, LogsModes.Shares)) Switch(modifier = Modifier.semantics { contentDescription = showSuccessLabel }, checked = vm.showSuccessLogs, onCheckedChange = { vm.showSuccessLogs = !vm.showSuccessLogs },
                        thumbContent = { Icon(imageVector = if (vm.showSuccessLogs) Icons.Filled.Info else Icons.Filled.Warning, contentDescription = null, tint = if (vm.showSuccessLogs) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error , modifier = Modifier.size(SwitchDefaults.IconSize)) })
                    IconButton(onClick = { navTo(Diagnostics) }) {
                        Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.diagnostics_title))
                    }
                    var expanded by remember { mutableStateOf(false) }
                    if (hasLogs && vm.mode in listOf(LogsModes.Downloads, LogsModes.Shares)) IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.archive_more)) }
                    if (vm.mode != LogsModes.Deletions) DropdownMenu(expanded = expanded, border = BorderStroke(1.dp, borderColor), onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.clear_logs)) }, onClick = {
                            showDeleteConfirmDialog.value = true
                            expanded = false
                        })
                    }
            })
            androidx.compose.material3.PrimaryTabRow(selectedTabIndex = vm.mode.ordinal) {
                LogsModes.entries.forEach { mode ->
                    androidx.compose.material3.Tab(selected = vm.mode == mode, onClick = {
                        if (vm.mode != mode) {
                            vm.clearAllLogs()
                            vm.mode = mode
                        }
                    }, text = { Text(stringResource(mode.label)) })
                }
            }
        }
    }

    Scaffold(topBar = { MyTopAppBar() }) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            ConfirmDialog(R.string.confirm_delete_logs_label, stringResource(R.string.confirm_delete_logs_message), showDeleteConfirmDialog) {
                runOnIOScope {
                    when {
                        vm.shareLogs.isNotEmpty() -> {
                            realm.write {
                                val items = query(ShareLog::class).find()
                                delete(items)
                            }
                            vm.shareLogs = listOf()
                        }
                        vm.downloadLogs.isNotEmpty() -> {
                            realm.write {
                                val items = query(DownloadResult::class).find()
                                delete(items)
                            }
                            vm.downloadLogs = listOf()
                        }
                    }
                }
            }
            when {
                !hasLogs -> ArchiveEmpty(R.string.archive_empty_logs, R.string.archive_empty_logs_body)
                !hasVisibleLogs -> ArchiveEmpty(R.string.archive_no_log_matches, R.string.archive_no_log_matches_body, R.string.archive_show_other_logs) { vm.showSuccessLogs = !vm.showSuccessLogs }
                else -> when (vm.mode) {
                    LogsModes.Downloads -> DownloadLogView()
                    LogsModes.Shares -> SharedLogView()
                    LogsModes.Deletions -> DeletionLogView()
                }
            }
        }
    }
}

private const val TAG: String = "LogsScreen"
