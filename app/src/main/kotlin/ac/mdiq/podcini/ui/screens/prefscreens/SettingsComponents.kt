package ac.mdiq.podcini.ui.screens.prefscreens

import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color

import ac.mdiq.podcini.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp), content = content
        )
    }
}

@Composable
internal fun SettingsSection(titleRes: Int) {
    Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() })
}

@Composable
internal fun SettingsDescription(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
internal fun SettingsAction(titleRes: Int, summaryRes: Int = 0, enabled: Boolean = true, opensPage: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) {
    SettingsAction(stringResource(titleRes), if (summaryRes == 0) null else stringResource(summaryRes), enabled = enabled, opensPage = opensPage, destructive = destructive, onClick = onClick)
}

@Composable
internal fun SettingsAction(title: String, summary: String? = null, value: String? = null, enabled: Boolean = true, opensPage: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().settingFocus(title).heightIn(min = 64.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (!enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (!value.isNullOrBlank()) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (opensPage) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun SettingsSwitch(titleRes: Int, summaryRes: Int, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().settingFocus(stringResource(titleRes)).heightIn(min = 64.dp).toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(titleRes), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (summaryRes != 0) Text(stringResource(summaryRes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@Composable
internal fun SettingsChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun SettingsCheckbox(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onCheckedChange)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun SettingsNumber(titleRes: Int, summaryRes: Int, value: Int, unit: String, min: Int = 0, max: Int = Int.MAX_VALUE, onSave: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingsAction(stringResource(titleRes), if (summaryRes == 0) null else stringResource(summaryRes),
        value = "$value $unit") { editing = true }
    if (editing) {
        var draft by rememberSaveable { mutableStateOf(value.toString()) }
        val number = draft.toIntOrNull()
        val valid = number != null && number in min..max
        fun save() { if (valid) { number?.let(onSave); editing = false } }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(stringResource(titleRes)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (summaryRes != 0) Text(stringResource(summaryRes), style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalIconButton(enabled = number != null && number > min, onClick = { draft = (number!! - 1).toString() }) {
                        Icon(painterResource(R.drawable.ic_settings_decrease), stringResource(R.string.ux_settings_decrease))
                    }
                    OutlinedTextField(value = draft, onValueChange = { draft = it }, singleLine = true,
                        modifier = Modifier.weight(1f), label = { Text(unit) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { save() }), isError = !valid)
                    FilledTonalIconButton(enabled = number != null && number < max, onClick = { draft = (number!! + 1).toString() }) {
                        Icon(Icons.Default.Add, stringResource(R.string.ux_settings_increase))
                    }
                }
                if (!valid) Text(if (max == Int.MAX_VALUE) stringResource(R.string.settings_number_min, min)
                    else stringResource(R.string.settings_number_range, min, max), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = {
            Button(enabled = valid, onClick = { save() }) { Text(stringResource(R.string.settings_save)) }
        }, dismissButton = {
            TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel_label)) }
        })
    }
}

@Composable
internal fun SettingsText(titleRes: Int, summaryRes: Int, value: String, onSave: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingsAction(stringResource(titleRes), stringResource(summaryRes), value = value) { editing = true }
    if (editing) {
        var draft by rememberSaveable { mutableStateOf(value) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(stringResource(titleRes)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(summaryRes), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(value = draft, onValueChange = { draft = it }, singleLine = true,
                    label = { Text(stringResource(titleRes)) })
            }
        }, confirmButton = {
            TextButton(onClick = { onSave(draft.trim()); editing = false }) { Text(stringResource(R.string.settings_save)) }
        }, dismissButton = {
            TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel_label)) }
        })
    }
}

@Composable
internal fun Modifier.settingFocus(title: String): Modifier {
    val target = settingsSearchTarget
    val highlighted = target != 0 && stringResource(target) == title
    val requester = remember { BringIntoViewRequester() }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(highlighted, placed) { if (highlighted && placed) requester.bringIntoView() }
    return this.bringIntoViewRequester(requester).onGloballyPositioned { placed = true }
        .background(if (highlighted) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
}
