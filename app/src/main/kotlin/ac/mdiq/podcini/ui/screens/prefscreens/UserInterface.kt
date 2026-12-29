package ac.mdiq.podcini.ui.screens.prefscreens

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.ui.compose.AppThemes
import ac.mdiq.podcini.ui.compose.appTheme
import ac.mdiq.podcini.ui.screens.DefaultPages
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ac.mdiq.podcini.storage.database.updateLibraryPreferences
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.model.decodeBrowsePreferences
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
fun UserInterfaceScreen() {
    val appPrefs by appPrefsFlow!!.collectAsStateWithLifecycle()

    BackHandler(enabled = true) { pfBackStack.removeLastOrNull() }

    SettingsPage {
        SettingsSection(R.string.settings_language_region)
        AppLanguageSetting()
        SettingsSection(R.string.appearance)
        val themeIndex = when (appTheme) {
            AppThemes.LIGHT -> 1
            AppThemes.DARK -> 2
            else -> 0
        }
        var showThemePicker by remember { mutableStateOf(false) }
        val themes = listOf(R.string.pref_theme_title_automatic, R.string.pref_theme_title_light, R.string.pref_theme_title_dark)
        SettingsAction(stringResource(R.string.settings_theme), value = stringResource(themes[themeIndex])) { showThemePicker = true }
        if (showThemePicker) AlertDialog(onDismissRequest = { showThemePicker = false },
            title = { Text(stringResource(R.string.settings_theme)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    themes.forEachIndexed { index, label ->
                        SettingsChoice(stringResource(label), themeIndex == index) {
                            appTheme = when (index) { 1 -> AppThemes.LIGHT; 2 -> AppThemes.DARK; else -> AppThemes.SYSTEM }
                            showThemePicker = false
                        }
                    }
                }
            }, confirmButton = {}, dismissButton = {
                TextButton(onClick = { showThemePicker = false }) { Text(stringResource(R.string.cancel_label)) }
            })
        SettingsSwitch(R.string.pref_dynamic_theme_title, R.string.pref_dynamic_theme_message, appPrefs.useDynamicThemes) {
            upsertBlk(appPrefs) { p-> p.useDynamicThemes = it } }
        if (themeIndex != 1) SettingsSwitch(R.string.pref_black_theme_title, R.string.pref_black_theme_message, appPrefs.themeBlack) {
            upsertBlk(appPrefs) { p-> p.themeBlack = it } }
        SettingsSwitch(R.string.show_media_covers, R.string.show_media_covers_summary, !appPrefs.hideMediaCovers) { show ->
            upsertBlk(appPrefs) { it.hideMediaCovers = !show }
        }
        SettingsSwitch(R.string.pref_episode_cover_title, R.string.pref_episode_cover_summary, appPrefs.useEpisodeCover, enabled = !appPrefs.hideMediaCovers) {
            upsertBlk(appPrefs) { p-> p.useEpisodeCover = it } }
        SettingsSection(R.string.settings_navigation)
        LibraryNavigationShortcutSetting()
        var showDefaultPageOptions by remember { mutableStateOf(false) }
        SettingsAction(stringResource(R.string.pref_default_page), stringResource(R.string.pref_default_page_sum),
            value = if (appAttribsFlow!!.collectAsStateWithLifecycle().value.restoreLastScreen) stringResource(R.string.restore_on_start)
                else DefaultPages.entries.firstOrNull { it.name == appPrefs.defaultPage }?.let { stringResource(it.res) }) { showDefaultPageOptions = true }
        if (showDefaultPageOptions) {
            var tempSelectedOption by remember { mutableStateOf(appPrefs.defaultPage) }
            var restore by remember { mutableStateOf(appAttribsFlow!!.value.restoreLastScreen) }
            AlertDialog(onDismissRequest = { showDefaultPageOptions = false },
                title = { Text(stringResource(R.string.pref_default_page), style = MaterialTheme.typography.titleLarge) },
                text = {
                    Column {
                        SettingsCheckbox(stringResource(R.string.restore_on_start), restore) { restore = it }
                        if (!restore) Column(Modifier.selectableGroup()) {
                            DefaultPages.entries.forEach { option ->
                                SettingsChoice(stringResource(option.res), tempSelectedOption == option.name) { tempSelectedOption = option.name }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        upsertBlk(appPrefs) { it.defaultPage = tempSelectedOption }
                        upsertBlk(appAttribsFlow!!.value) { it.restoreLastScreen = restore }
                        showDefaultPageOptions = false
                    }) { Text(text = stringResource(R.string.OK)) }
                },
                dismissButton = { TextButton(onClick = { showDefaultPageOptions = false }) { Text(stringResource(R.string.cancel_label)) } }
            )
        }

    }
}

@Composable
private fun LibraryNavigationShortcutSetting() {
    val prefs by appPrefsFlow!!.collectAsStateWithLifecycle()
    val preferences = remember(prefs.libraryBrowsePreferences) { decodeBrowsePreferences(prefs.libraryBrowsePreferences) }
    var showPicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SettingsAction(stringResource(R.string.navigation_shortcut_title),
        value = preferences.drawerPins().joinToString { it.name }.ifBlank { stringResource(R.string.navigation_shortcut_off) }) { showPicker = true }
    if (showPicker) {
        val options = remember { (preferences.drawerPins() + preferences.pins).distinctBy { it.destination } }
        var selected by remember { mutableStateOf(preferences.drawerPins().map { it.id }.toSet()) }
        var saving by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!saving) showPicker = false },
            title = { Text(stringResource(R.string.navigation_shortcut_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(if (options.isEmpty()) R.string.navigation_shortcut_hint else R.string.ux_settings_pins_hint))
                    options.forEach { pin ->
                        SettingsCheckbox(pin.name, pin.id in selected) { checked ->
                            if (!saving) selected = if (checked) selected + pin.id else selected - pin.id
                        }
                    }
                }
            }, confirmButton = {
                androidx.compose.material3.Button(enabled = !saving, onClick = {
                    saving = true
                    scope.launch {
                        try {
                            updateLibraryPreferences { current ->
                                var updated = current
                                options.filter { it.id !in selected }.forEach { updated = updated.removeDrawerPin(it.id) }
                                options.filter { it.id in selected }.forEach { updated = updated.pinToDrawer(it) }
                                updated
                            }
                            showPicker = false
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { ac.mdiq.podcini.utils.UserError.Save.report("NavigationShortcut", e) }
                        finally { saving = false }
                    }
                }) { Text(stringResource(R.string.settings_save)) }
            }, dismissButton = {
                TextButton(enabled = !saving, onClick = { showPicker = false }) { Text(stringResource(R.string.cancel_label)) }
            })
    }
}
