package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.QueueSwitchChoice
import ac.mdiq.podcini.storage.database.pendingQueueSwitch
import ac.mdiq.podcini.storage.database.queueDialogHosts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun QueueSwitchDialog() {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) return
    DisposableEffect(Unit) {
        queueDialogHosts.incrementAndGet()
        onDispose { queueDialogHosts.decrementAndGet() }
    }
    val request by pendingQueueSwitch.collectAsStateWithLifecycle()
    val switch = request ?: return
    QueueSwitchButtons(
        title = stringResource(R.string.browse_switch_prompt),
        onDismiss = { switch.answer.complete(null) },
        onAdd = { switch.answer.complete(QueueSwitchChoice.ADD) },
        onReplace = { switch.answer.complete(QueueSwitchChoice.REPLACE) },
    )
}

@Composable
internal fun QueueSwitchButtons(title: String, onDismiss: () -> Unit, onAdd: () -> Unit, onReplace: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
                .widthIn(max = 300.dp).fillMaxWidth().semantics { paneTitle = title },
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.secondaryContainer,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.8f)),
            shadowElevation = 8.dp,
        ) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                QueueSwitchSegment(
                    R.string.queue_switch_add, colors.secondaryContainer, colors.onSecondaryContainer,
                    Modifier.weight(1.35f), onAdd,
                )
                QueueSwitchSegment(
                    R.string.replace, colors.primary, colors.onPrimary, Modifier.weight(1f), onReplace,
                )
            }
        }
    }
}

@Composable
private fun QueueSwitchSegment(label: Int, background: Color, foreground: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(modifier.fillMaxHeight(), color = background, contentColor = foreground) {
        Box(
            Modifier.heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}
