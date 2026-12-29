package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.*
import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.model.nextListeningId
import kotlinx.coroutines.flow.map
import ac.mdiq.podcini.storage.database.rewindSecs
import ac.mdiq.podcini.storage.database.fastForwardSecs
import ac.mdiq.podcini.ui.screens.actPlayerId
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.utils.durationStringAdapt
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.psState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Visible sizes share playback actions and the persisted hidden state. Hosts select by placement. */
enum class CurrentItemPlayerSize { Large, Medium }

/** Large in Listen/full-player content, medium in the dock, hidden in either placement. */
@Composable
fun CurrentItemPlayer(
    playerId: Int = 0,
    size: CurrentItemPlayerSize = CurrentItemPlayerSize.Large,
    mediaContent: (@Composable () -> Unit)? = null,
    readingLayout: Boolean = false,
    onOpenPlayer: (() -> Unit)? = { actPlayerId = playerId; psState = PSState.Expanded },
) {
    val controls = LocalPlayerControls.current ?: rememberPlayerControlsState()
    val player by theatres[playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val episode by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val item = episode ?: return
    val status by player?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
    val loading by player?.loadingFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val failed by player?.playbackErrorFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val medium = size == CurrentItemPlayerSize.Medium
    if (medium && item.libraryKind == "music" && onOpenPlayer != null) {
        if (controls.dismissedEpisodeId == item.id) return
        Surface(color = playbackPanelColor, contentColor = onPlaybackPanelColor, shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                .musicPlayerDrag(expanding = true, onPullDown = { controls.dismiss(item.id) }, onChange = onOpenPlayer)) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = stringResource(R.string.archive_open_player),
                    onClick = onOpenPlayer), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ArchiveArtwork(item, Modifier.size(48.dp))
                    Column {
                        Text(item.title ?: stringResource(R.string.archive_no_title), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.artist.ifBlank { item.albumArtist }, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                CurrentItemTransport(playerId, showModes = false, compact = true)
                IconButton(onClick = onOpenPlayer) {
                    Icon(ImageVector.vectorResource(R.drawable.baseline_arrow_upward_24), stringResource(R.string.archive_open_player))
                }
            }
        }
        return
    }
    val canDismiss = !controls.expanded && onOpenPlayer != null
    if (canDismiss && controls.dismissedEpisodeId == item.id) return
    key(item.id) {
        SwipeToDismissBox(state = rememberSwipeToDismissBoxState(), backgroundContent = {},
            gesturesEnabled = canDismiss, onDismiss = { controls.dismiss(item.id) }) {
            Surface(color = playbackPanelColor, contentColor = onPlaybackPanelColor, shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth().then(if (item.libraryKind == "music" && onOpenPlayer != null) Modifier.musicPlayerDrag(expanding = true, onChange = onOpenPlayer) else Modifier).padding(horizontal = 8.dp, vertical = 4.dp)) {
                // Compose's transition clock follows Android's animator duration scale, including zero.
                // Keep one surface throughout so the panel itself grows/shrinks without flashing away.
                AnimatedContent(
                    targetState = controls.expanded,
                    transitionSpec = {
                        val duration = if (targetState) 260 else 180
                        (fadeIn(tween(160, delayMillis = if (targetState) 60 else 0)) togetherWith
                            fadeOut(tween(90))).using(SizeTransform(clip = true) { _, _ ->
                            tween(duration, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        })
                    },
                    label = "Player visibility",
                ) { expanded ->
                    if (!expanded) {
                        ArchiveCollapsedPlayer(item, player, status == PlayerStatusSimple.PLAYING, loading, failed,
                            onPlayPause = { if (status == PlayerStatusSimple.PLAYING) player?.pause(false) else startArchivePlayback(item, player, playerId) },
                            onOpen = onOpenPlayer ?: { controls.updateExpanded(true) },
                            onExpand = { controls.updateExpanded(true) })
                    } else Column(Modifier.padding(if (medium) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (medium) 4.dp else 8.dp)) {
                        ArchivePlayerChoices()
                        if (!medium && !readingLayout) ListeningPlayerToolbar(playerId = playerId, onCollapse = { controls.updateExpanded(false) })
                        mediaContent?.invoke()
                        val openLabel = stringResource(R.string.archive_open_player)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).heightIn(min = 48.dp).then(onOpenPlayer?.let { action ->
                                Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = action)
                            } ?: Modifier), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ArchiveArtwork(item, Modifier.size(if (medium) 40.dp else if (readingLayout) 80.dp else 56.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(item.title ?: stringResource(R.string.archive_no_title), style = if (medium) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                                        maxLines = if (medium) 1 else 3, overflow = TextOverflow.Ellipsis)
                                    val source = item.artist.ifBlank { item.albumArtist }.takeIf {
                                        it.isNotBlank() && (readingLayout || item.libraryKind == "music")
                                    }
                                        ?: item.feed?.title?.takeIf(String::isNotBlank) ?: item.parentTitle?.takeIf(String::isNotBlank)
                                    if (source != null) Text(source,
                                        style = MaterialTheme.typography.bodySmall, color = onPlaybackPanelColor.copy(alpha = 0.85f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (readingLayout && item.album.isNotBlank()) Text(item.album, style = MaterialTheme.typography.bodySmall,
                                        color = onPlaybackPanelColor.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!medium && (!readingLayout || failed || loading)) Text(stringResource(if (failed) R.string.archive_playback_failed else if (loading) R.string.archive_buffering
                                        else if (status == PlayerStatusSimple.PLAYING) R.string.archive_playing else R.string.archive_paused),
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (medium) IconButton(onClick = { controls.updateExpanded(false) }, modifier = Modifier.size(48.dp)) {
                                Icon(ImageVector.vectorResource(R.drawable.baseline_arrow_downward_24),
                                    stringResource(R.string.listening_hide_player), Modifier.size(24.dp))
                            }
                        }
                        if (medium) {
                            val position = playbackPosition(player)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(durationStringAdapt(position), style = MaterialTheme.typography.labelSmall)
                                Text(durationStringAdapt(item.duration), style = MaterialTheme.typography.labelSmall)
                            }
                            LinearProgressIndicator(
                                progress = { (position.toFloat() / item.duration.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(2.dp),
                                color = playbackControlColor, trackColor = onPlaybackPanelColor.copy(alpha = 0.25f))
                        } else ArchiveSeekBar(playerId, onPanel = true)
                        CurrentItemTransport(playerId, showModes = !medium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CurrentItemTransport(playerId: Int, showModes: Boolean, prominent: Boolean = false, compact: Boolean = false) {
    val player by theatres[playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val episode by player?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val status by player?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
    val loading by player?.loadingFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val failed by player?.playbackErrorFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val queue by actQueueFlow.collectAsStateWithLifecycle()
    val entries by remember(queue.id) { realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", queue.id).asFlow().map { it.list.map { entry -> entry.id to entry.episodeId } } }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val currentEntry by player?.currentQueueEntryId?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(0L) }
    val hasNext = nextListeningId(entries.map { it.first }, currentEntry, queue.repeatQueue) != null
    val music = episode?.libraryKind == "music"
    val currentIndex = entries.indexOfFirst { it.first == currentEntry }
    val previous = entries.getOrNull(currentIndex - 1) ?: entries.lastOrNull()?.takeIf { currentIndex == 0 && queue.repeatQueue }
    val canSeek = episode != null && !loading && (player?.getDuration() ?: 0) > 0
    val playing = status == PlayerStatusSimple.PLAYING
    val transport: @Composable RowScope.() -> Unit = {
        if (music) IconButton(onClick = {
            previous?.let { (entryId, mediaId) ->
                ac.mdiq.podcini.storage.database.episodeById(mediaId)?.let { PlaybackStarter(it, entryId).start(playerId) }
            }
        }, enabled = previous != null && !loading) {
            Icon(ImageVector.vectorResource(R.drawable.baseline_skip_previous_24), stringResource(R.string.transport_previous))
        } else SeekButton(false, enabled = canSeek) { player?.seekDelta(-rewindSecs * 1000) }
        val onPlayPause: () -> Unit = {
            if (playing) player?.pause(false) else episode?.let { startArchivePlayback(it, player, playerId) }
        }
        if (compact) IconButton(onClick = onPlayPause, enabled = episode != null && !loading) {
            TransportIndicator(playing, loading, failed, Modifier.size(28.dp))
        } else FilledIconButton(onClick = onPlayPause,
            enabled = episode != null && !loading, modifier = Modifier.size(if (prominent) 72.dp else 56.dp), shape = if (prominent) androidx.compose.foundation.shape.CircleShape else MaterialTheme.shapes.extraLarge,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (prominent) MaterialTheme.colorScheme.primary else playbackControlColor, contentColor = if (prominent) MaterialTheme.colorScheme.onPrimary else onPlaybackControlColor)) {
            TransportIndicator(playing, loading, failed, Modifier.size(32.dp))
        }
        if (!music) SeekButton(true, enabled = canSeek) { player?.seekDelta(fastForwardSecs * 1000) }
        IconButton(onClick = { player?.skip(force = true) }, enabled = episode != null && !loading && hasNext, modifier = Modifier.size(48.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.ic_skip_48dp), stringResource(R.string.archive_next), Modifier.size(24.dp))
        }
    }
    if (compact) {
        Row(verticalAlignment = Alignment.CenterVertically, content = transport)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (!showModes) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically, content = transport)
        } else if (maxWidth < 352.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically, content = transport)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { ListeningModeControls(playerId = playerId) }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically, content = transport)
                VerticalDivider(Modifier.height(32.dp), color = onPlaybackPanelColor.copy(alpha = 0.3f))
                ListeningModeControls(playerId = playerId)
            }
        }
    }
}

@Composable
private fun SeekButton(forward: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val seconds = if (forward) fastForwardSecs else rewindSecs
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(ImageVector.vectorResource(if (forward) R.drawable.ic_fast_forward else R.drawable.ic_fast_rewind),
                stringResource(if (forward) R.string.archive_forward else R.string.archive_rewind, seconds), Modifier.size(24.dp))
            Text(seconds.toString(), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ArchiveCollapsedPlayer(episode: Episode, player: MediaPlayerBase?, playing: Boolean, loading: Boolean, failed: Boolean, onPlayPause: () -> Unit, onOpen: () -> Unit, onExpand: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button,
            onClickLabel = stringResource(R.string.archive_open_player), onClick = onOpen),
            verticalArrangement = Arrangement.Center) {
            Text(episode.title ?: stringResource(R.string.archive_choose_episode), style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val elapsed = durationStringAdapt(playbackPosition(player))
            val time = if (episode.duration > 0) stringResource(R.string.player_time_of_total, elapsed, durationStringAdapt(episode.duration)) else elapsed
            Text(time, style = MaterialTheme.typography.labelSmall, color = onPlaybackPanelColor.copy(alpha = 0.85f))
        }
        IconButton(onClick = onPlayPause, enabled = !loading, modifier = Modifier.size(48.dp)) {
            TransportIndicator(playing, loading, failed, Modifier.size(24.dp))
        }
        IconButton(onClick = onExpand, modifier = Modifier.size(48.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.baseline_arrow_upward_24), stringResource(R.string.listening_show_player), Modifier.size(24.dp))
        }
    }
}

@Composable
private fun TransportIndicator(playing: Boolean, loading: Boolean, failed: Boolean, modifier: Modifier) {
    if (loading) {
        val label = stringResource(R.string.archive_buffering)
        CircularProgressIndicator(modifier.semantics { contentDescription = label }, color = onPlaybackPanelColor,
            strokeWidth = 2.dp)
    } else {
        Icon(ImageVector.vectorResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_48dp),
            stringResource(if (failed) R.string.archive_retry else if (playing) R.string.archive_pause else R.string.archive_play),
            modifier)
    }
}
