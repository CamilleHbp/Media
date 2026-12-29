package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.psState
import ac.mdiq.podcini.ui.screens.Queues
import ac.mdiq.podcini.ui.screens.navTo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Session context travels with the current item as it moves between the list and dock. */
@Composable
internal fun ListeningPlayerToolbar(
    modifier: Modifier = Modifier,
    playerId: Int = 0,
    onPanel: Boolean = true,
    onCollapse: (() -> Unit)? = null,
) {
    val queue by actQueueFlow.collectAsStateWithLifecycle()
    val originId = queue.linkedPlaylistId
    val sourcePlaylist by remember(originId) {
        if (originId == -1L || originId == LISTENING_QUEUE_ID) flowOf<PlayQueue?>(null)
        else realm.query(PlayQueue::class, "id == $0", originId)
            .asFlow().map { it.list.firstOrNull() }
    }.collectAsStateWithLifecycle(initialValue = null)
    val originPlaylist = sourcePlaylist?.takeIf { it.id == originId }
    val sourceName = originPlaylist?.displayName ?: queue.originName
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).then(originPlaylist?.let { playlist ->
            Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.listening_open_playlist)) { navTo(Queues(playlist.id)); psState = PSState.PartiallyExpanded }
        } ?: Modifier), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ImageVector.vectorResource(R.drawable.ic_playlist_play),
                null, Modifier.size(24.dp))
            Text(sourceName.ifBlank { stringResource(R.string.listening_queue) },
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = if (onPanel) onPlaybackPanelColor else MaterialTheme.colorScheme.primary)
        }
        if (onCollapse != null) IconButton(onClick = onCollapse, modifier = Modifier.size(48.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.baseline_arrow_downward_24),
                stringResource(R.string.listening_hide_player), Modifier.size(24.dp))
        }
    }
}

@Composable
internal fun ListeningModeControls(onPanel: Boolean = true, playerId: Int = 0, musicOnly: Boolean = false, listShuffle: (@Composable () -> Unit)? = null) {
    val queue by actQueueFlow.collectAsStateWithLifecycle()
    val entryCount by remember(queue.id) { realm.query(QueueEntry::class, "queueId == $0", queue.id).count().asFlow() }.collectAsStateWithLifecycle(initialValue = 0L)
    val player by theatres[playerId].mPlayerFlow.collectAsStateWithLifecycle()
    val repeatItem by player?.shouldRepeatFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val musicSession = if (musicOnly) {
        val current = player?.curMediaFlow?.collectAsStateWithLifecycle()?.value
        current?.libraryKind == "music"
    } else true
    val repeatMode = if (musicSession) ListeningRepeatMode.from(queue.repeatQueue, repeatItem) else ListeningRepeatMode.OFF
    var changingRepeat by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ListeningPlaybackControls(
            listShuffle = listShuffle, shuffled = musicSession && queue.unshuffledEntryIds.isNotEmpty(), repeatMode = repeatMode,
            shuffleEnabled = musicSession && (entryCount > 1 || queue.unshuffledEntryIds.isNotEmpty()),
            repeatEnabled = musicSession && player != null && !changingRepeat, onPanel = onPanel,
            onShuffle = { runOnIOScope { shuffleListeningQueue() } },
            onRepeat = {
                val activePlayer = player
                if (activePlayer != null && !changingRepeat) {
                    val nextMode = repeatMode.next()
                    changingRepeat = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { upsert(queue) { it.repeatQueue = nextMode == ListeningRepeatMode.ALL } }
                            activePlayer.setRepeat(nextMode == ListeningRepeatMode.ONE)
                        } finally { changingRepeat = false }
                    }
                }
            })
    }
}

@Composable
internal fun ListeningPlaybackControls(
    shuffled: Boolean,
    repeatMode: ListeningRepeatMode,
    repeatEnabled: Boolean = true,
    shuffleEnabled: Boolean = true,
    listShuffle: (@Composable () -> Unit)? = null,
    onPanel: Boolean = false,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
) {
    val repeatState = stringResource(when (repeatMode) {
        ListeningRepeatMode.OFF -> R.string.listening_repeat_off
        ListeningRepeatMode.ALL -> R.string.listening_repeat_all
        ListeningRepeatMode.ONE -> R.string.listening_repeat_one
    })
    val repeatAction = stringResource(when (repeatMode.next()) {
        ListeningRepeatMode.OFF -> R.string.listening_repeat_disable
        ListeningRepeatMode.ALL -> R.string.listening_repeat_all
        ListeningRepeatMode.ONE -> R.string.listening_repeat_one
    })
    val shuffleState = stringResource(if (shuffled) R.string.listening_shuffle_on else R.string.listening_shuffle_off)
    val colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
        containerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        disabledContentColor = if (onPanel) onPlaybackPanelColor.copy(alpha = 0.38f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        contentColor = if (onPanel) onPlaybackPanelColor else MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = if (onPanel) playbackControlColor else MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = if (onPanel) onPlaybackControlColor else MaterialTheme.colorScheme.onSecondaryContainer,
    )
    if (listShuffle != null) listShuffle() else FilledTonalIconToggleButton(checked = shuffled, onCheckedChange = { onShuffle() }, enabled = shuffleEnabled, colors = colors,
        modifier = Modifier.size(48.dp).semantics { stateDescription = shuffleState }) {
        Icon(ImageVector.vectorResource(R.drawable.listening_shuffle), stringResource(R.string.ui_shuffle), Modifier.size(24.dp))
    }
    FilledTonalIconToggleButton(checked = repeatMode != ListeningRepeatMode.OFF, onCheckedChange = { onRepeat() },
        enabled = repeatEnabled, colors = colors, modifier = Modifier.size(48.dp).semantics { stateDescription = repeatState }) {
        Icon(ImageVector.vectorResource(if (repeatMode == ListeningRepeatMode.ONE) R.drawable.baseline_repeat_one_24 else R.drawable.outline_repeat_24),
            repeatAction, Modifier.size(24.dp))
    }
}

