package ac.mdiq.podcini.ui.compose

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class EpisodeDragDirection { Pending, Horizontal, Vertical }

// Once scrolling wins, horizontal drift cannot turn that gesture into a swipe.
internal fun episodeDragDirection(x: Float, y: Float, slop: Float): EpisodeDragDirection = when {
    abs(y) >= slop -> EpisodeDragDirection.Vertical
    abs(x) >= slop * 2 && abs(x) >= abs(y) * 2 -> EpisodeDragDirection.Horizontal
    else -> EpisodeDragDirection.Pending
}

@Composable
internal fun EpisodeSwipeRow(enabled: Boolean, onSwipe: (right: Boolean) -> Unit, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    val currentOnSwipe by rememberUpdatedState(onSwipe)
    val threshold = with(LocalDensity.current) { 100.dp.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var settle by remember { mutableStateOf<Job?>(null) }
    Box(Modifier.fillMaxWidth().then(if (!enabled) Modifier else Modifier.pointerInput(threshold) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                settle?.cancel()
                offset = 0f
                var direction = EpisodeDragDirection.Pending
                var released = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.count { it.pressed } > 1) break
                        if (!change.pressed) {
                            released = true
                            break
                        }
                        val displacement = change.position - down.position
                        if (direction == EpisodeDragDirection.Pending) {
                            direction = episodeDragDirection(displacement.x, displacement.y, viewConfiguration.touchSlop)
                        }
                        if (direction == EpisodeDragDirection.Vertical) break
                        if (direction == EpisodeDragDirection.Horizontal) {
                            change.consume()
                            offset = displacement.x.coerceIn(-size.width.toFloat(), size.width.toFloat())
                        }
                    }
                    if (released && direction == EpisodeDragDirection.Horizontal && abs(offset) >= threshold) {
                        currentOnSwipe(offset > 0)
                    }
                } finally {
                    // A single settling animation, never a coroutine for every pointer sample.
                    val start = offset
                    if (start != 0f) settle = scope.launch { animate(start, 0f, animationSpec = tween(180)) { value, _ -> offset = value } }
                }
            }
        } finally {
            settle?.cancel()
            offset = 0f
        }
    })) {
        Box(Modifier.graphicsLayer { translationX = offset }) { content() }
    }
}
