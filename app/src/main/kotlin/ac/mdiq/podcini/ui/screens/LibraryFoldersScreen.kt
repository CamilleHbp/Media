package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.library.LibraryFolders
import ac.mdiq.podcini.storage.library.LibraryMoves
import ac.mdiq.podcini.storage.library.LibraryScanProgress
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.utils.AddLocalFolder
import ac.mdiq.podcini.ui.compose.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import ac.mdiq.podcini.ui.compose.collectRealmStateWithLifecycle
import ac.mdiq.podcini.ui.compose.ReferenceKey

@Composable
fun LibraryFoldersScreen(destination: LibraryDestination, catalogue: LibraryCatalogue,
                         visit: (LibraryDestination) -> Unit, details: MutableStateFlow<List<Episode>>) {
    val folders by remember { LibraryFolders.folders() }.collectAsStateWithLifecycle(emptyList())
    val locations by remember(destination.folderId) {
        if (destination.folderId.isBlank()) flowOf(emptyList()) else LibraryFolders.locations(destination.folderId)
    }.collectAsStateWithLifecycle(emptyList())
    val prefs by appPrefsFlow!!.collectAsStateWithLifecycle()
    val moves by remember { LibraryMoves.jobs() }.collectAsStateWithLifecycle(emptyList())
    val moveActivity by LibraryMoves.activity.collectAsStateWithLifecycle()
    val scanProgress by LibraryFolders.progress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reconnect by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<LibraryFolder?>(null) }
    var offerMove by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable(destination.folderId, destination.documentId) { mutableStateOf("") }
    val managing = destination.section == "folderManage"
    fun operation(action: suspend () -> Unit) {
        scope.launch {
            busy = true; error = null
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message }
            finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(AddLocalFolder()) { uri ->
        if (uri != null) operation { LibraryFolders.connect(uri, reconnect) }
    }
    fun setDefault(id: String?) = operation {
        LibraryFolders.setDefault(id)
        withContext(Dispatchers.Main) { offerMove = true }
    }
    if (offerMove) AlertDialog(onDismissRequest = { offerMove = false },
        title = { Text(stringResource(R.string.folders_move_title)) }, text = { Text(stringResource(R.string.folders_move_hint)) },
        confirmButton = { TextButton(onClick = { offerMove = false; operation { LibraryMoves.prepare() } }) { Text(stringResource(R.string.folders_move)) } },
        dismissButton = { TextButton(onClick = { offerMove = false }) { Text(stringResource(R.string.folders_keep_files)) } })
    remove?.let { folder -> AlertDialog(onDismissRequest = { remove = null },
        title = { Text(stringResource(R.string.folders_remove)) }, text = { Text(stringResource(R.string.folders_remove_hint, folder.name)) },
        confirmButton = { TextButton(onClick = { remove = null; operation { LibraryFolders.disconnect(folder.id) } }) { Text(stringResource(R.string.folders_remove)) } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text(stringResource(R.string.cancel_label)) } }) }
    val root = folders.firstOrNull { it.id == destination.folderId }
    val parent = destination.documentId.ifBlank { root?.id.orEmpty() }
    val childFolders = remember(locations, parent, search) { locations.filter { it.directory && it.parentId == parent && it.name.contains(search, true) }.sortedBy { it.name.lowercase() } }
    val mediaLocations = remember(locations, parent) { locations.filter { !it.directory && it.parentId == parent }.associateBy { it.episodeId } }
    val media by remember(mediaLocations, search) {
        ac.mdiq.podcini.storage.database.realm.query(Episode::class, "id IN $0", mediaLocations.keys.toList()).asFlow().map { change ->
            change.list.filter { it.title.orEmpty().contains(search, true) || mediaLocations[it.id]!!.name.contains(search, true) }
                .sortedBy { mediaLocations[it.id]!!.name.lowercase() }
        }.flowOn(Dispatchers.Default)
    }.collectRealmStateWithLifecycle(emptyList())
    LaunchedEffect(ReferenceKey(media)) { details.value = media }

    Column(Modifier.fillMaxSize()) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(stringResource(R.string.folders_action_failed, it), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (managing) {
            LazyColumn {
                item { FolderScanStatus(scanProgress, detailed = true) }
                item {
                    ListItem(headlineContent = { Text(stringResource(R.string.folders_app_storage)) },
                        supportingContent = { Text(stringResource(if (!prefs.useCustomMediaFolder) R.string.folders_default else R.string.folders_use_default)) },
                        modifier = Modifier.clickable(enabled = !busy && prefs.useCustomMediaFolder) { setDefault(null) })
                }
                items(folders, key = { it.id }) { folder ->
                    var menu by remember { mutableStateOf(false) }
                    val default = prefs.useCustomMediaFolder && prefs.customMediaUri == folder.downloadUri
                    ListItem(headlineContent = { Text(folder.name) }, supportingContent = {
                        Column {
                            Text(remember(folder.uri) {
                                val uri = android.net.Uri.parse(folder.uri)
                                val context = ac.mdiq.podcini.PodciniApp.getAppContext()
                                val provider = context.packageManager.resolveContentProvider(uri.authority.orEmpty(), 0)?.loadLabel(context.packageManager)?.toString().orEmpty()
                                val path = runCatching { android.provider.DocumentsContract.getDocumentId(uri).substringAfter(':') }.getOrDefault(folder.name)
                                listOf(provider, path).filter { it.isNotBlank() }.joinToString(" · ")
                            }, style = MaterialTheme.typography.bodySmall)
                            Text(folderStatus(folder.status))
                            Text(androidx.compose.ui.res.pluralStringResource(R.plurals.browse_media_count, folder.mediaCount, folder.mediaCount))
                            if (default) Text(stringResource(R.string.folders_default), color = MaterialTheme.colorScheme.primary)
                            if (!folder.writable) Text(stringResource(R.string.folders_read_only))
                        }
                    }, trailingContent = { Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.folders_options, folder.name)) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.folders_browse)) }, onClick = { menu = false; visit(LibraryDestination("folders", folderId = folder.id, title = folder.name)) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.folder_playlist_add)) }, onClick = {
                                menu = false
                                scope.launch { openFolderPlaylist(folder.id) }
                            })
                            if (folder.writable && !default) DropdownMenuItem(enabled = !busy, text = { Text(stringResource(R.string.folders_use_default)) }, onClick = { menu = false; setDefault(folder.id) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.folders_reconnect)) }, onClick = { menu = false; reconnect = folder.id; picker.launch(android.net.Uri.parse(folder.uri)) })
                            if (!default) DropdownMenuItem(enabled = !busy, text = { Text(stringResource(R.string.folders_remove)) }, onClick = { menu = false; remove = folder })
                        }
                    } })
                }
                item {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    TextButton(enabled = !busy, onClick = { offerMove = true }) { Text(stringResource(R.string.folders_move)) }
                }
                if (moves.isNotEmpty()) item {
                    val pending = moves.count { it.state != "done" }
                    Text(stringResource(R.string.folders_move_progress, moves.size - pending, moves.size), Modifier.padding(16.dp))
                    if (pending > 0) {
                        val active = moveActivity != "idle"
                        val status = when {
                            moveActivity == "stopping" -> R.string.folders_move_stopping
                            moveActivity == "running" -> R.string.folders_move_running
                            moveActivity == "queued" -> R.string.folders_move_queued
                            moves.any { it.state != "done" && it.paused } -> R.string.folders_move_paused
                            moves.any { it.state != "done" && it.error.isNotBlank() } -> R.string.folders_move_failed
                            else -> R.string.folders_move_ready
                        }
                        Text(stringResource(status), Modifier.padding(horizontal = 16.dp))

                        moves.firstOrNull { it.error.isNotBlank() }?.let { Text(stringResource(R.string.folders_action_failed, it.error), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
                        FlowRow {
                            TextButton(enabled = !busy && !active, onClick = { LibraryMoves.resume() }) { Text(stringResource(R.string.folders_resume)) }
                            TextButton(enabled = !busy && active && moveActivity != "stopping", onClick = { operation { LibraryMoves.pause() } }) { Text(stringResource(R.string.folders_pause)) }
                            TextButton(enabled = !busy && moveActivity != "stopping", onClick = { operation { LibraryMoves.cancel() } }) { Text(stringResource(R.string.cancel_label)) }
                        }
                    }
                }
                if (folders.isEmpty()) item { Text(stringResource(R.string.folders_empty), Modifier.padding(16.dp)) }
            }
        } else if (root == null) {
            LazyColumn {
                item { FolderScanStatus(scanProgress) }
                items(folders, key = { it.id }) { folder ->
                    val target = LibraryDestination("folders", folderId = folder.id, title = folder.name)
                    FolderRow(folder.name, if (folder.status == "ready")
                        androidx.compose.ui.res.pluralStringResource(R.plurals.browse_media_count, folder.mediaCount, folder.mediaCount)
                    else folderStatus(folder.status), target) { visit(target) }
                }
                if (folders.isEmpty()) item { Text(stringResource(R.string.folders_empty), Modifier.padding(16.dp)) }
            }
        } else {
            FolderScanStatus(scanProgress)
            val ancestors = remember(locations, parent) {
                val chain = mutableListOf<LibraryLocation>(); var current = parent; val seen = mutableSetOf<String>()
                while (seen.add(current)) { val entry = locations.firstOrNull { it.documentId == current && it.directory } ?: break; chain.add(0, entry); current = entry.parentId }
                chain
            }
            val parentPath = (listOf(root.name) + ancestors.map { it.name }).joinToString(" › ")
            LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                item { TextButton(onClick = { visit(LibraryDestination("folders")) }) { Text(stringResource(R.string.folders_title)) } }
                item { TextButton(onClick = { visit(LibraryDestination("folders", folderId = root.id, title = root.name)) }) { Text(root.name) } }
                items(ancestors, key = { it.key }) { entry -> TextButton(onClick = { visit(destination.copy(documentId = entry.documentId, title = entry.name)) }) { Text(entry.name) } }
            }
            TextField(search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                placeholder = { Text(stringResource(R.string.browse_search_within, ancestors.lastOrNull()?.name ?: root.name)) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { search = "" }) {
                    Icon(Icons.Default.Close, stringResource(R.string.browse_clear_search))
                } })
            if (root.status != "ready") Text(folderStatus(root.status), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            EpisodeLazyColumn(media, librarySelection = true, selectionScope = destination to search, fileManagementAllowed = false, lazyListState = rememberLazyListState(),
                preparePlayback = { item ->
                    if (root.status != "unavailable" && mediaLocations[item.id]?.available == true) prepareListPlayback(media.filter { mediaLocations[it.id]?.available == true }, item, root.name)
                    else error = ac.mdiq.podcini.PodciniApp.getAppContext().getString(R.string.folders_unavailable)
                }, headerContent = {
                    childFolders.forEach { entry ->
                        val target = destination.copy(documentId = entry.documentId, title = entry.name)
                        FolderRow(entry.name, if (entry.available) null else stringResource(R.string.folders_unavailable), target, "$parentPath › ${entry.name}") { visit(target) }
                    }
                    if (mediaLocations.values.any { !it.available }) Text(stringResource(R.string.folders_missing_items), Modifier.padding(16.dp))
                    if (media.isEmpty() && childFolders.isEmpty()) Text(if (search.isBlank()) stringResource(R.string.folders_no_media) else stringResource(R.string.no_results_for_query, search), Modifier.padding(16.dp))
                })
        }
    }
}

@Composable
private fun FolderRow(name: String, subtitle: String?, destination: LibraryDestination, path: String = name, onClick: () -> Unit) {
    LibraryDestinationActions(destination, name, onClick, folderPath = path) { actionModifier ->
        ListItem(headlineContent = { Text(name) }, supportingContent = subtitle?.let { { Text(it) } },
            leadingContent = { Icon(painterResource(R.drawable.ic_folder), null, tint = MaterialTheme.colorScheme.primary) },
            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            modifier = actionModifier)
    }
}

@Composable
private fun folderStatus(status: String) = stringResource(when (status) {
    "scanning", "pending" -> R.string.folders_scanning
    "ready" -> R.string.folders_ready
    "partial" -> R.string.folders_partial
    else -> R.string.folders_unavailable
})


@Composable
internal fun FolderScanStatus(progress: LibraryScanProgress, detailed: Boolean = false) {
    if (progress.phase == "idle") return
    if (!detailed && !progress.active && progress.issues == 0 && progress.phase != "interrupted") return
    val discovering = progress.phase == "discovering"
    val title = when (progress.phase) {
        "discovering" -> R.string.folders_scan_discovering
        "indexing" -> R.string.folders_scan_indexing
        "interrupted" -> R.string.folders_scan_interrupted
        else -> if (progress.issues > 0) R.string.folders_scan_partial else R.string.folders_scan_complete
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (detailed) Text(stringResource(R.string.folders_scan_connections, progress.rootsDone, progress.rootsTotal),
            style = MaterialTheme.typography.bodySmall)
        if (discovering) {
            if (detailed) Text(stringResource(R.string.folders_scan_found, progress.foldersTotal, progress.mediaTotal), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            if (detailed) Text(stringResource(R.string.folders_scan_counts, progress.foldersDone, progress.foldersTotal, progress.mediaDone, progress.mediaTotal), style = MaterialTheme.typography.bodySmall)
            else if (progress.active) Text(stringResource(R.string.folders_scan_notification_progress, progress.mediaDone, progress.mediaTotal), style = MaterialTheme.typography.bodySmall)
            if (progress.active) {
                if (progress.mediaTotal > 0) LinearProgressIndicator(
                    progress = { progress.mediaDone.toFloat() / progress.mediaTotal }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (detailed && progress.current.isNotBlank()) Text(progress.current, style = MaterialTheme.typography.bodySmall,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (progress.issues > 0) Text(
            androidx.compose.ui.res.pluralStringResource(R.plurals.folders_scan_issues, progress.issues, progress.issues),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (progress.phase == "interrupted") Text(stringResource(R.string.folders_scan_retry), style = MaterialTheme.typography.bodySmall)
    }
}
