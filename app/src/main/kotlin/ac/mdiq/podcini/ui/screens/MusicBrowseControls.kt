package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.LibraryDestination
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.*
import ac.mdiq.podcini.ui.compose.LibraryDestinationActions
import ac.mdiq.podcini.ui.compose.librarySectionLabel
import ac.mdiq.podcini.ui.compose.ReferenceKey
import ac.mdiq.podcini.storage.utils.durationStringAdapt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneOffset

internal fun LibraryDestination.musicSortOptions(): Map<EpisodeSortOrder, Int> = buildMap {
    put(EPISODE_TITLE_DESC, R.string.title)
    put(ARTIST_DESC, R.string.browse_artist)
    put(ALBUM_DESC, R.string.media_album)
    put(DATE_DESC, R.string.music_release_year)
    put(DURATION_DESC, R.string.duration)
    if (album.isNotBlank()) put(TRACK_NUMBER_DESC, R.string.track_number)
}

internal fun LibraryDestination.musicSortOrder(): EpisodeSortOrder {
    val order = EpisodeSortOrder.fromCode(sort)
    val descending = EpisodeSortOrder.fromCode(if (sort % 2 == 0) sort else sort + 1)
    return if (descending in musicSortOptions()) order else EPISODE_TITLE_ASC
}

@Composable
internal fun MusicBrowseNavigation(destination: LibraryDestination, change: (LibraryDestination) -> Unit, visit: (LibraryDestination) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val inlineShortcuts = maxWidth >= 360.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    Triple("items", R.string.browse_tracks, R.drawable.baseline_audiotrack_24),
                    Triple("creators", R.string.library_artists, R.drawable.baseline_people_alt_24),
                    Triple("albums", R.string.browse_albums, R.drawable.library_album),
                ).forEach { (group, label, icon) ->
                    val selected = destination.group == group
                    val colors = MaterialTheme.colorScheme
                    Surface(
                        selected = selected,
                        onClick = { change(destination.copy(group = group)) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        shape = MaterialTheme.shapes.small,
                        color = if (selected) colors.secondaryContainer else colors.surface,
                        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
                    ) {
                        MusicBrowseLabel(stringResource(label), ImageVector.vectorResource(icon))
                    }
                }
                if (inlineShortcuts) MusicBrowseShortcuts(destination, visit)
            }
            if (!inlineShortcuts) {
                Row(
                    Modifier.widthIn(max = 248.dp).fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MusicBrowseShortcuts(destination, visit)
                }
            }
        }
    }
}

@Composable
private fun RowScope.MusicBrowseShortcuts(destination: LibraryDestination, visit: (LibraryDestination) -> Unit) {
    listOf("tags", "playlists").forEach { section ->
        val target = if (section == "tags") destination.copy(section = section, group = "items", musicOnly = true)
            else LibraryDestination(section, musicOnly = true)
        val label = stringResource(librarySectionLabel(section))
        LibraryDestinationActions(target, label, { visit(target) }, Modifier.weight(1.15f).fillMaxHeight()) { actions ->
            Surface(
                modifier = actions.fillMaxSize(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                MusicBrowseLabel(label, librarySectionIcon(section))
            }
        }
    }
}

@Composable
private fun MusicBrowseLabel(label: String, icon: ImageVector) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun MusicTrackScrollIndicator(state: LazyListState, tracks: List<Episode>, order: EpisodeSortOrder) {
    var visible by remember { mutableStateOf(false) }
    val scrolling = state.isScrollInProgress
    LaunchedEffect(scrolling) {
        if (scrolling) visible = true
        else {
            delay(700)
            visible = false
        }
    }
    if (!visible || (!state.canScrollForward && !state.canScrollBackward)) return

    val index = (state.firstVisibleItemIndex - 1).coerceIn(tracks.indices) // The first item is the browse header.
    val track = remember(ReferenceKey(tracks), index) { tracks[index] }
    val unknown = stringResource(R.string.unknown)
    fun initial(value: String?) = value.orEmpty().trim().firstOrNull()?.uppercase() ?: "#"
    val label = when (order) {
        ARTIST_ASC, ARTIST_DESC -> initial(track.artist)
        ALBUM_ASC, ALBUM_DESC -> initial(track.album)
        DATE_ASC, DATE_DESC -> track.pubDate.takeUnless { it == 0L }
            ?.let { Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).year.toString() } ?: unknown
        TRACK_NUMBER_ASC, TRACK_NUMBER_DESC -> track.trackNumber.takeIf { it > 0 }?.toString() ?: unknown
        DURATION_ASC, DURATION_DESC -> track.duration.takeIf { it > 0 }?.let(::durationStringAdapt) ?: unknown
        else -> initial(ac.mdiq.podcini.storage.library.musicTitleKey(track.title.orEmpty()))
    }
    val railColor = MaterialTheme.colorScheme.outlineVariant
    val thumbColor = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 4.dp).clearAndSetSemantics { }) {
        val total = state.layoutInfo.totalItemsCount.coerceAtLeast(1)
        val showing = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
        val thumbHeight = (maxHeight * (showing.toFloat() / total)).coerceIn(0.dp, maxHeight)
            .coerceAtLeast(minOf(24.dp, maxHeight))
        val progress = when {
            !state.canScrollBackward -> 0f
            !state.canScrollForward -> 1f
            else -> (state.firstVisibleItemIndex.toFloat() / (total - showing).coerceAtLeast(1)).coerceIn(0f, 1f)
        }
        val thumbTop = (maxHeight - thumbHeight) * progress
        Canvas(Modifier.align(Alignment.TopEnd).fillMaxHeight().width(4.dp)) {
            drawRoundRect(railColor, cornerRadius = CornerRadius(size.width / 2))
            drawRoundRect(thumbColor, Offset(0f, thumbTop.toPx()), Size(size.width, thumbHeight.toPx()),
                CornerRadius(size.width / 2))
        }
        Surface(
            Modifier.align(Alignment.TopEnd).offset(y = thumbTop.coerceAtMost((maxHeight - 44.dp).coerceAtLeast(0.dp))).padding(end = 9.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = MaterialTheme.shapes.small,
        ) {
            Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}
