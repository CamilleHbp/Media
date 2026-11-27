package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.screens.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
fun ArchiveNavigation(rail: Boolean) {
    val prefs by appPrefsFlow!!.collectAsStateWithLifecycle()
    val saved = remember(prefs.libraryBrowsePreferences) { decodeBrowsePreferences(prefs.libraryBrowsePreferences) }
    var order by remember { mutableStateOf(saved.drawerOrder()) }
    LaunchedEffect(saved) { order = saved.drawerOrder() }
    var menu by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    val bounds = remember { mutableMapOf<String, Rect>() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val playerControls = LocalPlayerControls.current
    val current = primaryDestination()
    fun edit(change: (LibraryBrowsePreferences) -> LibraryBrowsePreferences) {
        scope.launch {
            try { updateLibraryPreferences(change) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { ac.mdiq.podcini.utils.UserError.Save.report("Drawer", e) }
        }
    }
    fun move(id: String, target: String) {
        val next = order.toMutableList()
        val index = next.indexOf(target)
        if (id != target && index >= 0 && next.remove(id)) { next.add(index, id); order = next }
    }
    BoxWithConstraints(Modifier.then(if (rail) Modifier.width(120.dp).fillMaxHeight() else Modifier.fillMaxWidth())
        .background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val scroll = rememberScrollState()
        @Composable fun item(id: String) {
            val destination = when (id) { "music" -> Music; "podcasts" -> Podcasts; "search" -> Search; else -> Listen }
            val label = stringResource(when (id) {
                "music" -> R.string.library_music; "podcasts" -> R.string.library_podcasts
                "search" -> R.string.archive_search; else -> R.string.archive_listen
            })
            val icon = ImageVector.vectorResource(when (id) {
                "music" -> R.drawable.library_album; "podcasts" -> R.drawable.ic_subscriptions
                "search" -> R.drawable.ic_search; else -> R.drawable.archive_headphones
            })
            val selected = current == destination
            val open = {
                if (destination == Listen) playerControls?.restoreDismissedPlayer()
                selectPrimary(destination, fromPrimaryNavigation = true)
            }
            val menuLabel = stringResource(R.string.navigation_reorder_tab, label)
            val earlier = stringResource(R.string.navigation_move_earlier)
            val later = stringResource(R.string.navigation_move_later)
            val moves = listOf(-1 to earlier, 1 to later).filter { (delta, _) -> order.indexOf(id) + delta in order.indices }
            fun shift(delta: Int): Boolean {
                val target = order.getOrNull(order.indexOf(id) + delta) ?: return false
                move(id, target)
                val result = order
                edit { it.copy(navigationOrder = result) }
                return true
            }
            key(id) {
                Box(Modifier.width(if (rail) 112.dp else maxWidth / order.size)
                    .onGloballyPositioned { bounds[id] = it.boundsInRoot() }) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 72.dp)
                        .background(if (dragging == id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                        .pointerInput(id, rail) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                    true to waitForUpOrCancellation()
                                }
                                if (released != null) {
                                    released.second?.let { it.consume(); open() }
                                    return@awaitEachGesture
                                }
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val origin = (bounds[id]?.topLeft ?: Offset.Zero) + down.position
                                var moved = false
                                var ended = false
                                val deadline = android.os.SystemClock.uptimeMillis() + 600
                                try {
                                    dragging = id
                                    while (!ended) {
                                        val remaining = (deadline - android.os.SystemClock.uptimeMillis()).coerceAtLeast(1)
                                        val event = if (moved) awaitPointerEvent() else withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                        if (event == null) { menu = id; break }
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        val position = (bounds[id]?.topLeft ?: Offset.Zero) + change.position
                                        if (!change.pressed) {
                                            change.consume()
                                            if (moved) { val result = order; edit { it.copy(navigationOrder = result) } }
                                            else menu = id
                                            ended = true
                                        } else {
                                            change.consume()
                                            if (moved || (position - origin).getDistance() > viewConfiguration.touchSlop) {
                                                moved = true
                                                bounds.entries.firstOrNull { it.key != id && it.key in order && it.value.contains(position) }?.let { move(id, it.key) }
                                            }
                                        }
                                    }
                                } finally { dragging = null }
                            }
                        }
                        .onKeyEvent { event ->
                            if (event.type == KeyEventType.KeyUp && event.key in listOf(Key.Enter, Key.DirectionCenter, Key.Spacebar)) { open(); true } else false
                        }.focusable()
                        .semantics(mergeDescendants = true) {
                            onClick { open(); true }
                            role = Role.Tab
                            this.selected = selected
                            contentDescription = label
                            onLongClick(menuLabel) { menu = id; true }
                            customActions = moves.map { (delta, text) -> CustomAccessibilityAction(text) { shift(delta) } }
                        }.padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box(Modifier.widthIn(max = 64.dp).fillMaxWidth().height(32.dp)
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center) {
                            Icon(icon, null, Modifier.size(24.dp), tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(label, Modifier.padding(top = 4.dp).clearAndSetSemantics { }, style = MaterialTheme.typography.labelMedium,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(menu == id, { menu = null }) {
                        moves.forEach { (delta, text) ->
                            DropdownMenuItem(text = { Text(text) }, onClick = {
                                menu = null
                                shift(delta)
                            })
                        }
                    }
                }
            }
        }
        if (rail) Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(scroll).padding(top = 16.dp)) { order.forEach { key(it) { item(it) } } }
        else Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).horizontalScroll(scroll),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { order.forEach { key(it) { item(it) } } }
    }
}
