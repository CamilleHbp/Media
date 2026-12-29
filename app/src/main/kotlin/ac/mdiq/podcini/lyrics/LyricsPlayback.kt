package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.playback.MediaPlayerBase
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.MotionDurationScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Ignore an isolated stale sample, but recover if the player continues from an earlier position. */
internal class LyricsClock {
    var position = -1
        private set

    private var earlierSample: Long? = null

    fun sample(milliseconds: Long, discontinuity: Boolean = false) {
        if (milliseconds !in 0..Int.MAX_VALUE.toLong()) return
        val previous = earlierSample
        if (discontinuity || milliseconds >= position ||
            (previous != null && milliseconds - previous >= 250 && position - milliseconds > 1000)) {
            position = milliseconds.toInt()
            earlierSample = null
        } else if (previous == null || milliseconds < previous) earlierSample = milliseconds
    }
}

internal class LyricPlaybackState {
    val position = mutableIntStateOf(-1)
    var seekRevision by mutableIntStateOf(0)
}

@Composable
internal fun lyricPosition(player: MediaPlayerBase?, recordingId: Long, timeline: LyricTimeline,
                          showTimeAndWords: Boolean): LyricPlaybackState {
    val result = remember(player, recordingId) { LyricPlaybackState() }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, player, recordingId, timeline, showTimeAndWords) {
        if (player == null) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            player.attachedPlayer.collectLatest { current ->
                val clock = LyricsClock()
                val wake = Channel<Unit>(Channel.CONFLATED)
                fun matches(id: String?) = player.curMediaFlow.value?.id == recordingId &&
                    id != null && (id.toLongOrNull()?.let { it == recordingId } ?: true)
                val listener = object : Player.Listener {
                    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                        if (matches(newPosition.mediaItem?.mediaId)) {
                            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
                                result.seekRevision++
                            clock.sample(newPosition.positionMs, discontinuity = true)
                            result.position.intValue = clock.position
                        }
                    }
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED,
                                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) wake.trySend(Unit)
                    }
                }
                current?.addListener(listener)
                val mediaChanges = launch { player.curMediaFlow.collect { wake.trySend(Unit) } }
                try {
                    while (isActive) {
                        val media = player.curMediaFlow.value
                        val live = matches(current?.currentMediaItem?.mediaId)
                        if (media?.id == recordingId) {
                            clock.sample((if (live) player.displayPosition() else media.position).toLong(),
                                discontinuity = !live || current?.isPlaying != true)
                            result.position.intValue = clock.position
                        } else result.position.intValue = -1
                        val position = result.position.intValue
                        val wait = if (live && current?.isPlaying == true && position >= 0) {
                            val untilCue = timeline.nextChangeAfter(position, showTimeAndWords)?.minus(position)
                            val untilSecond = if (showTimeAndWords) 1000 - position % 1000 else null
                            listOfNotNull(untilCue, untilSecond).minOrNull()?.let {
                                kotlin.math.ceil(it.toDouble() / current.playbackParameters.speed).toLong().coerceAtLeast(8)
                            }
                        } else null
                        if (wait == null) wake.receive() else withTimeoutOrNull(wait) { wake.receive() }
                    }
                } finally {
                    mediaChanges.cancel()
                    current?.removeListener(listener)
                    wake.close()
                }
            }
        }
    }
    return result
}

/** Give readers time to browse, then return to the current cue once their fling has settled. */
@Composable
internal fun rememberLyricFollow(list: LazyListState, recordingId: Long, seekRevision: Int = 0): MutableState<Boolean> {
    val follow = remember(list, recordingId, seekRevision) { mutableStateOf(true) }
    LaunchedEffect(list, recordingId, seekRevision) {
        list.interactionSource.interactions.collectLatest { interaction ->
            when (interaction) {
                is DragInteraction.Start -> follow.value = false
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    snapshotFlow { list.isScrollInProgress }.first { !it }
                    delay(4500)
                    follow.value = true
                }
            }
        }
    }
    return follow
}

/** Move once per sung cue. Audio timestamps select the destination, display frames animate the distance. */
@Composable
internal fun FollowLyricLine(list: LazyListState, timeline: LyricTimeline, active: Int, position: IntState,
                             follow: Boolean, seekRevision: Int = 0, speed: Float = 1f) {
    var previous by remember(list, timeline, position, follow, seekRevision) { mutableIntStateOf(-1) }
    LaunchedEffect(list, timeline, active, position, follow, seekRevision) {
        if (!follow || !timeline.hasTiming || (active < 0 && position.intValue < 0)) return@LaunchedEffect
        val from = previous
        previous = active
        val continued = from >= 0 && active > from &&
            (from + 1 until active).none { timeline.lines[it].start != null }
        val target = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
        if (continued && target != null && coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
            val nextCue = timeline.nextCueAfter(position.intValue)
            val remaining = ((nextCue?.minus(position.intValue) ?: 2400) / speed.coerceAtLeast(0.1f))
            val duration = (remaining * 0.42f).coerceIn(1f, 1050f).toInt()
            list.animateScrollBy(target.offset.toFloat(), tween(duration, easing = FastOutSlowInEasing))
        } else list.scrollToItem(active.coerceAtLeast(0))
    }
}

/** Mark the current lyric without changing glyph widths or rewrapping adjacent rows. */
internal fun Modifier.lyricMarker(selected: Boolean, ink: Color): Modifier = drawBehind {
    if (selected) {
        val width = 3.dp.toPx()
        val height = minOf(size.height, 16.dp.toPx())
        drawRoundRect(ink, Offset(0f, (size.height - height) / 2f), Size(width, height), CornerRadius(width / 2))
    }
}
