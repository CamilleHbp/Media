package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.ui.compose.LocalShowMediaCovers
import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.library.openFolder
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.net.Uri
import kotlinx.coroutines.launch
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.library.PodcastRow as PodcastBrowseRow
import ac.mdiq.podcini.storage.library.PlaylistRow as PlaylistBrowseRow
import ac.mdiq.podcini.storage.library.podcastRow
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.reorderWith
import ac.mdiq.podcini.ui.compose.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import ac.mdiq.podcini.ui.compose.collectRealmStateWithLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

fun importLibrary() {
    ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack.clear()
    ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack.add(ac.mdiq.podcini.ui.screens.prefscreens.PFNav.Portal)
    ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack.add(ac.mdiq.podcini.ui.screens.prefscreens.PFNav.ImportExport)
    navTo(Settings)
}

/** Links from media details use the same retained browser as the Library destination. */
internal object LibraryBrowseRequest {
    var destination = LibraryDestination()
    var revision by mutableIntStateOf(0)
}
fun openLibrary(destination: LibraryDestination) {
    episodeForInfo = null
    LibraryBrowseRequest.destination = destination
    LibraryBrowseRequest.revision++
    selectPrimary(Library)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedLibraryScreen(tabSection: String? = null) {
    val context = LocalContext.current
    val folderScope = rememberCoroutineScope()
    var folderError by rememberSaveable { mutableIntStateOf(0) }
    val prefs by appPrefsFlow!!.collectAsStateWithLifecycle()
    val preferences = remember(prefs.libraryBrowsePreferences) { decodeBrowsePreferences(prefs.libraryBrowsePreferences) }
    var stackJson by rememberSaveable { mutableStateOf(libraryJson.encodeToString(listOf(preferences.sectionDestination(tabSection ?: preferences.start)))) }
    val stack = remember(stackJson) { runCatching { libraryJson.decodeFromString<List<LibraryDestination>>(stackJson) }.getOrDefault(listOf(LibraryDestination())).ifEmpty { listOf(LibraryDestination()) } }
    val destination = stack.last().let {
        when {
            it.section == "pins" -> LibraryDestination()
            it.browsesMusic -> it.copy(sort = it.musicSortOrder().code, filter = it.filter.copy(unfinished = false))
            tabSection == "podcasts" -> it.copy(podcastOnly = true)
            else -> it
        }
    }
    var acceptedRequest by rememberSaveable { mutableIntStateOf(0) }
    val reset = tabSection?.let { browseTabResets[it] } ?: 0
    var handledReset by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(reset, LibraryBrowseRequest.revision) {
        if (tabSection != null && handledReset != reset) {
            stackJson = libraryJson.encodeToString(listOf(preferences.sectionDestination(tabSection)))
            handledReset = reset
        } else if (tabSection == null && LibraryBrowseRequest.revision > 0 && LibraryBrowseRequest.revision != acceptedRequest) {
            val requested = LibraryBrowseRequest.destination
            stackJson = libraryJson.encodeToString(if (requested.section == "home") listOf(requested) else listOf(LibraryDestination(), requested))
            acceptedRequest = LibraryBrowseRequest.revision
        }
    }
    fun visit(next: LibraryDestination) { stackJson = libraryJson.encodeToString(stack + next) }
    fun back() { stackJson = libraryJson.encodeToString(if (stack.size > 1) stack.dropLast(1) else listOf(LibraryDestination())) }
    fun root(section: String) { stackJson = libraryJson.encodeToString(if (section == "home") listOf(LibraryDestination()) else listOf(LibraryDestination(), preferences.sectionDestination(section))) }
    var retry by remember { mutableIntStateOf(0) }
    var addMenu by remember(destination) { mutableStateOf(false) }
    var tagActions by remember(destination) { mutableStateOf(false) }
    var menu by remember(destination) { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf("") }
    var dialogTag by rememberSaveable { mutableStateOf("") }
    fun editFolder(path: String, action: String) {
        dialogTag = path
        dialog = action
    }
    fun updateEditedBranch(from: String, to: String) {
        val currentStack = libraryJson.decodeFromString<List<LibraryDestination>>(stackJson)
        val updated = currentStack.mapNotNull { entry ->
            if (!tagMatches(entry.tag, from)) entry
            else remapLibraryTag(entry.tag, from, to)?.let { entry.copy(tag = it, title = "") }
        }
        stackJson = libraryJson.encodeToString(updated.ifEmpty { listOf(preferences.sectionDestination(tabSection ?: "home")) })
    }
    var error by remember { mutableStateOf(false) }
    var playlistRules by remember { mutableStateOf<PlayQueue?>(null) }
    // Podcast pages and the library landing page do not consume global facets.
    // Starting the shared catalogue here used to backfill every episode during scrolling.
    val needsCatalogue = destination.section !in setOf("home", "podcast", "playlists", "folders", "folderManage", "manage") &&
        !(destination.section == "podcasts" && !destination.filter.isActive) ||
        dialog in setOf("newTag", "renameTag", "moveTag", "mergeTag", "removeTag")
    val catalogue by remember(needsCatalogue, destination.section, destination.feedId, retry) {
        if (needsCatalogue) libraryCatalogueFlow()
        else if (destination.section == "podcast") realm.query(Feed::class, "id == $0", destination.feedId).asFlow(listOf("author"))
            .map { LibraryCatalogue(feeds = it.list.toList()) }
        else kotlinx.coroutines.flow.flowOf(LibraryCatalogue())
    }.collectRealmStateWithLifecycle(LibraryCatalogue())
    val title = libraryDestinationTitle(destination)
    val details = remember { MutableStateFlow<List<Episode>>(emptyList()) }
    val saveable = rememberSaveableStateHolder()
    fun preferencesEdit(change: (LibraryBrowsePreferences) -> LibraryBrowsePreferences) { runOnIOScope { try { updateLibraryPreferences(change) } catch (_: Exception) { error = true } } }
    fun change(next: LibraryDestination) {
        stackJson = libraryJson.encodeToString(stack.dropLast(1) + next)
        if (destination.section == "music" && next.sort != destination.sort) {
            preferencesEdit { it.copy(musicSort = next.sort) }
        }
    }
    val pickFolder = rememberLibraryFolderPicker(music = destination.browsesMusic) { visit(LibraryDestination("folders")) }
    val canBrowseBack = stack.size > 1 || (tabSection == null && destination.section != "home")
    BackHandler(episodeForInfo != null || canBrowseBack) { if (episodeForInfo != null) episodeForInfo = null else back() }
    if (folderError != 0) AlertDialog(onDismissRequest = { folderError = 0 },
        text = { Text(stringResource(folderError)) },
        confirmButton = { TextButton(onClick = { folderError = 0 }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { if (folderError == R.string.folders_unavailable) TextButton(onClick = {
            folderError = 0
            visit(LibraryDestination("folderManage"))
        }) { Text(stringResource(R.string.folders_manage)) } })
    if (dialog == "url") AddMediaUrlDialog { dialog = "" }
    if (dialog == "playlist" || playlistRules != null) PlaylistEditorDialog(rules = playlistRules, initialKind = destination.browseKind) { dialog = ""; playlistRules = null }
    if (dialog == "fileTags") FileTagManagerDialog { dialog = "" }
    if (dialog == "tagColor") TagColorPickerDialog(dialogTag) { dialog = "" }
    if (dialog == "navigationShortcut") LibraryNameDialog(stringResource(R.string.navigation_shortcut_set), title, onDismiss = { dialog = "" }) { name ->
        preferencesEdit { it.pinToDrawer(LibraryPin("", name, destination)) }
        dialog = ""
    }
    if (dialog == "start") {
        val sections = listOf("home") + librarySections
        ArchiveChoiceDialog(stringResource(R.string.browse_open_to), sections.map { stringResource(librarySectionLabel(it)) },
            selectedIndex = sections.indexOf(preferences.start), onDismiss = { dialog = "" }) { index ->
            preferencesEdit { it.copy(start = sections[index]) }
            dialog = ""
        }
    }
    if (dialog in listOf("newTag", "renameTag", "moveTag", "mergeTag")) {
        val editing = dialog != "newTag"
        val initial = if (dialog == "renameTag") decodeTagSegments(dialogTag)?.last().orEmpty() else ""
        val parent = decodeTagSegments(dialogTag).orEmpty().dropLast(1)
        fun target(value: String) = if (dialog == "renameTag") encodeTagSegments(parent + normalizeTagSegment(value)) else if (!editing)
            encodeTagSegments(decodeTagSegments(dialogTag).orEmpty().ifEmpty { listOf("Tags") } + normalizeTagSegment(value)) else {
                val entered = value.trim()
                TagPath.parse(entered)?.path ?: "Tags/$entered"
            }
        LibraryNameDialog(stringResource(when (dialog) { "renameTag" -> R.string.rename; "moveTag" -> R.string.browse_move_tag; "mergeTag" -> R.string.browse_merge_tag; else -> R.string.browse_new_tag }), initial,
            hint = stringResource(if (editing) R.string.browse_tag_edit_hint else R.string.browse_tag_new_hint),
            valid = { value -> val path = target(value); catalogue.loaded && !catalogue.failed && TagPath.parse(path) != null &&
                (!editing || validTagDestination(dialogTag, path)) && (dialog != "mergeTag" || catalogue.tags.any { libraryKey(it) == libraryKey(path) }) &&
                (dialog == "mergeTag" || catalogue.tags.none { libraryKey(it) == libraryKey(path) }) }, onDismiss = { dialog = "" }) { value ->
            val path = target(value)
            val source = dialogTag
            if (!editing) preferencesEdit { it.copy(emptyTags = it.emptyTags + path) }
            else runOnIOScope { try { editLibraryTag(source, path); withContext(Dispatchers.Main) { updateEditedBranch(source, path) } } catch (_: Exception) { error = true } }
            dialog = ""
        }
    }
    if (dialog == "removeTag") AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.browse_remove_tag)) }, text = {
        Text(stringResource(R.string.browse_remove_tag_hint, tagLabel(dialogTag), (catalogue.tagCounts[libraryTagKey(dialogTag)] ?: 0)))
    }, confirmButton = { TextButton(onClick = {
        val source = dialogTag
        runOnIOScope { try { editLibraryTag(source, ""); withContext(Dispatchers.Main) { updateEditedBranch(source, "") } } catch (_: Exception) { error = true } }; dialog = ""
    }) { Text(stringResource(R.string.browse_remove_tag)) } }, dismissButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(R.string.cancel_label)) } })

    Box(Modifier.fillMaxSize()) {
        Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            TopAppBar(title = { Text(title, style = if (destination.section == "podcast") MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { if (canBrowseBack) IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.archive_back)) } else ac.mdiq.podcini.ui.compose.LibraryDrawerButton() },
                actions = {
                    if (destination.section == "music") {
                        val addMusic = stringResource(R.string.music_add)
                        val configuration = LocalConfiguration.current
                        if (configuration.screenWidthDp < 360 || configuration.fontScale > 1.3f) {
                            IconButton(onClick = { pickFolder(false) }) {
                                Icon(ImageVector.vectorResource(R.drawable.ic_folder), addMusic)
                            }
                        } else {
                            TextButton(onClick = { pickFolder(false) }) { Text(addMusic) }
                        }
                    }
                    // Creation belongs to the destination; detail views have no global add action.
                    val addLabel = when (destination.section) {
                        "home" -> R.string.library_add
                        "podcasts" -> R.string.library_add
                        "tags" -> if (destination.browseKind == null) R.string.browse_new_tag else null
                        "tag" -> if (destination.browseKind == null) R.string.browse_add_subtag else null
                        "folders", "folderManage" -> if (destination.documentId.isBlank()) R.string.folders_add else null
                        "items" -> R.string.media_add_url
                        else -> null
                    }
                    if (addLabel != null) Box {
                        IconButton(onClick = {
                            when (destination.section) {
                                "tags", "tag" -> editFolder(destination.tag, "newTag")
                                "folders", "folderManage" -> pickFolder(false)
                                "items" -> dialog = "url"
                                else -> addMenu = true
                            }
                        }) { Icon(Icons.Default.Add, stringResource(addLabel)) }
                        DropdownMenu(addMenu, { addMenu = false }) {
                            if (destination.section == "podcasts") {
                                DropdownMenuItem(text = { Text(stringResource(R.string.archive_find_podcasts)) }, onClick = {
                                    addMenu = false; openEverywhereSearch(scope = ac.mdiq.podcini.sourcing.searcher.SearchScope.Podcasts)
                                })
                                DropdownMenuItem(text = { Text(stringResource(R.string.browse_save_smart)) }, onClick = {
                                    addMenu = false
                                    playlistRules = PlayQueue().apply { smart = true; ruleBrowseFilter = destination.query().encode(); sortOrder = EpisodeSortOrder.fromCode(destination.sort) }
                                })
                                val shortcut = preferences.drawerPins().firstOrNull { it.destination == destination }
                                DropdownMenuItem(text = { Text(stringResource(if (shortcut == null) R.string.navigation_shortcut_set else R.string.navigation_shortcut_remove)) }, onClick = {
                                    addMenu = false
                                    if (shortcut == null) dialog = "navigationShortcut" else preferencesEdit { it.removeDrawerPin(shortcut.id) }
                                })
                            } else {
                                DropdownMenuItem(text = { Text(stringResource(R.string.archive_find_podcasts)) }, onClick = { addMenu = false; openEverywhereSearch(scope = ac.mdiq.podcini.sourcing.searcher.SearchScope.Podcasts) })
                                DropdownMenuItem(text = { Text(stringResource(R.string.library_add_directory)) }, onClick = { addMenu = false; pickFolder(false) })
                                DropdownMenuItem(text = { Text(stringResource(R.string.media_add_url)) }, onClick = { addMenu = false; dialog = "url" })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text(stringResource(R.string.playlist_new)) }, onClick = { addMenu = false; dialog = "playlist" })
                                DropdownMenuItem(text = { Text(stringResource(R.string.browse_new_tag)) }, onClick = { addMenu = false; editFolder(destination.tag, "newTag") })
                            }
                        }
                    }
                    if (destination.section != "podcasts" && (destination.section != "manage" || tabSection != null)) Box {
                        IconButton(onClick = { tagActions = false; menu = true }) {
                            val optionsIcon = if (destination.section in listOf("music", "playlists")) Icons.Default.MoreVert
                                else ImageVector.vectorResource(R.drawable.ic_settings)
                            Icon(optionsIcon, stringResource(R.string.context_destination_options, title))
                        }
                        DropdownMenu(menu, { menu = false }) {
                            if (tagActions) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.archive_back)) }, onClick = { tagActions = false })
                                TagFolderCommands(destination.tag) { action -> menu = false; editFolder(destination.tag, action) }
                            } else {
                                if (destination.section == "playlists") DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folder_playlist_add)) },
                                    onClick = { menu = false; pickFolder(true) })
                                if (destination.section == "folders" && destination.folderId.isNotBlank()) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folder_playlist_add)) }, onClick = {
                                        menu = false
                                        folderScope.launch {
                                            openFolderPlaylist(destination.folderId, destination.documentId.ifBlank { destination.folderId })
                                        }
                                    })
                                if (tabSection != null) DropdownMenuItem(text = { Text(stringResource(R.string.library)) },
                                    onClick = { menu = false; selectPrimary(Library, resetToRoot = true) })
                                if (destination.section == "folders") DropdownMenuItem(text = { Text(stringResource(R.string.folders_open_download)) }, onClick = {
                                    menu = false
                                    folderScope.launch { folderError = openFolder(context, if (prefs.useCustomMediaFolder) Uri.parse(prefs.customMediaUri) else null) ?: 0 }
                                })
                                if (destination.section in listOf("folders", "folderManage")) {
                                    val scanProgress by ac.mdiq.podcini.storage.library.LibraryFolders.progress.collectAsStateWithLifecycle()
                                    DropdownMenuItem(text = { Text(stringResource(R.string.folders_refresh)) }, enabled = !scanProgress.active,
                                        onClick = { menu = false; ac.mdiq.podcini.storage.library.LibraryFolders.refresh() })
                                    if (destination.section != "folderManage") DropdownMenuItem(text = { Text(stringResource(R.string.folders_manage)) },
                                        onClick = { menu = false; visit(LibraryDestination("folderManage")) })
                                }
                                if (destination.section == "podcast") {
                                    PodcastFolderMenuItem(destination.feedId, folderScope) { menu = false }
                                    DropdownMenuItem(text = { Text(stringResource(R.string.browse_podcast_details)) },
                                        onClick = { menu = false; navTo(FeedDetails(destination.feedId)) })
                                    catalogue.feeds.firstOrNull { it.id == destination.feedId }?.author?.takeIf { it.isNotBlank() }?.let { author ->
                                        DropdownMenuItem(text = { Text(author) },
                                            onClick = { menu = false; visit(LibraryDestination("creator", podcastOnly = destination.podcastOnly, creator = author)) })
                                    }
                                }
                                if (destination.section !in listOf("home", "manage", "folderManage")) {
                                    val shortcut = preferences.drawerPins().firstOrNull { it.destination == destination }
                                    DropdownMenuItem(text = { Text(stringResource(if (shortcut == null) R.string.navigation_shortcut_set else R.string.navigation_shortcut_remove)) },
                                        onClick = {
                                            menu = false
                                            if (shortcut == null) dialog = "navigationShortcut"
                                            else preferencesEdit { it.removeDrawerPin(shortcut.id) }
                                        })
                                }
                                if (destination.section !in listOf("home", "manage", "highlights", "folders", "folderManage")) {
                                    if (destination.section != "playlists" && destination.group != "playlists") DropdownMenuItem(text = { Text(stringResource(R.string.browse_save_smart)) }, onClick = {
                                        menu = false; playlistRules = PlayQueue().apply { smart = true; ruleBrowseFilter = destination.query().encode(); sortOrder = EpisodeSortOrder.fromCode(destination.sort) }
                                    })
                                }
                                if (TagPath.parse(destination.tag) != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_edit_tag_folder)) }, onClick = { tagActions = true })
                                if (destination.section == "home") {
                                    DropdownMenuItem(text = { Text(stringResource(if (preferences.homeCards) R.string.browse_show_list else R.string.browse_show_cards)) }, onClick = { menu = false; preferencesEdit { it.copy(homeCards = !it.homeCards) } })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.browse_open_to)) }, onClick = { menu = false; dialog = "start" })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.search_manage_library)) }, onClick = { menu = false; visit(LibraryDestination("manage")) })
                                }
                            }
                        }
                    }
                }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface))
        }) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val wide = maxWidth >= 840.dp
                Row(Modifier.fillMaxSize()) {
                    if (wide && tabSection == null && destination.section != "home") {
                        Column(Modifier.width(220.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                            LibraryBrowseRow(stringResource(R.string.library), onClick = { root("home") })
                            librarySections.forEach { section -> LibraryBrowseRow(stringResource(librarySectionLabel(section)), selected = (if (destination.browsesMusic) "music" else when (destination.section) { "tag" -> "tags"; "creator" -> "creators"; "album" -> "albums"; "podcast" -> "podcasts"; else -> destination.section }) == section, onClick = { root(section) }) }
                        }
                        VerticalDivider()
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (error) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.browse_save_failed), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                            IconButton(onClick = { error = false }) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                        }
                        val key = "${destination.browsesMusic}:${destination.folderId}:${destination.documentId}:${stack.size}:${destination.section}:${destination.tag}:${destination.creator}:${destination.album}:${destination.feedId}"
                        saveable.SaveableStateProvider(key) {
                            when (destination.section) {
                                "home" -> LibraryIndex(preferences, ::visit) { pickFolder(false) }
                                "folders", "folderManage" -> LibraryFoldersScreen(destination, catalogue, ::visit, details)
                                "highlights" -> SavedLibraryScreen()
                                "manage" -> LazyColumn { item { LibraryBrowseRow(stringResource(R.string.file_tags_settings), onClick = { dialog = "fileTags" }) }
                                    items(listOf("creators", "albums")) { section -> LibraryBrowseRow(stringResource(librarySectionLabel(section)), onClick = { visit(LibraryDestination(section)) }) }
                                    item { LibraryBrowseRow(stringResource(R.string.search_import_library), onClick = ::importLibrary) }
                                    item { LibraryBrowseRow(stringResource(R.string.library_add_directory), onClick = { pickFolder(false) }) }
                                    item { LibraryBrowseRow(stringResource(R.string.media_add_url), onClick = { dialog = "url" }) }
                                    item { LibraryBrowseRow(stringResource(R.string.search_podcast_settings), onClick = { feedsToSet = emptyList(); navTo(FeedsSettings) }) }
                                    item { LibraryBrowseRow(stringResource(R.string.folders_manage), onClick = { visit(LibraryDestination("folderManage")) }) }
                                }
                                else -> LibraryBrowser(destination, catalogue, ::change, ::visit, ::editFolder, { retryLibraryCatalogue(); retry++ }, details, { pickFolder(false) }, { dialog = "playlist" })
                            }
                        }
                    }
                }
            }
        }
        if (episodeForInfo != null) EpisodeScreen(episodeForInfo!!, listFlow = details, allowOpenFeed = episodeForInfo!!.feed?.isLocal != true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FirstLibraryActions(addFolder: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(librarySectionIcon("podcasts"), null, Modifier.size(32.dp))
                Text(stringResource(R.string.archive_empty_library), style = MaterialTheme.typography.headlineSmall)
                Button(onClick = { openEverywhereSearch(scope = ac.mdiq.podcini.sourcing.searcher.SearchScope.Podcasts) }) {
                    Icon(Icons.Default.Search, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.archive_find_podcasts))
                }
            }
        }
        BrowseActionRow(stringResource(R.string.browse_add_files), librarySectionIcon("folders"), addFolder)
        BrowseActionRow(stringResource(R.string.browse_import_subscriptions),
            ImageVector.vectorResource(R.drawable.baseline_import_export_24), ::importLibrary)
    }
}

@Composable
private fun LibraryIndex(preferences: LibraryBrowsePreferences, visit: (LibraryDestination) -> Unit, addFolder: () -> Unit) {
    val searchHint = stringResource(R.string.search_everywhere_hint)
    val emptyLibrary by remember {
        kotlinx.coroutines.flow.combine(realm.query(Episode::class).count().asFlow(),
            realm.query(Feed::class, "id > 1000").count().asFlow()) { episodes, feeds -> episodes == 0L && feeds == 0L }
    }.collectAsStateWithLifecycle(false)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(Modifier.widthIn(max = 840.dp).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "search") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(onClick = { openEverywhereSearch(libraryOnly = true) }, shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.weight(1f).semantics { contentDescription = searchHint }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Search, null)
                        Text(searchHint, style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (emptyLibrary) item(key = "empty-library-actions") { FirstLibraryActions(addFolder) }
        if (preferences.drawerPins().isNotEmpty()) {
            item { LibraryHeading(stringResource(R.string.navigation_shortcut_title)) }
            items(preferences.drawerPins(), key = { "shortcut:${it.id}" }) { pin ->
                LibraryBrowseRow(pin.name, icon = librarySectionIcon(pin.destination.section), destination = pin.destination, onClick = { visit(pin.destination) })
            }
        }
        item(key = "tag-folders") {
            val target = LibraryDestination("tags")
            val label = stringResource(librarySectionLabel("tags"))
            LibraryDestinationActions(target, label, { visit(target) }, Modifier.padding(horizontal = 16.dp)) { actions ->
                Surface(modifier = actions.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondary) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Icon(librarySectionIcon("tags"), null, Modifier.size(32.dp))
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.browse_tags_hint), style = MaterialTheme.typography.bodyMedium)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    }
                }
            }
        }
        if (preferences.homeCards) item(key = "category-cards") {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                // Keep labels readable on narrow windows and at enlarged system text sizes.
                val minWidth = 156.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = ((maxWidth + 12.dp) / (minWidth + 12.dp)).toInt().coerceIn(1, 3)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    librarySections.filterNot { it == "tags" }.chunked(columns).forEach { sections ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            sections.forEach { section ->
                                val target = preferences.sectionDestination(section)
                                LibraryDestinationActions(target, stringResource(librarySectionLabel(section)), { visit(target) },
                                    Modifier.weight(1f).fillMaxHeight()) { actionModifier ->
                                Card(modifier = actionModifier.fillMaxHeight().semantics { role = Role.Button },
                                    shape = MaterialTheme.shapes.large,
                                    colors = CardDefaults.cardColors(containerColor = if (section in listOf("albums", "tags", "folders")) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer)) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Icon(librarySectionIcon(section), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text(stringResource(librarySectionLabel(section)), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                                }
                            }
                        }
                    }
                }
            }
        } else items(librarySections.filterNot { it == "tags" }, key = { it }) { section ->
            LibraryBrowseRow(stringResource(librarySectionLabel(section)), stringResource(librarySectionHint(section)),
                icon = librarySectionIcon(section), destination = preferences.sectionDestination(section),
                onClick = { visit(preferences.sectionDestination(section)) })
        }
        item { HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)); LibraryBrowseRow(stringResource(R.string.search_highlights), onClick = { visit(LibraryDestination("highlights")) }) }

    }
    }
}

/** Balance spare height around the categories without spreading their individual rows apart. */
internal class LibraryIndexArrangement(private val headerCount: Int, private val categoryCount: Int) : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val spare = (totalSize - sizes.sum()).coerceAtLeast(0)
        var position = 0
        sizes.forEachIndexed { index, size ->
            if (index == headerCount) position += spare / 2
            if (index == headerCount + categoryCount) position += spare - spare / 2
            outPositions[index] = position
            position += size
        }
    }
}

@Composable
internal fun librarySectionIcon(section: String): ImageVector = ImageVector.vectorResource(when (section) {
    "folders", "folder", "folderManage" -> R.drawable.ic_folder
    "podcasts", "podcast" -> R.drawable.ic_podcast
    "creators", "creator" -> R.drawable.baseline_people_alt_24
    "albums", "album" -> R.drawable.library_album
    "tags", "tag" -> R.drawable.ic_tag
    "music" -> R.drawable.library_album
    "playlists" -> R.drawable.ic_playlist_play
    else -> R.drawable.rounded_books_movies_and_music_24
})

private fun librarySectionHint(section: String): Int = when (section) {
    "music" -> R.string.browse_music_hint
    "folders" -> R.string.folders_hint
    "podcasts" -> R.string.browse_podcasts_hint
    "creators" -> R.string.browse_creators_hint
    "albums" -> R.string.browse_albums_hint
    "tags" -> R.string.browse_tags_hint
    "playlists" -> R.string.browse_playlists_hint
    else -> R.string.browse_items_hint
}

private class LibraryResults(val media: List<Episode> = emptyList(), val podcasts: List<PodcastBrowseRow> = emptyList(),
    val albums: List<LibraryAlbum> = emptyList(), val creators: List<LibraryCreator> = emptyList(), val playlists: List<PlaylistBrowseRow> = emptyList(), val tagCounts: Map<String, Int> = emptyMap(), val failed: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryBrowser(destination: LibraryDestination, catalogue: LibraryCatalogue, change: (LibraryDestination) -> Unit,
                           visit: (LibraryDestination) -> Unit, editFolder: (String, String) -> Unit, retry: () -> Unit, details: MutableStateFlow<List<Episode>>, addFolder: () -> Unit, createPlaylist: () -> Unit) {
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    val title = libraryDestinationTitle(destination)
    val compactPodcast = destination.section == "podcast"
    val firstPageJourney = remember(destination) { if (compactPodcast) ac.mdiq.podcini.utils.PerformanceJourney("podcast.firstPage") else null }
    DisposableEffect(firstPageJourney) { onDispose { firstPageJourney?.close() } }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val collapsibleSearch = compactPodcast || destination.section in listOf("music", "podcasts")
    val showSearch = !collapsibleSearch || searchOpen || destination.filter.text.isNotEmpty()
    LaunchedEffect(searchOpen) { if (searchOpen && collapsibleSearch) searchFocus.requestFocus() }
    BackHandler(collapsibleSearch && searchOpen) { searchOpen = false; keyboard?.hide() }
    val browseCompletion by remember { appPrefsFlow!!.map { it.completionPercent }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = appPrefsFlow!!.value.completionPercent)
    val query = destination.query()
    val directPodcastList = destination.section == "podcasts" && !destination.filter.isActive
    val detail = destination.section in listOf("tag", "creator", "album", "podcast")
    val section = if (destination.section == "music") destination.group else if (detail) destination.group else destination.section
    val requiresAggregates = !compactPodcast && !directPodcastList && section != "playlists"
    var loadAttempt by remember { mutableIntStateOf(0) }
    val browsingTags = destination.section == "tag" || destination.section == "tags"
    val canJump = browsingTags || destination.section == "podcasts"
    var jumpOpen by rememberSaveable { mutableStateOf(false) }
    if (jumpOpen) {
        val tagSearch = if (section == "tags") destination.filter.text else ""
        val target = destination.copy(section = "tag", title = "", tag = "", group = "items",
            filter = if (section == "tags") destination.filter.copy(text = "") else destination.filter,
            musicOnly = destination.browsesMusic, podcastOnly = destination.podcastOnly || destination.section == "podcasts")
        TagFolderSheet(target, tagSearch, onDismiss = { jumpOpen = false }, onEdit = { path, action -> jumpOpen = false; editFolder(path, action) }) { path ->
            jumpOpen = false
            if (target.copy(tag = path) != destination) visit(target.copy(tag = path))
        }
    }
    val tagResult by produceState<LibraryResults?>(null, destination, loadAttempt) {
        value = null
        if (browsingTags) {
            val filter = destination.query().copy(scopeTag = "", descendants = destination.tag.isNotBlank() && destination.filter.descendants, text = if (section == "tags") "" else destination.filter.text)
            try {
                scopedLibraryCatalogue(filter).collect { value = LibraryResults(tagCounts = it.tagCounts) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { value = LibraryResults(failed = true) }
        }
    }
    val childTagCounts = tagResult?.tagCounts.orEmpty()
    val result by produceState<LibraryResults?>(null, destination, browseCompletion, loadAttempt) {
        value = null
        try {
            val repository = ac.mdiq.podcini.storage.library.RealmLibraryRepository(realm)
            if (section == "playlists") repository.playlists(destination.browseKind).collect { lists ->
                value = LibraryResults(playlists = lists.filter { list ->
                    (destination.tag.isBlank() || list.tags.any { tagMatches(it, destination.tag, query.descendants) }) &&
                        (query.text.isBlank() || list.displayName.contains(query.text, true)) })
            }
            else if (directPodcastList) repository.podcasts().collect { value = LibraryResults(podcasts = it) }
            else if (compactPodcast) repository.podcastEpisodes(destination, browseCompletion).collect { value = LibraryResults(media = it) }
            else if (section == "tags") value = LibraryResults()
            else if (section !in setOf("playlists", "podcasts", "creators", "albums"))
                repository.catalogueEpisodes(destination).collect { value = LibraryResults(media = it) }
            else scopedLibraryCatalogue(query).collect { scoped ->
                value = withContext(Dispatchers.Default) {
                    val current = scoped.catalogue
                    when (section) {
                        "albums" -> LibraryResults(albums = current.albums.filter { it.key in scoped.albumKeys })
                        "podcasts", "creators" -> {
                            val hasMediaRules = query.unfinished || query.downloaded || query.favourite || query.maxMinutes > 0 || query.scopeAlbum.isNotBlank()
                            val podcasts = current.feeds.filter { feed -> !feed.isLocal && feed.audioTypeSetting != Feed.AudioType.MUSIC && (feed.id in scoped.feedIds || (!hasMediaRules && query.matches(LibraryMedia(
                                feed.id, feed.title.orEmpty(), "podcast", setOf(feed.author.orEmpty()), tags = feed.tags.toSet(), feedId = feed.id)))) }
                            if (section == "podcasts") LibraryResults(podcasts = podcasts.map { it.podcastRow() }
                                .sortedWith(compareBy<PodcastBrowseRow> { libraryKey(it.title) }.thenBy { it.id }))
                            else {
                                val names = if (destination.browsesMusic) scoped.creatorKeys else scoped.creatorKeys + podcasts.map { libraryKey(it.author.orEmpty()) }
                                LibraryResults(creators = current.creators.filter { libraryKey(it.name) in names })
                            }
                        }
                        else -> LibraryResults()
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { value = LibraryResults(failed = true) }
    }
    val rows = result ?: LibraryResults()
    LaunchedEffect(ReferenceKey(rows.media)) { details.value = rows.media }
    var filterSession by rememberSaveable { mutableIntStateOf(0) }
    var selectionRequest by remember(destination) { mutableIntStateOf(0) }
    var selecting by remember(destination) { mutableStateOf(false) }
    if (filterOpen) key(filterSession) {
        val filterCatalogue by remember { libraryCatalogueFlow() }.collectRealmStateWithLifecycle(LibraryCatalogue())
        LibraryFilterEditor(query, filterCatalogue, lockKind = destination.browseKind != null, onDismiss = { filterOpen = false }) { applied ->
            val rule = applied.withoutScope()
            change(destination.copy(filter = if (destination.browseKind != null) rule.copy(kind = "all") else rule))
            filterOpen = false
        }
    }
    if (sortOpen) EpisodeSortDialog(initOrder = EpisodeSortOrder.fromCode(destination.sort),
        options = if (destination.browsesMusic) destination.musicSortOptions() else null,
        onDismiss = { sortOpen = false }) { order -> if (order != null) change(destination.copy(sort = order.code)) }
    Column(Modifier.fillMaxSize()) {
        if (compactPodcast && !selecting) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if ((compactPodcast || catalogue.loaded) && result != null && !catalogue.failed)
                pluralStringResource(R.plurals.browse_media_count, rows.media.size, rows.media.size) else "",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LibraryToolAction(stringResource(R.string.archive_filter), ImageVector.vectorResource(R.drawable.ic_filter),
                active = destination.filter.copy(text = "").isActive) { filterSession++; filterOpen = true }
            LibraryToolAction(stringResource(R.string.archive_sort), ImageVector.vectorResource(R.drawable.arrows_sort)) { sortOpen = true }
            if (rows.media.isNotEmpty()) LibraryToolAction(stringResource(R.string.bulk_select_items), Icons.Default.Check) { selectionRequest++ }
            IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) keyboard?.hide() }) {
                Icon(Icons.Default.Search, stringResource(R.string.browse_search_episodes),
                    tint = if (showSearch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (destination.section == "podcasts" && !selecting) {
            val destinations = listOf("tags", "playlists")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(destinations, key = { it }) { section ->
                    val target = if (section == "tags") destination.copy(section = "tags", group = "items", podcastOnly = true)
                        else LibraryDestination(section, podcastOnly = true)
                    val label = stringResource(librarySectionLabel(section))
                    LibraryDestinationActions(target, label, { visit(target) }) { actions ->
                        val featured = section == "tags"
                        Surface(modifier = actions, shape = MaterialTheme.shapes.large,
                            color = if (featured) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Column(Modifier.widthIn(min = 100.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(librarySectionIcon(section), null, Modifier.size(24.dp),
                                    tint = if (featured) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.primary)
                                Text(label, style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }
            }
        }
        if (destination.section == "music" && !selecting) MusicBrowseNavigation(destination, change, visit)
        if (showSearch && !selecting) {
            val playlistDestination = destination.section == "playlists"
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(destination.filter.text, { change(destination.copy(filter = destination.filter.copy(text = it))) },
                    modifier = Modifier.weight(1f).focusRequester(searchFocus), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                    placeholder = {
                        val label = when {
                            playlistDestination -> stringResource(R.string.archive_search)
                            compactPodcast -> stringResource(R.string.browse_search_episodes)
                            else -> stringResource(R.string.browse_search_within, title)
                        }
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = if (destination.filter.text.isNotEmpty()) ({
                        IconButton(onClick = { change(destination.copy(filter = destination.filter.copy(text = ""))) }) {
                            Icon(Icons.Default.Close, stringResource(R.string.browse_clear_search))
                        }
                    }) else null,
                )
                if (playlistDestination) {
                    val label = stringResource(R.string.playlist_new)
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                        tooltip = { PlainTooltip { Text(label) } },
                        state = rememberTooltipState(),
                    ) {
                        FilledIconButton(onClick = createPlaylist, modifier = Modifier.size(48.dp)) {
                            Icon(ImageVector.vectorResource(R.drawable.outline_playlist_add_24), label)
                        }
                    }
                }
            }
        }
        val showMusicModes = !selecting && section == "items" && rows.media.isNotEmpty() && !compactPodcast
        val config = LocalConfiguration.current
        val modesFitToolbar = config.screenWidthDp >= 376 && config.fontScale < 1.3f
        if (!compactPodcast && !selecting && section != "playlists") Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val count = when (section) {
                "podcasts" -> rows.podcasts.size
                "albums" -> rows.albums.size
                "creators" -> rows.creators.size
                "tags" -> null
                else -> rows.media.size
            }
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.Center) {
                if (canJump) FilledTonalButton(onClick = { jumpOpen = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Icon(librarySectionIcon("tags"), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.tag_folder_jump))
                }
                if (result != null && !rows.failed && count != null) Text(
                    pluralStringResource(when {
                        section == "items" && destination.browsesMusic -> R.plurals.music_track_count
                        section == "items" -> R.plurals.browse_media_count
                        else -> R.plurals.ux_browse_results
                    }, count, count),
                    Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (showMusicModes && modesFitToolbar) if (destination.browsesMusic) {
                    ListeningModeControls(onPanel = false, musicOnly = true) { PlayRandom(rows.media, title) }
                } else PlayRandom(rows.media, title)
            LibraryToolAction(stringResource(R.string.archive_filter), ImageVector.vectorResource(R.drawable.ic_filter),
                active = destination.filter.copy(text = "").isActive) { filterSession++; filterOpen = true }
            if (collapsibleSearch) LibraryToolAction(stringResource(R.string.browse_search_within, title), Icons.Default.Search) {
                searchOpen = !searchOpen
                if (!searchOpen) keyboard?.hide()
            }
            val canSort = section == "items" || destination.section == "album"
            val canSelect = section == "items" && rows.media.isNotEmpty()
            val canChangeLayout = section in listOf("albums", "podcasts")
            if (canSort || canSelect || canChangeLayout) {
                var toolsOpen by remember { mutableStateOf(false) }
                Box {
                    LibraryToolAction(stringResource(R.string.archive_more_library), ImageVector.vectorResource(R.drawable.arrows_sort)) { toolsOpen = true }
                    DropdownMenu(toolsOpen, { toolsOpen = false }) {
                        if (canSort) DropdownMenuItem(text = { Text(stringResource(R.string.archive_sort)) }, onClick = { toolsOpen = false; sortOpen = true })
                        if (canSelect) DropdownMenuItem(text = { Text(stringResource(R.string.bulk_select_items)) }, onClick = { toolsOpen = false; selectionRequest++ })
                        if (canChangeLayout) DropdownMenuItem(text = { Text(stringResource(if (destination.grid) R.string.browse_list_view else R.string.browse_grid_view)) },
                            onClick = { toolsOpen = false; change(destination.copy(grid = !destination.grid)) })
                    }
                }
            }
        }
        if (showMusicModes && !modesFitToolbar) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                if (destination.browsesMusic) {
                    ListeningModeControls(onPanel = false, musicOnly = true) { PlayRandom(rows.media, title) }
                } else PlayRandom(rows.media, title)
            }
        }
        if (!selecting && section != "playlists") LibraryAppliedFilters(destination.filter) { change(destination.copy(filter = it)) }
        else if (destination.filter.copy(text = "", descendants = true).isActive) Text(
            stringResource(R.string.browse_playlist_filters_paused), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val folderPaths = remember(catalogue.tags, childTagCounts, destination.browseKind, browsingTags) {
            if (!browsingTags) emptyList()
            else if (destination.browseKind == null) catalogue.tags.toList()
            else {
                val visible = childTagCounts.keys.flatMap(::tagParents).toHashSet()
                catalogue.tags.filter { libraryKey(it) in visible }
            }
        }
        val children = remember(folderPaths, destination.tag) { libraryTagChildren(folderPaths, destination.tag) }
        val header: @Composable () -> Unit = {
            if (destination.tag.isNotBlank()) {
                val ancestors = remember(destination.tag) { tagParents(libraryTagPath(destination.tag)).filterNot { it == TagKind.CUSTOM.root } }
                LazyRow(state = rememberLazyListState(initialFirstVisibleItemIndex = ancestors.size),
                    contentPadding = PaddingValues(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    item { LibraryToolAction(stringResource(R.string.browse_tag_folders), librarySectionIcon("tags")) { visit(destination.copy(section = "tags", tag = "", title = "", group = "items")) } }
                    items(ancestors, key = { it }) { path ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (path.equals(libraryTagPath(destination.tag), true)) Text(tagLeafLabel(path), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelLarge)
                            else OutlinedButton(onClick = { visit(destination.copy(section = "tag", tag = path)) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(tagLeafLabel(path)) }
                        }
                    }
                }
                val descendants = destination.filter.descendants
                Surface(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.toggleable(value = descendants, role = Role.Switch,
                        onValueChange = { change(destination.copy(filter = destination.filter.copy(descendants = it))) })
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.browse_include_nested), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Switch(checked = descendants, onCheckedChange = null)
                    }
                }
            }
            if (destination.section == "tag" && children.isNotEmpty()) {
                LibraryHeading(stringResource(R.string.browse_subtags))
                children.take(3).forEach { path -> TagBrowseRow(destination, path, childTagCounts[libraryKey(path)] ?: 0, visit, editFolder, destination.filter) }
                if (children.size > 3) BrowseActionRow(stringResource(R.string.browse_all_subtags), librarySectionIcon("tags"),
                    { visit(destination.copy(section = "tags")) }, Modifier.padding(horizontal = 16.dp))
            }
            if (destination.section == "album") catalogue.albums.firstOrNull { it.key == destination.album }?.let { album ->
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PodcastArtwork(album.image, Modifier.size(96.dp))
                    Column(Modifier.weight(1f)) { Text(album.title, style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { visit(LibraryDestination("creator", musicOnly = destination.browsesMusic, creator = album.artist.ifBlank { UNKNOWN_LIBRARY_CREATOR })) }) { Text(libraryCreatorName(album.artist)) }
                        Text(pluralStringResource(R.plurals.browse_media_count, rows.media.size, rows.media.size), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (destination.section == "creator" || (destination.section == "tag" && destination.browseKind == null)) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val groups = if (destination.section == "tag") listOf("items", "podcasts", "playlists") else if (destination.browsesMusic) listOf("items", "albums") else listOf("items", "podcasts", "albums")
                items(groups) { group -> FilterChip(destination.group == group, { change(destination.copy(group = group)) }, label = { Text(stringResource(librarySectionLabel(group))) }) }
            }
        }
        Box(Modifier.weight(1f)) {
            if (rows.failed || tagResult?.failed == true || (requiresAggregates && catalogue.failed)) ArchiveEmpty(R.string.browse_load_failed, R.string.browse_load_failed_hint, R.string.browse_retry, onAction = { loadAttempt++; retry() })
            else if ((requiresAggregates && !catalogue.loaded) || result == null || (browsingTags && tagResult == null)) Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth()); Text(stringResource(R.string.browse_loading))
            }
            else if (directPodcastList && rows.podcasts.isEmpty()) {
                ArchiveEmpty(R.string.browse_first_show_title, R.string.browse_first_podcast, R.string.archive_find_podcasts, icon = R.drawable.archive_headphones) {
                    openEverywhereSearch(scope = ac.mdiq.podcini.sourcing.searcher.SearchScope.Podcasts)
                }
            } else if (destination.section == "music" && section == "items" && !destination.filter.isActive && rows.media.isEmpty()) {
                ArchiveEmpty(R.string.browse_first_tracks_title, R.string.browse_first_music, R.string.browse_add_files, icon = R.drawable.library_album, onAction = addFolder)
            }
            else when (section) {
                "tags" -> {
                    val candidatePaths = if (destination.filter.text.isBlank()) children else {
                        val searchIndex = remember(folderPaths, destination.tag) {
                            folderPaths.filter { destination.tag.isBlank() || tagMatches(it, destination.tag) }
                                .associateWith(::tagPathSearchText)
                        }
                        remember(searchIndex, destination.filter.text) {
                            val terms = tagPathSearchTerms(destination.filter.text)
                            searchIndex.filterValues { text -> terms.all(text::contains) }.keys.toList()
                        }
                    }
                    val paths = if (destination.tag.isNotBlank() && destination.filter.descendants && destination.filter.copy(text = "").isActive) candidatePaths.filter { (childTagCounts[libraryKey(it)] ?: 0) > 0 } else candidatePaths
                    LazyColumn {
                        item { header() }
                        items(paths, key = { it }) { path -> TagBrowseRow(destination, path, childTagCounts[libraryKey(path)] ?: 0, visit, editFolder, destination.filter.copy(text = "", descendants = if (destination.tag.isBlank()) false else destination.filter.descendants), showPath = destination.filter.text.isNotBlank()) }
                        if (paths.isEmpty()) item {
                            when {
                                destination.filter.text.isNotBlank() -> TagSearchEmpty(destination.filter.text) {
                                    change(destination.copy(filter = destination.filter.copy(text = "")))
                                }
                                destination.filter.copy(text = "", descendants = true).isActive -> Column(Modifier.padding(24.dp)) {
                                    Text(stringResource(R.string.tag_filters_empty), style = MaterialTheme.typography.titleLarge)
                                    OutlinedButton(onClick = { filterSession++; filterOpen = true }) { Text(stringResource(R.string.archive_change_filters)) }
                                }
                                else -> LibraryEmptyMessage(R.string.browse_no_tags, when (destination.browseKind) {
                                    "music" -> R.string.music_tag_folder_hint
                                    "podcast" -> R.string.podcast_tag_folder_hint
                                    else -> R.string.browse_no_tags_hint
                                })
                            }
                        }
                    }
                }
                "creators" -> LazyColumn {
                    item { header() }
                    items(rows.creators, key = { libraryKey(it.name) }) { creator ->
                        val role = creator.roles.map { stringResource(when (it) { "publisher" -> R.string.browse_author_publisher; "artist" -> R.string.browse_artist; else -> R.string.browse_author }) }.joinToString(" · ")
                        val portrait = if (LocalShowMediaCovers.current && "artist" in creator.roles) ac.mdiq.podcini.storage.library.artistPortrait(creator.name) else null
                        LibraryBrowseRow(libraryCreatorName(creator.name), role, artwork = portrait,
                            destination = destination.copy(section = "creator", group = "items", musicOnly = destination.browsesMusic, creator = creator.name, filter = destination.filter.copy(text = "")),
                            onClick = { visit(destination.copy(section = "creator", group = "items", musicOnly = destination.browsesMusic, creator = creator.name, filter = destination.filter.copy(text = ""))) })
                    }
                    if (rows.creators.isEmpty()) item { LibraryEmptyMessage(R.string.browse_no_creators, R.string.browse_no_creators_hint) }
                }
                "albums", "podcasts" -> {
                    if (destination.grid) LazyVerticalGrid(GridCells.Adaptive(148.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        item(span = { GridItemSpan(maxLineSpan) }) { header() }
                        if (section == "albums") items(rows.albums, key = { it.key }) { album -> LibraryCover(album.title, libraryCreatorName(album.artist), album.image) { visit(destination.copy(section = "album", musicOnly = destination.browsesMusic, album = album.key, title = album.title, sort = 21, group = "items", filter = destination.filter.copy(text = ""))) } }
                        else items(rows.podcasts, key = { it.id }) { feed -> LibraryCover(feed.title, feed.author, feed.image) { visit(destination.copy(section = "podcast", feedId = feed.id, title = feed.title, group = "items", filter = destination.filter.copy(text = ""))) } }
                        if ((section == "albums" && rows.albums.isEmpty()) || (section == "podcasts" && rows.podcasts.isEmpty())) item(span = { GridItemSpan(maxLineSpan) }) { LibraryEmptyMessage(R.string.library_no_items, if (destination.browsesMusic) R.string.browse_music_empty_hint else R.string.browse_no_matches_hint) }
                    } else LazyColumn {
                        item { header() }
                        if (section == "albums") items(rows.albums, key = { it.key }) { album -> PodcastRow(album.title, libraryCreatorName(album.artist), album.image,
                            { visit(destination.copy(section = "album", musicOnly = destination.browsesMusic, album = album.key, title = album.title, sort = 21, group = "items", filter = destination.filter.copy(text = ""))) }) }
                        else items(rows.podcasts, key = { it.id }) { feed -> PodcastRow(feed.title, feed.author, feed.image,
                            { visit(destination.copy(section = "podcast", feedId = feed.id, title = feed.title.orEmpty(), group = "items", filter = destination.filter.copy(text = ""))) }) }
                        if ((section == "albums" && rows.albums.isEmpty()) || (section == "podcasts" && rows.podcasts.isEmpty())) item { LibraryEmptyMessage(R.string.library_no_items, if (destination.browsesMusic) R.string.browse_music_empty_hint else R.string.browse_no_matches_hint) }
                    }
                }
                "playlists" -> LazyColumn {
                    item { header() }
                    items(rows.playlists, key = { it.id }) { playlist -> LibraryBrowseRow(playlist.displayName, stringResource(if (playlist.smart) R.string.playlist_smart else if (playlist.removeWhenFinished) R.string.browse_temp_playlist else R.string.browse_permanent_playlist), onClick = { navTo(Queues(playlist.id)) }) }
                    if (rows.playlists.isEmpty()) item {
                        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (query.text.isNotBlank()) {
                                Text(stringResource(R.string.search_no_saved_playlists, query.text), style = MaterialTheme.typography.titleLarge)
                                OutlinedButton(onClick = { change(destination.copy(filter = destination.filter.copy(text = ""))) }) {
                                    Text(stringResource(R.string.browse_clear_search))
                                }
                            } else {
                                Text(stringResource(R.string.playlist_empty_library), style = MaterialTheme.typography.titleLarge)
                                Text(stringResource(R.string.playlist_empty_library_hint), style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (destination.section != "playlists") {
                                    Button(onClick = createPlaylist) { Text(stringResource(R.string.ux_playlist_create)) }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val listState = rememberLazyListState()
                    val showTrackPosition = destination.browsesMusic && rows.media.isNotEmpty() && !selecting
                    EpisodeLazyColumn(rows.media, librarySelection = true, selectionScope = destination, selectionRequest = selectionRequest,
                        showSelectionControl = false, onSelectionRequestHandled = { selectionRequest = 0 }, selectModeCB = { selecting = it },
                        lazyListState = listState, showSource = !compactPodcast, onFirstPage = { firstPageJourney?.close() },
                        trailingListPadding = if (showTrackPosition) 8.dp else 0.dp,
                        playbackOrigin = title,
                        headerContent = {
                            header()
                            if (rows.media.isEmpty() && (destination.section != "tag" || children.isEmpty()))
                                LibraryEmptyMessage(R.string.library_no_items, if (destination.browsesMusic) R.string.browse_music_empty_hint else R.string.browse_no_matches_hint)
                        })
                    if (showTrackPosition) MusicTrackScrollIndicator(listState, rows.media, destination.musicSortOrder())
                }
            }
        }
    }
}

@Composable
private fun LibraryCover(title: String, subtitle: String, image: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PodcastArtwork(image, Modifier.fillMaxWidth().aspectRatio(1f))
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TagBrowseRow(parent: LibraryDestination, path: String, count: Int, visit: (LibraryDestination) -> Unit, editFolder: (String, String) -> Unit, filter: LibraryFilter, showPath: Boolean = false) {
    val colors = rememberTagColors()
    var pickingColor by rememberSaveable(path) { mutableStateOf(false) }
    if (pickingColor) TagColorPickerDialog(path) { pickingColor = false }
    val target = parent.copy(section = "tag", tag = path, group = "items", filter = filter)
    LibraryDestinationActions(target, tagLeafLabel(path), { visit(target) }, onTagAction = { editFolder(path, it) }) { actionModifier ->
        ListItem(
            headlineContent = { Text(tagLeafLabel(path), style = MaterialTheme.typography.titleMedium) },
            leadingContent = {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(librarySectionIcon("folders"), null) }
                }
            },
            supportingContent = {
                Column {
                    if (showPath) Text(tagLabel(path), style = MaterialTheme.typography.bodySmall)
                    Text(pluralStringResource(R.plurals.browse_media_count, count, count), style = MaterialTheme.typography.bodySmall)
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TagColorButton(path, colors) { pickingColor = true }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            modifier = actionModifier.fillMaxWidth().heightIn(min = 72.dp))
    }
    HorizontalDivider(Modifier.padding(start = 76.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun BrowseActionRow(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LibraryBrowseRow(title: String, subtitle: String? = null, selected: Boolean = false, icon: ImageVector? = null,
                             artwork: String? = null, destination: LibraryDestination? = null, onClick: () -> Unit) {
    val row: @Composable (Modifier) -> Unit = { actionModifier ->
    ListItem(headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        leadingContent = artwork?.let { { PodcastArtwork(it, Modifier.size(48.dp)) } } ?: icon?.let { { Icon(it, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary) } },
        supportingContent = subtitle?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
        trailingContent = { Icon(ImageVector.vectorResource(R.drawable.baseline_arrow_right_alt_24), null) },
        colors = ListItemDefaults.colors(containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
        modifier = actionModifier.fillMaxWidth().heightIn(min = 56.dp))
    }
    if (destination != null) LibraryDestinationActions(destination, title, onClick, content = row)
    else row(Modifier.clickable(onClick = onClick))
}

@Composable
private fun LibraryHeading(title: String) { Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }

@Composable
private fun LibraryEmptyMessage(title: Int, body: Int) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable
private fun AddMediaUrlDialog(onDismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("music") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.media_add_url)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.media_title)) })
            OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.media_url)) })
            KindPicker(kind, allowAll = false) { kind = it }
        }
    }, confirmButton = { TextButton(enabled = title.isNotBlank() && (url.startsWith("https://") || url.startsWith("http://")), onClick = {
        runOnIOScope { if (realm.query(Episode::class, "downloadUrl == $0", url.trim()).first().find() == null) upsert(Episode().apply {
            id = ac.mdiq.podcini.shared.getEntityId(); this.title = title.trim(); downloadUrl = url.trim(); contentKind = kind
            mimeType = if (kind == "video") "video/mp4" else "audio/mpeg"
        }) {} }; onDismiss()
    }) { Text(stringResource(R.string.archive_add)) } }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
}
