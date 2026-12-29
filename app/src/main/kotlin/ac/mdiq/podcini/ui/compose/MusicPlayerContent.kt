package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.lyrics.rememberPreviewTimeline
import ac.mdiq.podcini.lyrics.LyricsPreview
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.psState
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import ac.mdiq.podcini.utils.NetworkUtils.imageLoader
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Add
import ac.mdiq.podcini.storage.model.visibleTags
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map

internal fun toggleMusicFavourite(item: Episode) {
    runOnIOScope {
        upsert(item) { it.setRating(if (it.rating >= Rating.GOOD.code) Rating.UNRATED else Rating.SUPER) }
    }
}

@Composable
internal fun MusicFavouriteButton(checked: Boolean, onToggle: () -> Unit) {
    IconToggleButton(checked = checked, onCheckedChange = { onToggle() }) {
        Icon(if (checked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            stringResource(if (checked) R.string.episode_unfavourite else R.string.episode_favourite))
    }
}

internal val LocalMusicPlayerOffset = staticCompositionLocalOf<(Float) -> Unit> { {} }

internal fun Modifier.musicPlayerDrag(expanding: Boolean, onPullDown: (() -> Unit)? = null, onChange: () -> Unit): Modifier = composed {
    var distance by remember { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val move = LocalMusicPlayerOffset.current
    draggable(rememberDraggableState {
        distance += it
        if (!expanding) move(distance.coerceAtLeast(0f))
    }, Orientation.Vertical,
        onDragStarted = { distance = 0f },
        onDragStopped = {
            if ((if (expanding) -distance else distance) >= threshold) onChange()
            else if (expanding && distance >= threshold) onPullDown?.invoke()
            if (!expanding) move(0f)
        })
}

/** Hand a downward pull to the dismiss gesture once the content reaches its scroll start. */
internal fun Modifier.swipeDownToDismiss(onDismiss: () -> Unit): Modifier = composed {
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val move by rememberUpdatedState(LocalMusicPlayerOffset.current)
    val dismiss by rememberUpdatedState(onDismiss)
    val connection = remember(threshold) {
        object : NestedScrollConnection {
            private var pull = 0f

            private fun drag(delta: Float): Offset {
                val previous = pull
                pull = (pull + delta).coerceAtLeast(0f)
                move(pull)
                return Offset(0f, pull - previous)
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (pull > 0f && source == NestedScrollSource.UserInput) drag(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f && source == NestedScrollSource.UserInput) drag(available.y) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull == 0f) return Velocity.Zero
                val shouldDismiss = pull >= threshold
                pull = 0f
                move(0f)
                if (shouldDismiss) dismiss()
                return Velocity(0f, available.y)
            }
        }
    }
    nestedScroll(connection).musicPlayerDrag(expanding = false, onChange = onDismiss)
}

private enum class PlayerTagEditor { Assigned, Browse }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MusicPlayerContent(
    item: Episode,
    playerId: Int,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    embedded: Boolean,
    onEditSong: (Long) -> Unit,
) {
    val stored by remember(item.id) {
        realm.query(Episode::class, "id == $0", item.id).first().asFlow().map { it.obj }
    }.collectAsStateWithLifecycle(initialValue = item)
    val song = stored ?: item
    var tagEditor by rememberSaveable(item.id) { mutableStateOf<PlayerTagEditor?>(null) }
    tagEditor?.let { mode ->
        MediaTagsDialog(listOf(item.id), initiallySelectedOnly = mode == PlayerTagEditor.Assigned) { tagEditor = null }
    }
    val player by theatres[playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val playerControls = LocalPlayerControls.current ?: rememberPlayerControlsState()
    val timeline = rememberPreviewTimeline(song)
    val coverWithLyrics: @Composable (Modifier, androidx.compose.ui.unit.Dp) -> Unit = { bounds, height ->
        Box(bounds.height(height).clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(ImageVector.vectorResource(R.drawable.archive_headphones), null, Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer)
            if (LocalShowMediaCovers.current) {
                AsyncImage(model = song.imageLocation(), imageLoader = imageLoader, contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            }
            if (timeline.lines.isNotEmpty()) {
                if (playerControls.showMusicLyrics) {
                    LyricsPreview(song, player, Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.80f),
                        caption = true, timeline = timeline, onOpen = onLyrics)
                }
                IconToggleButton(
                    checked = playerControls.showMusicLyrics,
                    onCheckedChange = playerControls::updateMusicLyrics,
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.65f), contentColor = Color.White,
                        checkedContainerColor = Color.White.copy(alpha = 0.92f), checkedContentColor = Color.Black
                    )
                ) {
                    Icon(ImageVector.vectorResource(if (playerControls.showMusicLyrics) R.drawable.ic_player_lyrics else R.drawable.ic_player_lyrics_off),
                        stringResource(if (playerControls.showMusicLyrics) R.string.player_hide_lyrics else R.string.player_show_lyrics))
                }
            }
            IconButton(onClick = onLyrics, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.6f), contentColor = Color.White)) {
                Icon(ImageVector.vectorResource(R.drawable.baseline_fullscreen_24), stringResource(R.string.lyrics_title))
            }

        }
    }
    val controls: @Composable () -> Unit = {
        val artist = song.artist.ifBlank { song.albumArtist }
        Row(Modifier.fillMaxWidth().then(if (embedded) Modifier else Modifier.musicPlayerDrag(false) {
            psState = PSState.PartiallyExpanded
        }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(song.title ?: stringResource(R.string.archive_no_title), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val credit = listOf(artist, song.album).filter(String::isNotBlank).joinToString(" · ")
                if (credit.isNotEmpty()) Text(credit, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (stored != null) {
                EditSongDetailsButton { onEditSong(song.id) }
                Spacer(Modifier.width(8.dp))
            }
            MusicFavouriteButton(song.rating >= Rating.GOOD.code) { toggleMusicFavourite(song) }
        }
        ArchiveSeekBar(playerId)
        CurrentItemTransport(playerId, showModes = false, prominent = true)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { tagEditor = PlayerTagEditor.Browse }) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.player_add_tags))
            }
            Spacer(Modifier.weight(1f))
            ListeningModeControls(onPanel = false, playerId = playerId)
            IconButton(onClick = onQueue) {
                Icon(ImageVector.vectorResource(R.drawable.ic_playlist_play), stringResource(R.string.listening_queue))
            }
        }
        val colors = rememberTagColors()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            visibleTags(song.tags).forEach { path ->
                key(path) {
                    ColoredTagChip(path, colors, onClick = { tagEditor = PlayerTagEditor.Assigned }, fullPath = false)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        if (maxWidth >= 580.dp && maxHeight < maxWidth) {
            val columnWidth = maxWidth / 2 - 12.dp
            val coverHeight = minOf(columnWidth, maxHeight)
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    coverWithLyrics(Modifier.width(coverHeight), coverHeight)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { ArchivePlayerChoices(); controls() }
            }
        } else {
            val coverHeight = minOf(maxWidth, (maxHeight - 256.dp).coerceAtLeast(172.dp), 520.dp)
            Column(Modifier.widthIn(max = 540.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                ArchivePlayerChoices()
                coverWithLyrics(Modifier.width(coverHeight), coverHeight)
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) { controls() }
            }
        }
    }
}
