package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.libraryCatalogueFlow
import ac.mdiq.podcini.storage.database.retryLibraryCatalogue
import ac.mdiq.podcini.storage.database.scopedLibraryCatalogue
import ac.mdiq.podcini.storage.model.LibraryDestination
import ac.mdiq.podcini.storage.model.decodeTagSegments
import ac.mdiq.podcini.storage.model.libraryKey
import ac.mdiq.podcini.storage.model.TagKind
import ac.mdiq.podcini.storage.model.libraryTagPath
import ac.mdiq.podcini.storage.model.tagParents
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext

private data class JumpFolder(val path: String, val name: String, val parent: String, val searchText: String, val count: Int)

@Composable
internal fun tagRootLabels(): Map<String, String> =
    mapOf("Mood" to tagLabel("Mood"))

internal fun tagPathSearchText(path: String, roots: Map<String, String>): String {
    val parts = decodeTagSegments(libraryTagPath(path)).orEmpty().dropWhileRoot()
    val translatedRoot = if (path.startsWith("Mood/") || path == "Mood") roots["Mood"].orEmpty() else ""
    return choiceSearchText(parts.joinToString(" ") + " " + translatedRoot)
}

private fun List<String>.dropWhileRoot() = if (firstOrNull() == TagKind.CUSTOM.root) drop(1) else this

private val tagPathSeparators = Regex("[\\s/›]+")
internal fun tagPathSearchTerms(query: String): List<String> =
    choiceSearchText(query).split(tagPathSeparators).filter(String::isNotEmpty)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagFolderSheet(target: LibraryDestination, initialSearch: String, onDismiss: () -> Unit, onEdit: (String, String) -> Unit, onSelect: (String) -> Unit) {
    val filter = target.query()
    val browseKind = target.browseKind
    var search by rememberSaveable(initialSearch) { mutableStateOf(initialSearch) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val roots = tagRootLabels()
    val folders by produceState<List<JumpFolder>?>(null, filter, browseKind, roots, attempt) {
        value = null
        failed = false
        try {
            val source = libraryCatalogueFlow().onEach { if (it.failed) { failed = true; value = null } }
            scopedLibraryCatalogue(filter, source).collect { scoped ->
                value = withContext(Dispatchers.Default) {
                    val counts = scoped.tagCounts
                    val visible = if (browseKind == null) null else counts.keys.flatMap(::tagParents).toHashSet()
                    scoped.catalogue.tags.mapNotNull { path ->
                        val key = libraryKey(path)
                        if (visible != null && key !in visible) return@mapNotNull null
                        val parts = decodeTagSegments(path).orEmpty().dropWhileRoot().toMutableList()
                        if (parts.isEmpty()) return@mapNotNull null
                        if (path == "Mood" || path.startsWith("Mood/")) parts[0] = roots[parts[0]] ?: parts[0]
                        JumpFolder(path, parts.last(), parts.dropLast(1).joinToString(" › "),
                            tagPathSearchText(path, roots), counts[key] ?: 0)
                    }
                }
                failed = false
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    val matches = remember(folders, search) {
        val terms = tagPathSearchTerms(search)
        folders.orEmpty().filter { row -> terms.all(row.searchText::contains) }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(search) { listState.scrollToItem(0) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).imePadding().padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tag_folder_jump), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(when (browseKind) {
                        "music" -> R.string.library_music
                        "podcast" -> R.string.library_podcasts
                        else -> R.string.library
                    }), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            }
            OutlinedTextField(search, { search = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                label = { Text(stringResource(R.string.tag_folder_search)) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (search.isEmpty()) null else { { IconButton(onClick = { search = "" }) {
                    Icon(Icons.Default.Close, stringResource(R.string.browse_clear_search))
                } } })
            when {
                failed -> Column(Modifier.padding(horizontal = 20.dp)) {
                    Text(stringResource(R.string.browse_load_failed))
                    OutlinedButton(onClick = { retryLibraryCatalogue(); attempt++ }) { Text(stringResource(R.string.browse_retry)) }
                }
                folders == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                matches.isEmpty() && search.isNotBlank() -> TagSearchEmpty(search) { search = "" }
                matches.isEmpty() -> Text(stringResource(if (target.filter.copy(text = "", descendants = true).isActive || target.filter.text.isNotBlank())
                    R.string.tag_filters_empty else R.string.browse_no_tags), Modifier.padding(20.dp))
                else -> LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
                    items(matches, key = { it.path }) { folder ->
                        LibraryDestinationActions(target.copy(tag = folder.path), folder.name, { onSelect(folder.path) },
                            onTagAction = { action -> onEdit(folder.path, action) }) { actions ->
                            ListItem(modifier = actions,
                                leadingContent = { Icon(ImageVector.vectorResource(R.drawable.ic_folder), null, tint = MaterialTheme.colorScheme.primary) },
                                headlineContent = { Text(folder.name, style = MaterialTheme.typography.titleMedium) },
                                supportingContent = if (folder.parent.isEmpty()) null else { { Text(folder.parent) } },
                                trailingContent = { Text(pluralStringResource(R.plurals.browse_media_count, folder.count, folder.count), style = MaterialTheme.typography.bodySmall) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TagSearchEmpty(query: String, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.tag_folder_no_matches, query), style = MaterialTheme.typography.titleLarge)
        OutlinedButton(onClick = onClear) { Text(stringResource(R.string.browse_clear_search)) }
    }
}
