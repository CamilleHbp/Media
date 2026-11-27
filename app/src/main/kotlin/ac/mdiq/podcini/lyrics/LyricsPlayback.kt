package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.playback.MediaPlayerBase
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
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
            (previous != null && milliseconds >= previous && position - milliseconds > 100)) {
            position = milliseconds.toInt()
            earlierSample = null
        } else earlierSample = milliseconds
    }
}

@Composable
internal fun lyricPosition(player: MediaPlayerBase?, recordingId: Long): IntState {
    val result = remember(player, recordingId) { mutableIntStateOf(-1) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, player, recordingId) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val clock = LyricsClock()
            fun matchesRecording(mediaId: String?): Boolean =
                player?.curMediaFlow?.value?.id == recordingId && mediaId != null &&
                    (mediaId.toLongOrNull()?.let { it == recordingId } ?: true)
            var attached: Player? = null
            val listener = object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    if (matchesRecording(newPosition.mediaItem?.mediaId)) {
                        clock.sample(newPosition.positionMs, discontinuity = true)
                        result.intValue = clock.position
                    }
                }
            }
            try {
                while (isActive) {
                    val current = player?.castPlayer
                    val changed = current !== attached
                    if (changed) {
                        attached?.removeListener(listener)
                        attached = current
                        current?.addListener(listener)
                    }
                    if (current != null && matchesRecording(current.currentMediaItem?.mediaId)) {
                        clock.sample(current.currentPosition, discontinuity = changed)
                        result.intValue = clock.position
                    }
                    if (current?.isPlaying == true) withFrameMillis { } else delay(50)
                }
            } finally { attached?.removeListener(listener) }
        }
    }
    return result
}

/** Place the active line at the reading position in the same layout pass as the highlight. */
@Composable
internal fun FollowLyricLine(list: LazyListState, active: Int, follow: Boolean) {
    LaunchedEffect(list, active, follow) {
        if (follow && active >= 0) list.requestScrollToItem(active)
    }
}
