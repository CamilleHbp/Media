package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.QueueSaveChoice
import ac.mdiq.podcini.storage.database.pendingQueueSwitch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun QueueSwitchDialog() {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) return
    DisposableEffect(Unit) {
        ac.mdiq.podcini.storage.database.queueDialogHosts.incrementAndGet()
        onDispose { ac.mdiq.podcini.storage.database.queueDialogHosts.decrementAndGet() }
    }
    val request by pendingQueueSwitch.collectAsStateWithLifecycle()
    val switch = request ?: return
    key(switch) {
        val fallback = stringResource(R.string.browse_saved_queue)
        var name by rememberSaveable { mutableStateOf(switch.origin.ifBlank { fallback }) }
        var temporary by rememberSaveable { mutableStateOf(true) }
        AlertDialog(onDismissRequest = { switch.answer.complete(null) },
            title = { Text(stringResource(R.string.browse_save_prompt)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.playlist_name)) }, singleLine = true)
                    FilterSingleChoice(listOf("temporary" to stringResource(R.string.browse_temp_playlist),
                        "permanent" to stringResource(R.string.browse_permanent_playlist)), if (temporary) "temporary" else "permanent") {
                        temporary = it == "temporary"
                    }
                    Text(stringResource(if (temporary) R.string.playlist_cleanup_hint else R.string.playlist_keep_hint),
                        style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { switch.answer.complete(QueueSaveChoice(null)) }) {
                        Text(stringResource(R.string.browse_switch_without_saving))
                    }
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { switch.answer.complete(QueueSaveChoice(name.trim(), temporary)) }) {
                Text(stringResource(R.string.browse_save_switch))
            } },
            dismissButton = { TextButton(onClick = { switch.answer.complete(null) }) { Text(stringResource(R.string.cancel_label)) } })
    }
}
