package ac.mdiq.podcini.ui.screens.prefscreens

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.semantics.Role

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import ac.mdiq.podcini.BuildConfig
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import ac.mdiq.podcini.ui.screens.navBack
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import ac.mdiq.podcini.ui.screens.ReceiveContentDialog
import ac.mdiq.podcini.ui.screens.navTo
import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.BugReportActivity
import ac.mdiq.podcini.config.settings.getCopyrightNoticeText
import ac.mdiq.podcini.config.settings.githubAddress
import ac.mdiq.podcini.ui.compose.ConfirmDialog
import ac.mdiq.podcini.ui.compose.CommonPopupCard
import ac.mdiq.podcini.ui.compose.textColor
import ac.mdiq.podcini.utils.Logs
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.openInSystemDefault
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context.CLIPBOARD_SERVICE
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import java.io.BufferedReader
import java.io.InputStreamReader
import javax.xml.parsers.DocumentBuilderFactory

private const val TAG = "PrefsMainScreen"

val pfBackStack = mutableStateListOf<PFNavKey>(PFNav.Portal)

fun pfNavBack(): Boolean {
    if (pfBackStack.size > 1) {
        pfBackStack.removeLastOrNull()
        settingsSearchTarget = 0
        return true
    }
    return false
}


@Serializable
sealed class PFNavKey

object PFNav {
    @Serializable
    data object Portal : PFNavKey()
    @Serializable data object Automation : PFNavKey()
    @Serializable data object Providers : PFNavKey()
    @Serializable data object Sync : PFNavKey()

    @Serializable
    data object Interface : PFNavKey()

    @Serializable
    data object NetworkStorage : PFNavKey()

    @Serializable
    data object ImportExport : PFNavKey()

    @Serializable
    data object Playback : PFNavKey()

    @Serializable
    data object Notification : PFNavKey()

    @Serializable
    data object About : PFNavKey()

    @Serializable
    data object Licenses : PFNavKey()
}

@OptIn(ExperimentalMaterial3Api::class)
val pfEntryProvider = entryProvider {
    entry<PFNav.Portal>{ PrefPortalScreen() }
    entry<PFNav.Automation>{ NetworkStorageScreen("automation") }
    entry<PFNav.Providers>{ NetworkStorageScreen("providers") }
    entry<PFNav.Sync>{
        var receive by remember { mutableStateOf(false) }
        if (receive) ReceiveContentDialog { receive = false }
        BackHandler { pfNavBack() }
        SettingsPage {
            SettingsSection(R.string.archive_server_sync)
            SettingsDescription(stringResource(R.string.archive_server_sync_body))
            SynchronizationScreen()
            SettingsSection(R.string.archive_device_transfer)
            SettingsDescription(stringResource(R.string.archive_device_transfer_body))
            val appAttribs by ac.mdiq.podcini.storage.database.appAttribsFlow!!.collectAsStateWithLifecycle()
            SettingsText(R.string.identifier, R.string.network_identifier_sum, appAttribs.name) { name ->
                ac.mdiq.podcini.storage.database.upsertBlk(appAttribs) { it.name = name }
            }
            SettingsAction(R.string.receive_contents, R.string.settings_receive_summary) { receive = true }
        }
    }
    entry<PFNav.Interface>{ UserInterfaceScreen() }
    entry<PFNav.NetworkStorage>{ NetworkStorageScreen() }
    entry<PFNav.ImportExport>{ ImportExportScreen() }
    entry<PFNav.Playback>{ PlaybackScreen() }
    entry<PFNav.Notification>{ NotificationPrefScreen() }
    entry<PFNav.About>{ AboutScreen() }
    entry<PFNav.Licenses>{ LicensesScreen() }
}

val pfAnyEntryProvider: (Any) -> NavEntry<Any> = { key ->
    pfEntryProvider(key as PFNavKey) as NavEntry<Any>
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrefsScreen() {
    val title = when(pfBackStack.lastOrNull()) {
        PFNav.Interface -> R.string.archive_appearance
        PFNav.Playback -> R.string.playback_pref
        PFNav.NetworkStorage -> R.string.archive_storage
        PFNav.Automation -> R.string.archive_library_automation
        PFNav.Providers -> R.string.archive_providers
        PFNav.Sync -> R.string.archive_sync_backup
        PFNav.ImportExport -> R.string.import_export_pref
        PFNav.Notification -> R.string.notification_pref_fragment
        PFNav.About -> R.string.settings_about_help
        PFNav.Licenses -> R.string.licenses
        else -> R.string.archive_settings
    }
    val owner = checkNotNull(LocalViewModelStoreOwner.current)
    Scaffold(contentWindowInsets = WindowInsets(0,0,0,0), topBar = {
        TopAppBar(title = { Text(stringResource(title), style = MaterialTheme.typography.headlineSmall) }, navigationIcon = {
            IconButton(onClick = { if (!pfNavBack()) navBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.archive_back)) }
        })
    }) { padding ->
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                if (maxWidth >= 840.dp) Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(300.dp).fillMaxHeight()) { PrefPortalScreen(inPane = true) }
                    VerticalDivider()
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (pfBackStack.lastOrNull() == PFNav.Portal) Column(Modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(R.string.ux_settings_choose), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.ux_settings_choose_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else NavDisplay(backStack = pfBackStack, onBack = { pfNavBack() }, entryProvider = pfAnyEntryProvider)
                    }
                } else NavDisplay(backStack = pfBackStack, onBack = { if (!pfNavBack()) navBack() }, entryProvider = pfAnyEntryProvider)
            }
        }
    }
}

@Composable
fun PrefPortalScreen(inPane: Boolean = false) {
    val context = LocalContext.current
    var search by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = !inPane) {
        if (search.isNotEmpty()) search = "" else navBack()
    }
    fun openSetting(destination: PFNavKey, anchor: Int = 0) {
        settingsSearchTarget = anchor
        if (inPane) while (pfBackStack.size > 1) pfBackStack.removeLastOrNull()
        pfBackStack.add(destination)
    }
    SettingsPage {
        OutlinedTextField(value = search, onValueChange = { search = it }, singleLine = true,
            label = { Text(stringResource(R.string.archive_search_settings)) },
            trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { search = "" }) { Icon(Icons.Default.Close, stringResource(R.string.ux_clear_search)) } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        if (search.isNotBlank()) {
            val matches = remember(search, context) { settingsSearchEntries.filter { it.matches(context, search) } }
            if (matches.isEmpty()) {
                SettingsDescription(stringResource(R.string.ux_settings_no_results, search))
                SettingsDescription(stringResource(R.string.ux_settings_search_hint))
            } else matches.groupBy { it.category }.forEach { (category, entries) ->
                SettingsSection(category)
                entries.forEach { entry ->
                    SettingsAction(entry.title) { openSetting(entry.destination, entry.anchor) }
                }
            }
            return@SettingsPage
        }
        SettingsSection(R.string.settings_listening)
        SettingsAction(R.string.playback_pref) { openSetting(PFNav.Playback) }
        SettingsAction(R.string.archive_appearance, R.string.archive_appearance_summary) { openSetting(PFNav.Interface) }
        SettingsAction(R.string.notification_pref_fragment) { openSetting(PFNav.Notification) }

        SettingsSection(R.string.library)
        SettingsAction(R.string.archive_storage) { openSetting(PFNav.NetworkStorage) }
        SettingsAction(R.string.archive_library_automation, R.string.settings_automation_hint) { openSetting(PFNav.Automation) }
        SettingsAction(R.string.archive_providers, R.string.archive_provider_summary) { openSetting(PFNav.Providers) }

        SettingsSection(R.string.settings_data)
        SettingsAction(R.string.import_export_pref) { openSetting(PFNav.ImportExport) }
        SettingsAction(R.string.archive_sync_backup) { openSetting(PFNav.Sync) }

        SettingsSection(R.string.ux_settings_support)
        SettingsAction(R.string.settings_about_help) { openSetting(PFNav.About) }
        SettingsAction(R.string.diagnostics_title, R.string.diagnostics_settings_summary) { navTo(ac.mdiq.podcini.ui.screens.Diagnostics) }
    }
}

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    BackHandler { pfNavBack() }
    var helpOpen by remember { mutableStateOf(false) }
    if (helpOpen) AlertDialog(onDismissRequest = { helpOpen = false }, title = { Text(stringResource(R.string.online_help)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(R.string.ux_help_listen to R.string.ux_help_listen_body,
                R.string.ux_help_library to R.string.ux_help_library_body,
                R.string.ux_help_backup to R.string.ux_help_backup_body,
                R.string.settings_label to R.string.ux_help_settings_body).forEach { (title, body) ->
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }, confirmButton = { TextButton(onClick = { helpOpen = false }) { Text(stringResource(R.string.close)) } })
    SettingsPage {
        SettingsSection(R.string.settings_app_information)
        SettingsAction(stringResource(R.string.podcini_version), stringResource(R.string.settings_copy_version),
            value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", opensPage = false) {
            val clipboard = context.getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val versionText = "${context.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
            clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.podcini_version), versionText))
            if (Build.VERSION.SDK_INT <= 32) Logt(TAG, context.getString(R.string.copied_to_clipboard))
        }
        SettingsAction(stringResource(R.string.app_check_updates),
            stringResource(R.string.app_installed_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), opensPage = false) {
            var owner = context
            while (owner is android.content.ContextWrapper && owner !is android.app.Activity) owner = owner.baseContext
            (owner as? android.app.Activity)?.let { studio.camille.updater.CamilleUpdater.checkNow(it) }
        }
        SettingsAction(R.string.privacy_policy, R.string.settings_privacy_summary) { openInSystemDefault("${githubAddress}/blob/main/PrivacyPolicy.md") }
        SettingsAction(R.string.licenses, R.string.licenses_summary) { pfBackStack.add(PFNav.Licenses) }
        SettingsSection(R.string.settings_help_feedback)
        SettingsAction(R.string.online_help, R.string.online_help_sum) { helpOpen = true }
        SettingsAction(R.string.settings_report_issue, R.string.settings_report_issue_summary) { openInSystemDefault("${githubAddress}/issues") }
        SettingsAction(R.string.whats_new) { openInSystemDefault("${githubAddress}/blob/main/changelog.md") }
        SettingsAction(R.string.pref_contribute) { openInSystemDefault(githubAddress) }
        SettingsAction(R.string.settings_upstream_project, R.string.settings_upstream_summary) { openInSystemDefault("https://github.com/XilinJia/Podcini.A") }
        val notice = remember { getCopyrightNoticeText() }
        if (notice.isNotBlank()) SettingsDescription(notice)
    }
}

@Composable
fun LicensesScreen() {
    val context by rememberUpdatedState(LocalContext.current)
    BackHandler(enabled = true) { pfBackStack.removeLastOrNull() }

    class LicenseItem(val title: String, val subtitle: String, val licenseUrl: String, val licenseTextFile: String)
    val licenses = remember { mutableStateListOf<LicenseItem>() }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            licenses.clear()
            val stream = context.assets.open("licenses.xml")
            val docBuilder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            val libraryList = docBuilder.parse(stream).getElementsByTagName("library")
            for (i in 0 until libraryList.length) {
                val lib = libraryList.item(i).attributes
                licenses.add(LicenseItem(lib.getNamedItem("name").textContent, context.getString(R.string.settings_license_credit, lib.getNamedItem("author").textContent, lib.getNamedItem("license").textContent), lib.getNamedItem("website").textContent, lib.getNamedItem("licenseText").textContent))
            }
        }
    }
    val lazyListState = rememberLazyListState()
    
    val showLicense = remember { mutableStateOf(false) }
    var licenseText by remember { mutableStateOf("") }
    ConfirmDialog(titleRes = 0, message = licenseText, showLicense) {}
    var showDialog by remember { mutableStateOf(false) }
    var curLicenseIndex by remember { mutableIntStateOf(-1) }
    if (showDialog) CommonPopupCard(onDismiss = { showDialog = false }) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(licenses[curLicenseIndex].title, color = textColor, style = MaterialTheme.typography.titleLarge)
            Column {
                TextButton(onClick = { openInSystemDefault(licenses[curLicenseIndex].licenseUrl) }) { Text(stringResource(R.string.ui_view_website)) }
                TextButton(onClick = {
                    try {
                        val reader = BufferedReader(InputStreamReader(context.assets.open(licenses[curLicenseIndex].licenseTextFile), "UTF-8"))
                        val sb = StringBuilder()
                        var line = ""
                        while ((reader.readLine()?.also { line = it }) != null) sb.append(line).append("\n")
                        licenseText = sb.toString()
                        showLicense.value = true
                    } catch (e: IOException) { Logs(TAG, e) }
                    //                            showLicenseText(licenses[curLicenseIndex].licenseTextFile)
                }) { Text(stringResource(R.string.ui_view_license)) }
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(state = lazyListState, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SettingsSection(R.string.settings_open_source)
                SettingsDescription(stringResource(R.string.settings_licenses_intro))
                SettingsAction(R.string.settings_app_license, R.string.settings_app_license_summary) { openInSystemDefault("${githubAddress}/blob/main/LICENSE") }
                SettingsAction(R.string.settings_library_licenses, R.string.settings_library_licenses_summary) { openInSystemDefault("${githubAddress}/blob/main/Licenses_and_permissions.md") }
                SettingsAction(R.string.settings_contributors, R.string.settings_contributors_summary) { openInSystemDefault("${githubAddress}/blob/main/CONTRIBUTORS.md") }
            }
            itemsIndexed(licenses) { index, item ->
                SettingsAction(item.title, item.subtitle) {
                    curLicenseIndex = index
                    showDialog = true
                }
            }
        }
    }
}

@Composable
fun NotificationPrefScreen() {
    val context = LocalContext.current
    BackHandler { pfNavBack() }
    val appPrefs by ac.mdiq.podcini.storage.database.appPrefsFlow!!.collectAsStateWithLifecycle()
    SettingsPage {
        SettingsSection(R.string.notice_in_app)
        SettingsAction(R.string.notice_title, R.string.notice_settings_summary) { navTo(ac.mdiq.podcini.ui.screens.Notifications) }
        SettingsSection(R.string.settings_android_notifications)
        SettingsAction(R.string.settings_manage_notifications, R.string.settings_notifications_summary) {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            })
        }
        SettingsSection(R.string.settings_playback_notification)
        SettingsSwitch(R.string.pref_show_notification_skip_title, R.string.pref_show_notification_skip_sum, appPrefs.showSkip) {
            ac.mdiq.podcini.storage.database.upsertBlk(appPrefs) { prefs -> prefs.showSkip = it }
        }
    }
}
