package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.utils.UserError
import ac.mdiq.podcini.utils.UserErrors
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map

/** Only the resumed activity presents a message. Pausing never loses the durable history. */
@Composable
fun ErrorSnackbarHost(modifier: Modifier = Modifier, onOpenNotifications: () -> Unit) {
    val host = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val openNotifications = rememberUpdatedState(onOpenNotifications)
    LaunchedEffect(lifecycle, context) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            UserErrors.pending.map { it.firstOrNull() }.distinctUntilChangedBy { it?.id }.collectLatest { notice ->
                if (notice != null) {
                    if (System.currentTimeMillis() - notice.time > 60_000) {
                        UserErrors.acknowledge(notice.id)
                        return@collectLatest
                    }
                    val kind = UserError.entries.firstOrNull { it.name == notice.kind } ?: return@collectLatest
                    val result = host.showSnackbar(
                        message = context.getString(kind.title),
                        actionLabel = context.getString(R.string.notice_view),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long
                    )
                    UserErrors.acknowledge(notice.id)
                    if (result == SnackbarResult.ActionPerformed) openNotifications.value()
                }
            }
        }
    }
    LaunchedEffect(lifecycle, context) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ac.mdiq.podcini.storage.database.queueSwitchNotices.collectLatest { generation ->
                val result = host.showSnackbar(context.getString(R.string.browse_queue_changed),
                    context.getString(R.string.undo), withDismissAction = true, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) {
                    ac.mdiq.podcini.storage.database.undoListeningQueue(generation)?.let { restored ->
                        ac.mdiq.podcini.playback.theatres[0].mPlayerFlow.value?.pause(false)
                        ac.mdiq.podcini.playback.PlaybackStarter(restored).setStartNow(false).start(0)
                    }
                }
            }
        }
    }
    LaunchedEffect(lifecycle, context) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ac.mdiq.podcini.storage.database.queueAppendNotices.collectLatest {
                host.showSnackbar(context.getString(R.string.playlist_queue_added))
            }
        }
    }
    SnackbarHost(hostState = host, modifier = modifier)
}
