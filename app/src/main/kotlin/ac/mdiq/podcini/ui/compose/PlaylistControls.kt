package ac.mdiq.podcini.ui.compose


import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EnqueueLocation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map

@Composable
fun PlaylistPickerDialog(items: List<Episode>, onDismiss: () -> Unit) {
    val playlists by remember { queuesFlow.map { it.list.filter { q -> q.id != LISTENING_QUEUE_ID && !q.smart } } }.collectAsStateWithLifecycle(initialValue = emptyList())
    var create by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    if (create) PlaylistEditorDialog(items = items, onDismiss = onDismiss)
    else AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.playlist_add)) }, text = {
        val term = choiceSearchText(query)
        val matches = if (term.isEmpty()) playlists else playlists.filter { choiceSearchText(it.displayName).contains(term) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(if (playlists.isEmpty()) R.string.episode_playlist_empty else R.string.playlist_reference_hint),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (playlists.size > 7 || query.isNotEmpty()) ChoiceSearchField(query, { query = it })
            if (playlists.isNotEmpty() && matches.isEmpty()) Text(stringResource(R.string.ux_no_choices))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(matches, key = { it.id }) { list ->
                    EpisodeActionRow(list.displayName, R.drawable.ic_playlist_play) {
                        runOnIOScope { addToQueue(items, list, EnqueueLocation.BACK) }
                        onDismiss()
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { create = true }) { Text(stringResource(R.string.playlist_new)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
}

@Composable
fun PlaylistEditorDialog(existing: PlayQueue? = null, rules: PlayQueue? = null, items: List<Episode> = emptyList(), savingQueue: Boolean = false, initialKind: String? = null, onDismiss: () -> Unit) {
    val initialName = if (savingQueue) ac.mdiq.podcini.playback.actQueueFlow.value.originName.ifBlank { stringResource(R.string.browse_saved_queue) }
        else existing?.displayName.orEmpty()
    val generation = rememberSaveable { if (savingQueue) ac.mdiq.podcini.playback.actQueueFlow.value.sessionGeneration else 0L }
    var name by rememberSaveable { mutableStateOf(initialName) }
    var smart by rememberSaveable { mutableStateOf(existing?.smart ?: (rules != null)) }
    val initialRules = existing ?: rules
    val originalFilter = decodeLibraryFilter(initialRules?.ruleBrowseFilter.orEmpty()) ?: LibraryFilter()
    val legacyTag = initialRules?.ruleTag.orEmpty()
    val mergeLegacyTag = legacyTag.isNotBlank() && originalFilter.tags.isEmpty() &&
        (originalFilter.descendants == initialRules?.ruleTagDescendants ||
            (originalFilter.excludedTags.isEmpty() && originalFilter.scopeTag.isBlank()))
    var browseRules by rememberSaveable { mutableStateOf(if (mergeLegacyTag) originalFilter.copy(tags = listOf(legacyTag), descendants = initialRules!!.ruleTagDescendants).encode() else initialRules?.ruleBrowseFilter.orEmpty()) }
    var editBrowseRules by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf(existing?.removeWhenFinished ?: savingQueue) }
    var kind by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleKind ?: initialKind ?: "all") }
    var unfinished by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleUnfinished ?: false) }
    var favourite by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleFavourite ?: false) }
    var downloaded by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleDownloaded ?: false) }
    var tag by rememberSaveable { mutableStateOf(if (mergeLegacyTag) "" else legacyTag) }
    var artist by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleArtist.orEmpty()) }
    var text by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleText.orEmpty()) }
    var descendants by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleTagDescendants ?: true) }
    var tagList by rememberSaveable { mutableStateOf(existing?.tags?.toList().orEmpty()) }
    val tags = tagList.toSet()
    var editTags by rememberSaveable { mutableStateOf(false) }
    var embedTags by rememberSaveable { mutableStateOf(false) }
    if (editTags) TagSettingDialog(TagType.Feed, tags, onDismiss = { editTags = false }, onEmbeddingChoice = { embedTags = it }) { tagList = it.toList() }
    var sourcesExpanded by rememberSaveable { mutableStateOf(false) }
    var sourceList by rememberSaveable { mutableStateOf((existing ?: rules)?.ruleFeedIds?.toList().orEmpty()) }
    val sources = sourceList.toSet()
    val feeds by remember { realm.query(Feed::class, "id > 1000").asFlow().map { it.list } }.collectAsStateWithLifecycle(initialValue = emptyList())
    val filter = decodeLibraryFilter(browseRules) ?: LibraryFilter()
    if (editBrowseRules) LibraryFilterEditor(filter, editTags = false, onDismiss = { editBrowseRules = false }) {
        browseRules = it.copy(tags = filter.tags, excludedTags = filter.excludedTags, allTags = filter.allTags, descendants = filter.descendants).encode()
        editBrowseRules = false
    }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var savedPlaylist by remember { mutableStateOf(existing) }
    val scope = rememberCoroutineScope()
    val save: () -> Unit = {
        saving = true
        saveFailed = false
        val savedName = name.trim()
        val savedRemove = remove
        val savedTags = tags
        val savedEmbedTags = embedTags
        val savedSmart = smart
        val draft = PlayQueue().apply {
            ruleKind = kind; ruleUnfinished = unfinished; ruleFavourite = favourite; ruleDownloaded = downloaded
            ruleBrowseFilter = browseRules; ruleTag = tag.trim(); ruleTagDescendants = descendants
            ruleText = text; ruleArtist = artist; ruleFeedIds.addAll(sources)
            sortOrder = (existing ?: rules)?.sortOrder ?: ac.mdiq.podcini.storage.specs.EpisodeSortOrder.DATE_DESC
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val playlist = savedPlaylist ?: if (savingQueue) saveListeningPlaylist(savedName, savedRemove, generation)
                        else createPlaylist(savedName, items, if (savedSmart) draft else null)
                    withContext(Dispatchers.Main.immediate) { savedPlaylist = playlist }
                    upsert(playlist) { q ->
                        q.name = savedName; q.removeWhenFinished = savedRemove
                        q.ruleKind = draft.ruleKind; q.ruleUnfinished = draft.ruleUnfinished; q.ruleFavourite = draft.ruleFavourite; q.ruleDownloaded = draft.ruleDownloaded
                        q.ruleBrowseFilter = draft.ruleBrowseFilter; q.ruleTag = draft.ruleTag; q.ruleTagDescendants = draft.ruleTagDescendants
                        q.ruleText = draft.ruleText; q.ruleArtist = draft.ruleArtist; q.ruleFeedIds.clear(); q.ruleFeedIds.addAll(draft.ruleFeedIds)
                        q.tags.clear(); q.tags.addAll(canonicalTags(savedTags)); q.update()
                    }
                    if (savedEmbedTags) ac.mdiq.podcini.storage.tags.MediaTagRepository.edit(playlistItems(playlist).map { it.id }, add = savedTags, librarySelection = true)
                }
                onDismiss()
            } catch (error: CancellationException) { throw error
            } catch (_: Exception) { saveFailed = true
            } finally { saving = false }
        }
    }
    if (sourcesExpanded) PlaylistSourcesDialog(feeds, sources, { sourcesExpanded = false }) { sourceList = it.toList() }
    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnBackPress = !saving, dismissOnClickOutside = !saving)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(8.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight(.94f), shape = MaterialTheme.shapes.extraLarge) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (existing == null) R.string.playlist_new else R.string.playlist_edit), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        IconButton(onClick = onDismiss, enabled = !saving) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.playlist_name)) }, singleLine = true, enabled = !saving, modifier = Modifier.fillMaxWidth())
                        if (existing == null && items.isEmpty()) FilterSingleChoice(listOf("manual" to stringResource(R.string.ux_playlist_manual), "smart" to stringResource(R.string.playlist_smart)), if (smart) "smart" else "manual") { smart = it == "smart" }
                        val folderPlaylist = !existing?.folderRootId.isNullOrBlank()
                        Text(stringResource(if (folderPlaylist) R.string.folder_playlist_hint else if (smart) R.string.ux_playlist_smart_hint else R.string.ux_playlist_manual_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (smart && !folderPlaylist) {
                            val catalogue by remember { libraryCatalogueFlow() }.collectAsStateWithLifecycle(LibraryCatalogue())
                            LibraryTagRules(filter, catalogue.tags.toList()) { browseRules = it.encode() }
                            if (tag.isNotBlank()) {
                                FilterExpansion(stringResource(R.string.library_tag_filter), tagLabel(tag)) {
                                    FilterTagPicker((catalogue.tags + tag).distinct().map { it to tagLabel(it) }, listOf(tag)) { tag = it.lastOrNull().orEmpty() }
                                    LabelSwitch(R.string.library_include_children, descendants) { descendants = it }
                                }
                            }
                            FilterSection(stringResource(R.string.browse_quick_filters)) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    FilterOption(stringResource(R.string.library_unfinished), unfinished) { unfinished = !unfinished }
                                    FilterOption(stringResource(R.string.library_favourites), favourite) { favourite = !favourite }
                                    FilterOption(stringResource(R.string.archive_downloads), downloaded) { downloaded = !downloaded }
                                }
                            }
                            if (LocalConfiguration.current.screenWidthDp < 360 || LocalConfiguration.current.fontScale > 1.2f) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(R.string.browse_media_type), style = MaterialTheme.typography.titleMedium)
                                    KindPicker(kind) { kind = it }
                                }
                            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.browse_media_type), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                KindPicker(kind) { kind = it }
                            }
                            FilterExpansion(stringResource(R.string.ux_playlist_match), listOf(text, artist).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { stringResource(R.string.filter_any) }) {
                                OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.library_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(artist, { artist = it }, label = { Text(stringResource(R.string.library_artists)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }
                            PlaylistEditorRow(stringResource(R.string.ux_playlist_sources), if (sources.isEmpty()) stringResource(R.string.ux_playlist_all_sources) else stringResource(R.string.playlist_sources, sources.size)) { sourcesExpanded = true }
                            PlaylistEditorRow(stringResource(R.string.browse_edit_rules), if (browseRules.isBlank()) stringResource(R.string.ux_playlist_more_rules) else stringResource(R.string.browse_saved_rules)) { editBrowseRules = true }
                            decodeLibraryFilter(browseRules)?.let { saved ->
                                if (saved.scopeTag.isNotBlank()) Text(saved.scopeTag.replace("/", " › "), style = MaterialTheme.typography.bodyMedium)
                                if (saved.scopeCreator.isNotBlank()) Text(libraryCreatorName(saved.scopeCreator), style = MaterialTheme.typography.bodyMedium)
                                if (saved.scopeAlbum.isNotBlank()) Text(stringResource(R.string.browse_album_rule), style = MaterialTheme.typography.bodyMedium)
                                if (saved.scopeFeed != 0L) Text(feeds.firstOrNull { it.id == saved.scopeFeed }?.title.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                                if (saved.text.isNotBlank()) Text(saved.text, style = MaterialTheme.typography.bodyMedium)
                                LibraryAppliedFilters(saved.copy(tags = emptyList(), excludedTags = emptyList())) { browseRules = it.copy(tags = saved.tags, excludedTags = saved.excludedTags, descendants = saved.descendants, allTags = saved.allTags).encode() }
                            }
                        } else if (!smart) FilterExpansion(stringResource(R.string.playlist_after_completion), stringResource(if (remove) R.string.playlist_remove_completed else R.string.playlist_keep_hint)) {
                            if (savingQueue) FilterSingleChoice(listOf("temporary" to stringResource(R.string.browse_temp_playlist),
                                "permanent" to stringResource(R.string.browse_permanent_playlist)), if (remove) "temporary" else "permanent") {
                                remove = it == "temporary"
                            } else LabelSwitch(R.string.playlist_remove_completed, remove) { remove = it }
                            Text(stringResource(if (remove) R.string.playlist_cleanup_hint else R.string.playlist_keep_hint), style = MaterialTheme.typography.bodySmall)
                        }
                        PlaylistEditorRow(stringResource(R.string.playlist_labels), tagLabels(tags).joinToString().ifBlank { stringResource(R.string.ux_playlist_tags_hint) }) { editTags = true }
                        Spacer(Modifier.height(8.dp))
                    }
                    HorizontalDivider()
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (saveFailed) Text(stringResource(R.string.ux_playlist_save_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = save, enabled = name.isNotBlank() && !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Text(stringResource(if (existing == null) R.string.ux_playlist_create else R.string.library_save))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistEditorRow(title: String, summary: String, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(summary) },
        trailingContent = { Icon(Icons.Default.KeyboardArrowRight, null) },
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick))
}

@Composable
private fun PlaylistSourcesDialog(feeds: List<Feed>, selected: Set<Long>, onDismiss: () -> Unit, onApply: (Set<Long>) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(selected.toList()) }
    val visible = feeds.filter { it.title.orEmpty().contains(query, ignoreCase = true) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.ux_playlist_sources)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.filter_search_choices)) }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(stringResource(if (chosen.isEmpty()) R.string.ux_playlist_all_sources else R.string.ux_playlist_selected_sources, chosen.size), style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(visible, key = { it.id }) { feed ->
                    Row(Modifier.fillMaxWidth().toggleable(value = feed.id in chosen, role = Role.Checkbox) { checked -> chosen = if (checked) chosen + feed.id else chosen - feed.id }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(feed.id in chosen, null)
                        Text(feed.title.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (visible.isEmpty()) item { Text(stringResource(R.string.ux_playlist_no_sources), Modifier.padding(vertical = 16.dp)) }
            }
        }
    }, confirmButton = { Button(onClick = { onApply(chosen.toSet()); onDismiss() }) { Text(stringResource(R.string.confirm_label)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
}

@Composable
fun LabelSwitch(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.weight(1f)); Switch(checked, null)
    }
}

@Composable
fun KindPicker(kind: String, allowAll: Boolean = true, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val kinds = listOf("all" to R.string.library_items, "podcast" to R.string.library_podcasts, "music" to R.string.library_music, "audiobook" to R.string.browse_audiobooks, "audio" to R.string.browse_other_audio, "video" to R.string.library_videos).filter { allowAll || it.first != "all" }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(kinds.firstOrNull { it.first == kind }?.second ?: R.string.library_items))
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.padding(start = 8.dp).size(18.dp))
        }
        DropdownMenu(expanded, { expanded = false }) { kinds.forEach { (key, label) -> DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { onChange(key); expanded = false }) } }
    }
}

@Composable
fun MediaLocationsDialog(item: Episode, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(item.libraryKind) }
    var artist by remember { mutableStateOf(item.artist) }
    var album by remember { mutableStateOf(item.album) }
    var albumArtist by remember { mutableStateOf(item.albumArtist) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val attachFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runOnIOScope { upsert(item) { if (uri.toString() !in it.playableLocations) it.additionalLocations.add(uri.toString()) } }
            onDismiss()
        }
    }
    val valid = url.startsWith("https://") || url.startsWith("http://")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.media_available_from)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item.playableLocations.forEach { location ->
                Text(location, style = MaterialTheme.typography.bodySmall)
                if (location in item.additionalLocations) TextButton(onClick = { runOnIOScope { upsert(item) { it.additionalLocations.remove(location) } }; onDismiss() }) { Text(stringResource(R.string.media_remove_location)) }
            }
            TextButton(onClick = { attachFile.launch(arrayOf("audio/*", "video/*")) }) { Text(stringResource(R.string.media_attach_file)) }
            KindPicker(kind, allowAll = false) { kind = it }
            if (kind != "video") {
                OutlinedTextField(artist, { artist = it }, label = { Text(stringResource(R.string.library_artists)) })
                OutlinedTextField(album, { album = it }, label = { Text(stringResource(R.string.media_album)) })
                OutlinedTextField(albumArtist, { albumArtist = it }, label = { Text(stringResource(R.string.browse_album_artist)) })
            }
            OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.media_add_url)) }, isError = url.isNotBlank() && !valid)
        }
    }, confirmButton = { TextButton(enabled = url.isBlank() || valid, onClick = {
        runOnIOScope { upsert(item) { it.contentKind = kind; it.artist = artist.trim(); it.album = album.trim(); it.albumArtist = albumArtist.trim(); if (valid && url !in it.playableLocations) it.additionalLocations.add(url.trim()) } }; onDismiss()
    }) { Text(stringResource(R.string.library_save)) } }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
}

@Composable
fun playlistRuleSummary(playlist: PlayQueue): String {
    if (playlist.folderRootId.isNotBlank()) return stringResource(R.string.folder_playlist_hint)
    val filter = ac.mdiq.podcini.storage.model.decodeLibraryFilter(playlist.ruleBrowseFilter)
    val parts = mutableListOf<String>()
    val kinds = listOfNotNull(playlist.ruleKind.takeIf { it != "all" }, filter?.kind?.takeIf { it != "all" }).distinct()
    kinds.forEach { parts += libraryKindName(it) }
    if (playlist.ruleUnfinished || filter?.unfinished == true) parts += stringResource(R.string.library_unfinished)
    if (playlist.ruleFavourite || filter?.favourite == true) parts += stringResource(R.string.library_favourites)
    if (playlist.ruleDownloaded || filter?.downloaded == true) parts += stringResource(R.string.archive_downloads)
    if (playlist.ruleTag.isNotBlank()) parts += stringResource(R.string.ux_rule_tag, tagLabel(playlist.ruleTag),
        stringResource(if (playlist.ruleTagDescendants) R.string.browse_including_subtags else R.string.browse_this_tag_only))
    if (playlist.ruleArtist.isNotBlank()) parts += stringResource(R.string.browse_creators_chip, playlist.ruleArtist)
    listOfNotNull(playlist.ruleText.takeIf { it.isNotBlank() }, filter?.text?.takeIf { it.isNotBlank() }).distinct().forEach {
        parts += stringResource(R.string.ux_rule_text, it)
    }
    filter?.let {
        if (it.maxMinutes > 0) parts += stringResource(R.string.browse_duration_chip, it.maxMinutes)
        if (it.tags.isNotEmpty()) parts += stringResource(if (it.allTags) R.string.browse_all_tags_chip else R.string.browse_any_tags_chip, tagLabels(it.tags).joinToString())
        if (it.excludedTags.isNotEmpty()) parts += stringResource(R.string.browse_excluded_chip, tagLabels(it.excludedTags).joinToString())
        if (it.creators.isNotEmpty()) parts += stringResource(R.string.browse_creators_chip, it.creators.joinToString())
        if (it.scopeTag.isNotBlank()) parts += stringResource(R.string.ux_rule_tag, tagLabel(it.scopeTag), stringResource(if (it.descendants) R.string.browse_including_subtags else R.string.browse_this_tag_only))
        if (it.scopeCreator.isNotBlank()) parts += stringResource(R.string.browse_creators_chip, it.scopeCreator)
        if (it.scopeAlbum.isNotBlank()) parts += stringResource(R.string.browse_album_rule)
    }
    val sourceIds = (playlist.ruleFeedIds.toList() + listOfNotNull(filter?.scopeFeed?.takeIf { it != 0L })).distinct()
    val sources = sourceIds.mapNotNull { id -> ac.mdiq.podcini.storage.database.allFeeds.firstOrNull { it.id == id }?.title }
    if (sources.isNotEmpty()) parts += stringResource(R.string.ux_rule_sources, sources.joinToString())
    return if (parts.isEmpty()) stringResource(R.string.ux_rule_all) else parts.joinToString(" · ")
}
