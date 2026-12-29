package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.BuildConfig
import ac.mdiq.podcini.R
import ac.mdiq.podcini.ui.compose.ArchiveTopBar
import ac.mdiq.podcini.utils.AppDiagnostics
import ac.mdiq.podcini.utils.Loge
import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsScreen(onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var detailed by remember { mutableStateOf(context.getSharedPreferences("diagnostics", 0).getBoolean("detailed", false)) }
    fun perform(success: Int? = null, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = null
        failed = false
        scope.launch {
            try { action(); status = success }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Loge("Diagnostics", e, "Diagnostic export action failed")
                failed = true
                status = R.string.diagnostics_failed
            } finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) perform(R.string.diagnostics_saved) { AppDiagnostics.export(uri) }
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false },
        title = { Text(stringResource(R.string.diagnostics_clear)) },
        text = { Text(stringResource(R.string.diagnostics_clear_body)) },
        confirmButton = { TextButton(onClick = {
            clear = false
            perform(R.string.diagnostics_cleared) { AppDiagnostics.clear(); preview = null }
        }) { Text(stringResource(R.string.diagnostics_clear)) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text(stringResource(R.string.cancel_label)) } })
    Scaffold(contentWindowInsets = if (onBack == null) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (onBack == null) ArchiveTopBar(stringResource(R.string.diagnostics_title), back = true)
            else TopAppBar(title = { Text(stringResource(R.string.diagnostics_title)) }, navigationIcon = {
                TextButton(onClick = onBack) { Text(stringResource(R.string.close)) }
            })
        }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.diagnostics_intro), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.diagnostics_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = { perform {
                        val file = AppDiagnostics.snapshot()
                        val uri = FileProvider.getUriForFile(context, context.getString(R.string.provider_authority), file)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.diagnostics_share_subject))
                            clipData = ClipData.newRawUri("diagnostics", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.diagnostics_share)))
                    } }) { Text(stringResource(R.string.diagnostics_share)) }
                    OutlinedButton(enabled = !busy, onClick = {
                        try { save.launch("Sonobulle-logs.txt") }
                        catch (e: Exception) { failed = true; status = R.string.diagnostics_failed; Loge("Diagnostics", e, "No document picker") }
                    }) { Text(stringResource(R.string.diagnostics_save)) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(stringResource(it), color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                HorizontalDivider()
                Text(stringResource(R.string.diagnostics_collection), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.diagnostics_storage), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!BuildConfig.DEBUG) Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = detailed, role = Role.Switch,
                        onValueChange = { detailed = it; AppDiagnostics.setDetailed(it) }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.diagnostics_detailed), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.diagnostics_detailed_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = detailed, onCheckedChange = null)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(enabled = !busy, onClick = {
                        if (preview != null) preview = null
                        else perform { preview = AppDiagnostics.preview() }
                    }) { Text(stringResource(if (preview == null) R.string.diagnostics_preview else R.string.diagnostics_hide)) }
                    TextButton(enabled = !busy, onClick = { clear = true }) { Text(stringResource(R.string.diagnostics_clear)) }
                }
                if (preview != null) {
                    Text(stringResource(R.string.diagnostics_preview_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer {
                        Text(preview!!.ifBlank { context.getString(R.string.diagnostics_empty) }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
