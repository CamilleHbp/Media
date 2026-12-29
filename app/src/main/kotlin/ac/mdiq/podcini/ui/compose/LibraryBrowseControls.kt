package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
fun LibraryDestinationActions(destination: LibraryDestination, title: String, onOpen: () -> Unit,
                              modifier: Modifier = Modifier, onTagAction: ((String) -> Unit)? = null, folderPath: String? = null, content: @Composable (Modifier) -> Unit) {
    var expanded by rememberSaveable(destination) { mutableStateOf(false) }
    val prefs by appPrefsFlow!!.collectAsStateWithLifecycle()
    val preferences = remember(prefs.libraryBrowsePreferences) { decodeBrowsePreferences(prefs.libraryBrowsePreferences) }
    val shown = preferences.drawerPins().any { it.destination == destination }
    val scope = rememberCoroutineScope()
    fun edit(change: (LibraryBrowsePreferences) -> LibraryBrowsePreferences) {
        expanded = false
        scope.launch {
            try { updateLibraryPreferences(change) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { ac.mdiq.podcini.utils.UserError.Save.report("LibraryDestinationActions", e) }
        }
    }
    Box(modifier) {
        content(Modifier.combinedClickable(onClick = onOpen, onLongClick = { expanded = true },
            onLongClickLabel = if (onTagAction != null) stringResource(R.string.settings_edit_tag_folder) else stringResource(R.string.context_destination_options, title)))
        if (expanded) {
            val pinLabel = if (shown) R.string.navigation_shortcut_remove else R.string.navigation_shortcut_set
            val togglePin = {
                edit { current ->
                    val existing = current.drawerPins().firstOrNull { it.destination == destination }
                    if (existing == null) current.pinToDrawer(LibraryPin("", title, destination)) else current.removeDrawerPin(existing.id)
                }
            }
            val open = { expanded = false; onOpen() }
            val tag = destination.tag.takeIf { destination.section == "tag" && it.isNotBlank() }
            if (tag != null || folderPath != null) {
                FolderActionsSheet(
                    title = if (tag != null) tagLeafLabel(tag) else title,
                    path = if (tag != null) tagLabel(tag) else folderPath.orEmpty(),
                    commands = if (tag != null && onTagAction != null) tagFolderCommands(tag) else emptyList(),
                    onFolderPlaylist = if (folderPath == null) null else ({
                        expanded = false
                        scope.launch { ac.mdiq.podcini.ui.screens.openFolderPlaylist(destination.folderId, destination.documentId.ifBlank { destination.folderId }) }
                        Unit
                    }),
                    pinLabel = pinLabel, onPin = togglePin, onOpen = open, onDismiss = { expanded = false },
                    onCommand = { command -> expanded = false; onTagAction?.invoke(command.key) }
                )
            } else {
                DropdownMenu(true, { expanded = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.folders_browse)) }, onClick = open)
                    DropdownMenuItem(text = { Text(stringResource(pinLabel)) }, onClick = togglePin)
                }
            }
        }
    }
}

private enum class TagCommand(val key: String, val label: Int, val icon: Int) {
    Rename("renameTag", R.string.rename, R.drawable.ic_folder_rename),
    Colour("tagColor", R.string.tag_color_title, R.drawable.ic_palette),
    Move("moveTag", R.string.browse_move_tag, R.drawable.ic_folder_move),
    Merge("mergeTag", R.string.browse_merge_tag, R.drawable.ic_merge),
    Remove("removeTag", R.string.browse_remove_tag, R.drawable.ic_delete)
}

private fun tagFolderCommands(path: String): List<TagCommand> =
    if (TagPath.parse(path) == null) listOf(TagCommand.Colour) else TagCommand.entries

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderActionsSheet(
    title: String, path: String, commands: List<TagCommand>, pinLabel: Int,
    onFolderPlaylist: (() -> Unit)?, onPin: () -> Unit, onOpen: () -> Unit, onDismiss: () -> Unit, onCommand: (TagCommand) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 16.dp),
                verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(26.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (path != title) Text(path, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            }
            HorizontalDivider()
            commands.filter { it != TagCommand.Remove }.forEach { command ->
                EpisodeActionRow(stringResource(command.label), command.icon) { onCommand(command) }
            }
            if (commands.isNotEmpty()) HorizontalDivider(Modifier.padding(horizontal = 24.dp))
            EpisodeActionRow(stringResource(R.string.folders_browse), R.drawable.ic_folder, onClick = onOpen)
            if (onFolderPlaylist != null) EpisodeActionRow(stringResource(R.string.folder_playlist_add), R.drawable.ic_playlist_play, onClick = onFolderPlaylist)
            EpisodeActionRow(stringResource(pinLabel), R.drawable.ic_push_pin, onClick = onPin)
            if (TagCommand.Remove in commands) {
                HorizontalDivider(Modifier.padding(horizontal = 24.dp))
                EpisodeActionRow(stringResource(TagCommand.Remove.label), TagCommand.Remove.icon, destructive = true) {
                    onCommand(TagCommand.Remove)
                }
            }
        }
    }
}

@Composable
internal fun TagFolderCommands(path: String, onAction: (String) -> Unit) {
    tagFolderCommands(path).forEach { command ->
        DropdownMenuItem(text = {
            Text(stringResource(command.label), color = if (command == TagCommand.Remove) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }, onClick = { onAction(command.key) })
    }
}

val librarySections = listOf("podcasts", "music", "tags", "playlists", "items", "folders")
fun librarySectionLabel(section: String): Int = when (section) {
    "music" -> R.string.library_music
    "folders" -> R.string.browse_device_folders; "folderManage" -> R.string.folders_manage
    "podcasts" -> R.string.library_podcasts; "creators" -> R.string.browse_creators
    "albums" -> R.string.browse_albums; "tags" -> R.string.browse_tag_folders
    "playlists" -> R.string.library_playlists; "items" -> R.string.search_library_media
    "highlights" -> R.string.search_highlights; "manage" -> R.string.search_manage_library
    else -> R.string.library
}

@Composable
fun libraryCreatorName(value: String): String = if (value == UNKNOWN_LIBRARY_CREATOR || value.isBlank()) stringResource(R.string.browse_unknown_creator) else value

@Composable
fun libraryDestinationTitle(destination: LibraryDestination): String = when {
    destination.section in listOf("tag", "tags") && destination.tag.isNotBlank() -> tagLeafLabel(destination.tag)
    destination.section == "creator" && destination.creator.isNotBlank() -> libraryCreatorName(destination.creator)
    destination.title.isNotBlank() -> destination.title
    else -> stringResource(librarySectionLabel(destination.section))
}

@Composable
fun LibraryAppliedFilters(filter: LibraryFilter, onChange: (LibraryFilter) -> Unit) {
    val entries = mutableListOf<Pair<String, LibraryFilter>>()
    if (filter.kind != "all") entries += libraryKindName(filter.kind) to filter.copy(kind = "all")
    if (filter.unfinished) entries += stringResource(R.string.library_unfinished) to filter.copy(unfinished = false)
    if (filter.downloaded) entries += stringResource(R.string.archive_downloads) to filter.copy(downloaded = false)
    if (filter.favourite) entries += stringResource(R.string.library_favourites) to filter.copy(favourite = false)
    if (filter.maxMinutes > 0) entries += stringResource(R.string.browse_duration_chip, filter.maxMinutes) to filter.copy(maxMinutes = 0)
    if (filter.tags.isNotEmpty()) entries += stringResource(if (filter.allTags) R.string.browse_all_tags_chip else R.string.browse_any_tags_chip,
        tagLabels(filter.tags).joinToString(", ")) to filter.copy(tags = emptyList())
    if (filter.excludedTags.isNotEmpty()) entries += stringResource(R.string.browse_excluded_chip, tagLabels(filter.excludedTags).joinToString(", ")) to filter.copy(excludedTags = emptyList())
    if (filter.creators.isNotEmpty()) entries += stringResource(R.string.browse_creators_chip, filter.creators.map { libraryCreatorName(it) }.joinToString(", ")) to filter.copy(creators = emptyList())
    if (entries.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            LibraryToolAction(stringResource(R.string.archive_clear_filters), Icons.Default.Close) {
                onChange(LibraryFilter(text = filter.text, scopeTag = filter.scopeTag, scopeCreator = filter.scopeCreator,
                    scopeAlbum = filter.scopeAlbum, scopeFeed = filter.scopeFeed))
            }
        }
        items(entries) { (label, updated) -> InputChip(true, { onChange(updated) },
            label = { Text(label, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 240.dp)) },
            trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.browse_remove_filter, label)) }) }
    }
}

@Composable
fun libraryKindName(kind: String): String = stringResource(when (kind) {
    "podcast" -> R.string.library_podcasts; "music" -> R.string.library_music; "video" -> R.string.library_videos
    "audiobook" -> R.string.browse_audiobooks; "audio" -> R.string.browse_other_audio; else -> R.string.library_items
})

@Composable
fun LibraryFilterEditor(filter: LibraryFilter, catalogue: LibraryCatalogue? = null, editTags: Boolean = true, lockKind: Boolean = false,
                        onDismiss: () -> Unit, onApply: (LibraryFilter) -> Unit) {
    val ownCatalogue = if (catalogue == null) remember { libraryCatalogueFlow() }.collectAsStateWithLifecycle(LibraryCatalogue()).value else catalogue
    var encoded by rememberSaveable(filter.encode()) { mutableStateOf(filter.encode()) }
    val draft = decodeLibraryFilter(encoded) ?: filter
    fun change(value: LibraryFilter) { encoded = value.encode() }
    var maxMinutes by rememberSaveable(filter.encode()) { mutableStateOf(filter.maxMinutes.takeIf { it > 0 }?.toString().orEmpty()) }
    val valid = maxMinutes.isBlank() || maxMinutes.toIntOrNull()?.let { it in 1..35791 } == true
    val reset = LibraryFilter(kind = if (lockKind) filter.kind else "all", scopeTag = filter.scopeTag, scopeCreator = filter.scopeCreator, scopeAlbum = filter.scopeAlbum, scopeFeed = filter.scopeFeed)
    val activeGroups = listOf(draft.text.isNotBlank(), !lockKind && draft.kind != "all", draft.unfinished || draft.downloaded || draft.favourite,
        draft.tags.isNotEmpty(), draft.excludedTags.isNotEmpty(), draft.creators.isNotEmpty(), draft.maxMinutes > 0).count { it }
    FilterEditor(stringResource(R.string.archive_filter), activeGroups = activeGroups,
        previewKey = encoded to ReferenceKey(ownCatalogue.facets), countMatches = if (ownCatalogue.loaded && !ownCatalogue.failed) ({ ownCatalogue.facets.values.count(draft::matches).toLong() }) else null,
        valid = valid, onReset = { change(reset); maxMinutes = "" }, onDismiss = { change(filter); maxMinutes = filter.maxMinutes.takeIf { it > 0 }?.toString().orEmpty(); onDismiss() }, onApply = { onApply(draft) }) {
        OutlinedTextField(draft.text, { change(draft.copy(text = it)) }, label = { Text(stringResource(R.string.library_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        FilterSection(stringResource(R.string.browse_quick_filters)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.kind != "music") FilterOption(stringResource(R.string.library_unfinished), draft.unfinished) { change(draft.copy(unfinished = !draft.unfinished)) }
                FilterOption(stringResource(R.string.archive_downloads), draft.downloaded) { change(draft.copy(downloaded = !draft.downloaded)) }
                FilterOption(stringResource(R.string.library_favourites), draft.favourite) { change(draft.copy(favourite = !draft.favourite)) }
            }
        }
        if (!lockKind) FilterSection(stringResource(R.string.browse_media_type)) {
            FilterSingleChoice(listOf("all", "podcast", "music", "audiobook", "video", "audio").map { it to libraryKindName(it) }, draft.kind) { change(draft.copy(kind = it)) }
        }
        if (editTags) LibraryTagRules(draft, ownCatalogue.tags.toList(), ::change)
        FilterExpansion(stringResource(R.string.browse_creators), filterSelectionSummary(draft.creators.map { libraryCreatorName(it) })) {
            Text(stringResource(R.string.browse_creators_any_hint), style = MaterialTheme.typography.bodySmall)
            LibraryChoiceList(ownCatalogue.creators.map { it.name to libraryCreatorName(it.name) }, draft.creators) { change(draft.copy(creators = it)) }
        }
        FilterExpansion(stringResource(R.string.browse_duration), if (draft.maxMinutes > 0) stringResource(R.string.browse_duration_chip, draft.maxMinutes) else stringResource(R.string.filter_any)) {
            OutlinedTextField(maxMinutes, { value -> maxMinutes = value; change(draft.copy(maxMinutes = value.toIntOrNull() ?: 0)) },
                label = { Text(stringResource(R.string.browse_max_minutes)) }, singleLine = true, isError = !valid,
                supportingText = { Text(stringResource(if (valid) R.string.browse_duration_hint else R.string.browse_invalid_duration)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun LibraryTagRules(draft: LibraryFilter, available: List<String>, change: (LibraryFilter) -> Unit) {
    val options = (available + draft.tags + draft.excludedTags).distinct().map { it to tagLabel(it) }
    FilterSection(stringResource(R.string.library_tags)) {
            FilterTagPicker(options, draft.tags) { change(draft.copy(tags = it)) }
            if (draft.tags.size > 1) FilterSingleChoice(listOf("any" to stringResource(R.string.browse_match_any), "all" to stringResource(R.string.browse_match_all)), if (draft.allTags) "all" else "any") { change(draft.copy(allTags = it == "all")) }
            LabelSwitch(R.string.library_include_children, draft.descendants) { change(draft.copy(descendants = it)) }
        }
    FilterExpansion(stringResource(R.string.browse_exclude_tags), filterSelectionSummary(tagLabels(draft.excludedTags))) {
            FilterTagPicker(options, draft.excludedTags) { change(draft.copy(excludedTags = it)) }
        }
}

@Composable
fun LibraryMetadataLinks(item: Episode, editTags: () -> Unit) {
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val creators = listOf(item.artist, item.feed?.author.orEmpty()).filter { it.isNotBlank() }.distinctBy(::libraryKey)
        creators.forEach { creator -> TextButton(onClick = { ac.mdiq.podcini.ui.screens.openLibrary(LibraryDestination("creator", creator = creator)) }) { Text(creator) } }
        if (item.album.isNotBlank()) TextButton(onClick = { ac.mdiq.podcini.ui.screens.openLibrary(LibraryDestination("album", album = libraryAlbumKey(item.album, item.albumArtist, item.artist), title = item.album, sort = 21)) }) { Text(item.album) }
    }
    CompactTagList(item.tags, onTagClick = { ac.mdiq.podcini.ui.screens.openLibrary(LibraryDestination("tag", tag = it)) },
        onShowAll = editTags, modifier = Modifier.padding(horizontal = 16.dp))
    TextButton(onClick = editTags, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.edit_tags)) }
    val inherited = item.feed?.tags.orEmpty().filter { it !in item.tags }
    if (inherited.isNotEmpty()) {
        var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
        Text(stringResource(R.string.browse_inherited_tags), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (expanded) {
            val colors = rememberTagColors()
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                inherited.forEach { path -> ColoredTagChip(path, colors, { ac.mdiq.podcini.ui.screens.openLibrary(LibraryDestination("tag", tag = path)) }) }
            }
            TextButton(onClick = { expanded = false }) { Text(stringResource(R.string.tag_show_less)) }
        } else CompactTagList(inherited, onTagClick = { ac.mdiq.podcini.ui.screens.openLibrary(LibraryDestination("tag", tag = it)) },
            onShowAll = { expanded = true }, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
internal fun LibraryChoiceList(options: List<Pair<String, String>>, selected: List<String>, onChange: (List<String>) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(30) }
    OutlinedTextField(search, { search = it; limit = 30 }, label = { Text(stringResource(R.string.filter_search_choices)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val results = options.filter { it.second.contains(search, true) }
    results.take(limit).forEach { (key, label) ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onChange(if (key in selected) selected - key else selected + key) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(key in selected, null); Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (results.size > limit) TextButton(onClick = { limit += 30 }) { Text(stringResource(R.string.browse_show_more)) }
    if (results.isEmpty()) Text(stringResource(R.string.filter_no_options), Modifier.padding(vertical = 12.dp))
}

@Composable
fun LibraryNameDialog(title: String, initial: String = "", hint: String? = null, valid: (String) -> Boolean = { it.isNotBlank() },
                      onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (hint != null) Text(hint)
            OutlinedTextField(value, { value = it }, label = { Text(stringResource(R.string.browse_name)) }, isError = value.isNotBlank() && !valid(value.trim()), modifier = Modifier.fillMaxWidth())
        }
    }, confirmButton = { TextButton(enabled = valid(value.trim()), onClick = { onSave(value.trim()) }) { Text(stringResource(R.string.library_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
}

/** The same compact, named tools on every library browsing surface. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryToolAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                      active: Boolean = false, onClick: () -> Unit) {
    TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState()) {
        IconButton(onClick = onClick) {
            BadgedBox(badge = { if (active) Badge(containerColor = MaterialTheme.colorScheme.primary) }) {
                Icon(icon, label, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
