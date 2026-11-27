package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.episodeById
import ac.mdiq.podcini.storage.database.feedsMap
import ac.mdiq.podcini.ui.compose.ArchiveTopBar
import ac.mdiq.podcini.ui.screens.prefscreens.PFNav
import ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack
import ac.mdiq.podcini.utils.UserError
import ac.mdiq.podcini.utils.UserErrors
import ac.mdiq.podcini.utils.UserNotice
import ac.mdiq.podcini.utils.formatDateTimeFlex
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun NotificationBell() {
    val notices by UserErrors.history.collectAsStateWithLifecycle()
    val unread = notices.count { !it.read }
    IconButton(onClick = { navTo(Notifications) }) {
        BadgedBox(badge = { if (unread > 0) Badge { Text(unread.toString()) } }) {
            Icon(Icons.Outlined.Notifications, if (unread == 0) stringResource(R.string.notice_title)
                else pluralStringResource(R.plurals.notice_unread, unread, unread))
        }
    }
}

@Composable
fun NotificationsScreen() {
    val notices by UserErrors.history.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var newThisVisit by rememberSaveable { mutableStateOf(listOf<String>()) }
    LaunchedEffect(Unit) { UserErrors.prune() }
    LaunchedEffect(notices) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.key }.toSet() }.collect { visible ->
            val unread = notices.filter { !it.read && it.id in visible }.map { it.id }.toSet()
            if (unread.isNotEmpty()) {
                newThisVisit = (newThisVisit + unread).distinct()
                UserErrors.markRead(unread)
            }
        }
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false },
        title = { Text(stringResource(R.string.notice_clear_title)) },
        text = { Text(stringResource(R.string.notice_clear_body)) },
        confirmButton = { TextButton(onClick = { UserErrors.clear(); clear = false }) { Text(stringResource(R.string.notice_clear)) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text(stringResource(R.string.cancel_label)) } })
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
        ArchiveTopBar(stringResource(R.string.notice_title), back = true) {
            if (notices.isNotEmpty()) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.archive_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.diagnostics_title)) }, onClick = { menu = false; navTo(Diagnostics) })
                    if (notices.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.notice_clear)) }, onClick = { menu = false; clear = true })
                }
            }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth(), state = listState, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)) {
                if (notices.isNotEmpty()) item {
                    Text(stringResource(R.string.notice_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(24.dp))
                }
                if (notices.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.Notifications, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
                        Text(stringResource(R.string.notice_empty_title), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.notice_empty_body), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(notices, key = { it.id }) { notice ->
                    NoticeRow(notice, isNew = !notice.read || notice.id in newThisVisit)
                    HorizontalDivider(Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
                item {
                    Text(stringResource(R.string.notice_support_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { navTo(Diagnostics) }) { Text(stringResource(R.string.diagnostics_title)) }
                }
            }
        }
    }
}

@Composable
private fun NoticeRow(notice: UserNotice, isNew: Boolean) {
    val kind = UserError.entries.firstOrNull { it.name == notice.kind } ?: return
    val episode = remember(notice.episodeId) { notice.episodeId?.let { episodeById(it) } }
    val feed = notice.feedId?.let { feedsMap[it] }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 3.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(kind.title), style = MaterialTheme.typography.titleMedium)
            (episode?.title ?: feed?.title)?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text(stringResource(kind.message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatDateTimeFlex(notice.time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (isNew) Text(stringResource(R.string.notice_new), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (notice.occurrences > 1) Text(pluralStringResource(R.plurals.notice_repeated, notice.occurrences, notice.occurrences),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                episode != null -> TextButton(onClick = { navTo(EpisodeInfo(episodeId = episode.id)) }) { Text(stringResource(R.string.notice_open_episode)) }
                feed != null -> TextButton(onClick = { navTo(FeedDetails(feedId = feed.id)) }) { Text(stringResource(R.string.notice_open_podcast)) }
                kind == UserError.Download || kind == UserError.FeedRefresh -> TextButton(onClick = { navTo(DownloadLogs) }) { Text(stringResource(R.string.notice_open_downloads)) }
                kind == UserError.Search || kind == UserError.AddPodcast -> TextButton(onClick = { navTo(Search) }) { Text(stringResource(R.string.search_label)) }
                kind == UserError.Storage -> NoticeSettingsAction(PFNav.NetworkStorage, R.string.notice_open_storage)
                kind == UserError.Sync -> NoticeSettingsAction(PFNav.Sync, R.string.notice_open_sync)
                kind == UserError.Import || kind == UserError.Export -> NoticeSettingsAction(PFNav.ImportExport, R.string.import_export_pref)
            }
        }
        IconButton(onClick = { UserErrors.remove(notice.id) }) {
            Icon(Icons.Outlined.Close, stringResource(R.string.notice_dismiss, stringResource(kind.title)))
        }
    }
}

@Composable
private fun NoticeSettingsAction(destination: ac.mdiq.podcini.ui.screens.prefscreens.PFNavKey, label: Int) {
    TextButton(onClick = { navTo(Settings); pfBackStack.add(destination) }) { Text(stringResource(label)) }
}
