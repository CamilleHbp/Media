package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsChoice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.Normalizer

/** A bounded, searchable single-choice list that retains the original item indexes. */
@Composable
internal fun ArchiveChoiceDialog(title: String, options: List<String>, selectedIndex: Int = -1,
    onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(options, query) {
        val term = choiceSearchText(query)
        options.indices.filter { choiceSearchText(options[it]).contains(term) }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (options.size > 7 || query.isNotEmpty()) ChoiceSearchField(query, { query = it })
            if (matches.isEmpty()) Text(stringResource(R.string.ux_no_choices), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(matches, key = { it }) { index ->
                    SettingsChoice(options[index], index == selectedIndex) { onSelect(index) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}

@Composable
internal fun ChoiceSearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = query, onValueChange = onChange, singleLine = true,
        modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search_label)) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) {
                Icon(Icons.Default.Close, stringResource(R.string.ux_clear_search))
            }
        })
}

internal fun choiceSearchText(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").lowercase(java.util.Locale.ROOT).trim()
