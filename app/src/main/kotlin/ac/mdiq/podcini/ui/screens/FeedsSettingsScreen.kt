package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.ui.screens.prefscreens.SettingsNumber

import androidx.compose.foundation.layout.fillMaxSize

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.LinearProgressIndicator
import ac.mdiq.podcini.utils.UserError

import ac.mdiq.podcini.ui.screens.prefscreens.SettingsChoice

import androidx.compose.material3.InputChip

import ac.mdiq.podcini.ui.compose.ArchiveChoiceDialog
import ac.mdiq.podcini.storage.database.allFeeds
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsSwitch
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsAction
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsSection
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn

import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsCheckbox

import ac.mdiq.podcini.storage.model.displayName
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.Media3Player.Companion.getCache
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.playback.forcePlaybackReset
import ac.mdiq.podcini.sourcing.SourceGatewayClient
import ac.mdiq.podcini.sourcing.clientByFeed
import ac.mdiq.podcini.sourcing.clientsHaveMultiQ
import ac.mdiq.podcini.sourcing.feed.FeedUpdater
import ac.mdiq.podcini.sourcing.typeClientMap
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.prefStreamOverDownload
import ac.mdiq.podcini.storage.database.queuesLive
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.model.AutoDLEQ
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.Feed.AutoDeleteAction
import ac.mdiq.podcini.storage.model.Feed.Companion.DEFAULT_INTERVALS
import ac.mdiq.podcini.storage.model.Feed.Companion.FeedAutoDeleteOptions
import ac.mdiq.podcini.storage.model.Feed.Companion.INTERVAL_UNITS
import ac.mdiq.podcini.storage.model.Feed.Companion.MAX_NATURAL_SYNTHETIC_ID
import ac.mdiq.podcini.storage.model.Feed.Companion.MAX_SYNTHETIC_ID
import ac.mdiq.podcini.storage.model.allVolumes
import ac.mdiq.podcini.storage.specs.AutoDLEQPolicy
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.FeedAutoDLEQFilter
import ac.mdiq.podcini.storage.specs.FeedType
import ac.mdiq.podcini.storage.specs.VideoMode
import ac.mdiq.podcini.storage.specs.VolumeAdaptionSetting
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.actions.playActions
import ac.mdiq.podcini.ui.actions.streamActions
import ac.mdiq.podcini.ui.compose.AmendSyntheticFeed
import ac.mdiq.podcini.ui.compose.CommonPopupCard
import ac.mdiq.podcini.ui.compose.CustomTextStyles
import ac.mdiq.podcini.ui.compose.EpisodeSortDialog
import ac.mdiq.podcini.ui.compose.EpisodesFilterDialog
import ac.mdiq.podcini.ui.compose.NumberEditor
import ac.mdiq.podcini.ui.compose.PlaybackSpeedDialog
import ac.mdiq.podcini.ui.compose.SetAVQuality
import ac.mdiq.podcini.ui.compose.TagSettingDialog
import ac.mdiq.podcini.ui.compose.TagType
import ac.mdiq.podcini.ui.compose.VideoModeDialog
import ac.mdiq.podcini.ui.compose.borderColor
import ac.mdiq.podcini.ui.compose.filterChipBorder
import ac.mdiq.podcini.ui.compose.textColor
import ac.mdiq.podcini.utils.Logd
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DividerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xilinjia.krdb.ext.query
import io.github.xilinjia.krdb.ext.toRealmList
import io.github.xilinjia.krdb.notifications.SingleQueryChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext

private const val TAG = "FeedSettingsScreen"

var feedsToSet: List<Feed> = listOf()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedsSettingsScreen() {
    var targets by remember { mutableStateOf(feedsToSet) }
    var choosing by remember { mutableStateOf(targets.isEmpty()) }
    if (targets.isNotEmpty()) key(targets.map { it.id }) {
        FeedSettingsContent { choosing = true }
    }
    if (choosing) {
        val podcasts = allFeeds.sortedBy { it.title.orEmpty().lowercase() }
        ArchiveChoiceDialog(stringResource(R.string.ux_choose_podcast),
            podcasts.map { it.title ?: stringResource(R.string.archive_no_title) },
            podcasts.indexOfFirst { it.id == targets.singleOrNull()?.id },
            onDismiss = { choosing = false; if (targets.isEmpty()) navBack() },
            onSelect = { feedsToSet = listOf(podcasts[it]); targets = feedsToSet; choosing = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedSettingsContent(onChoosePodcasts: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val drawerController = LocalDrawerController.current
    val appPrefs by appPrefsFlow!!.collectAsStateWithLifecycle()

    var feedFlow by remember { mutableStateOf<Flow<SingleQueryChange<Feed>>>(emptyFlow()) }
    var feedToSet by remember { mutableStateOf(if (feedsToSet.isNotEmpty()) feedsToSet[0] else Feed()) }
    val extClient: SourceGatewayClient? = remember(feedToSet.type) { if (feedToSet.type.isNullOrBlank()) null else typeClientMap[feedToSet.type!!] }

    var audioType by remember { mutableStateOf(feedToSet.audioTypeSetting.tag) }

    var audioQuality by remember { mutableStateOf(feedToSet.audioQualitySetting.tag) }
    var videoQuality by remember { mutableStateOf(feedToSet.videoQualitySetting.tag) }

    var autoDeleteSummaryResId by remember { mutableIntStateOf(R.string.global_default) }
    var curPrefQueue by remember { mutableStateOf(feedToSet.queueText) }
    var autoDeletePolicy by remember { mutableStateOf(AutoDeleteAction.GLOBAL.name) }
    var videoModeSummaryResId by remember { mutableIntStateOf(R.string.global_default) }

    fun refresh() {
        audioType = feedToSet.audioTypeSetting.tag
        audioQuality = feedToSet.audioQualitySetting.tag
        videoQuality = feedToSet.videoQualitySetting.tag
        videoModeSummaryResId = when (feedToSet.videoModePolicy) {
            VideoMode.DEFAULT -> R.string.global_default
            VideoMode.WINDOW -> R.string.video_mode_window
            VideoMode.FULL_SCREEN -> R.string.video_mode_fullscreen
            VideoMode.AUDIO_ONLY -> R.string.video_mode_audio_only
        }
        when (feedToSet.autoDeleteAction) {
            AutoDeleteAction.GLOBAL -> {
                autoDeleteSummaryResId = R.string.global_default
                autoDeletePolicy = AutoDeleteAction.GLOBAL.tag
            }
            AutoDeleteAction.ALWAYS -> {
                autoDeleteSummaryResId = R.string.always
                autoDeletePolicy = AutoDeleteAction.ALWAYS.tag
            }
            AutoDeleteAction.NEVER -> {
                autoDeleteSummaryResId = R.string.never
                autoDeletePolicy = AutoDeleteAction.NEVER.tag
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            Logd(TAG) { "LifecycleEventObserver event: $event" }
            when (event) {
                Lifecycle.Event.ON_CREATE -> if (feedsToSet.size == 1) feedFlow = realm.query<Feed>("id == $0", feedsToSet[0].id).first().asFlow()
                Lifecycle.Event.ON_START -> {}
                Lifecycle.Event.ON_STOP -> {}
                Lifecycle.Event.ON_DESTROY -> {}
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(feedToSet) {
        Logd(TAG) { "LaunchedEffect feed" }
        refresh()
    }

    val feedChange by feedFlow.collectAsStateWithLifecycle(initialValue = null)
    feedChange?.obj?.let { feedToSet = it }

    
    @Composable
    fun MyTopAppBar() {
        Box {
            TopAppBar(title = { Text(text = stringResource(R.string.feed_settings_label)) },
                navigationIcon = { IconButton(onClick = { navBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.archive_back)) } } )
            HorizontalDivider(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(), thickness = DividerDefaults.Thickness, color = MaterialTheme.colorScheme.outlineVariant)
        }
    }

    @Composable
    fun TitleSummarySwitch(titleRes: Int, summaryRes: Int, iconRes: Int, initVal: Boolean, cb: ((Boolean)->Unit)) {
        var checked by remember(initVal) { mutableStateOf(initVal) }
        SettingsSwitch(titleRes, summaryRes, checked) { checked = it; cb(it) }
    }

    Scaffold(topBar = { MyTopAppBar() }) { innerPadding ->
        Box(Modifier.padding(innerPadding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surface), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsAction(stringResource(R.string.ux_selected_podcasts), stringResource(R.string.ux_podcast_scope),
                value = feedsToSet.joinToString { it.title ?: "" }, onClick = onChoosePodcasts)
            SettingsSection(R.string.feed_settings_label)
            // edit title
            if (feedsToSet.size == 1) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.title), style = CustomTextStyles.titleCustom)
                        Spacer(Modifier.weight(1f))
                        var showDialog by remember { mutableStateOf(false) }
                        if (showDialog) AmendSyntheticFeed(feedToSet, onDismiss = { showDialog = false }) {}
                        IconButton(onClick = { showDialog = true }) { Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.ui_edit_title)) }
                    }
                    Text(text = feedToSet.title?: stringResource(R.string.archive_no_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 15.dp))
                }
            } else Text(text = stringResource(R.string.multiple_podcasts), style = MaterialTheme.typography.titleMedium,  maxLines=1)
            //                    parent volume
            Column {
                val none = "None"
                var curVolumeName by remember { mutableStateOf(if (feedToSet.volumeId == -1L) none else allVolumes.find { it.id == feedToSet.volumeId }?.name ?: none ) }
                @Composable
                fun SetVolume(selectedOption: String, onDismiss: () -> Unit) {
                    CommonPopupCard(onDismiss = { onDismiss() }) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val custom = "Custom"
                            var selected by remember {mutableStateOf(if (selectedOption == none) none else custom)}
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = none == selected,
                                    onCheckedChange = {
                                        selected = none
                                        runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.volumeId = -1L } } }
                                        curVolumeName = selected
                                        onDismiss()
                                    })
                                Text(stringResource(R.string.archive_no_queue))
                                Spacer(Modifier.width(50.dp))
                                Checkbox(checked = custom == selected, onCheckedChange = { selected = custom })
                                Text(stringResource(R.string.filter_custom))
                            }
                            if (selected == custom) {
                                Logd(TAG) { "volumes: ${allVolumes.size}" }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    val sortedVols = remember { allVolumes.sortedBy { it.name } }
                                    for (i in sortedVols.indices) {
                                        if (sortedVols[i].isLocal) continue
                                        FilterChip(label = { Text(sortedVols[i].name) }, selected = false, border = BorderStroke(1.dp, borderColor),
                                            onClick = {
                                                val v = sortedVols[i]
                                                runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.volumeId = v.id } } }
                                                curVolumeName = v.name
                                                onDismiss()
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
                var showDialog by remember { mutableStateOf(false) }
                //                    var selectedOption by remember { mutableStateOf(feed.queueText ?: "None") }
                if (showDialog) SetVolume(selectedOption = curVolumeName, onDismiss = { showDialog = false })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(ImageVector.vectorResource(id = R.drawable.rounded_books_movies_and_music_24), "", tint = textColor, modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(20.dp))
                    Text(text = stringResource(R.string.pref_parent_volume), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog = true })
                }
                Text(text = (if (curVolumeName == "None") stringResource(R.string.archive_no_queue) else curVolumeName) + " : " + stringResource(R.string.pref_parent_volume_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
            }
            //                    tags
            var showTagsSettingDialog by remember { mutableStateOf(false) }
            if (showTagsSettingDialog) TagSettingDialog(TagType.Feed, feedToSet.tags, onDismiss = { showTagsSettingDialog = false }, feedIds = feedsToSet.map { it.id }) { tags ->
                runOnIOScope {
                    realm.write { for (f in feedsToSet) { findLatest(f)?.let {
                        it.tags.clear()
                        it.tags.addAll(tags)
                    } } }
                }
            }
            Column {
                Row(Modifier.fillMaxWidth()) {
                    SettingsAction(stringResource(R.string.tags_label), stringResource(R.string.feed_tags_summary)) { showTagsSettingDialog = true }
                }
            }

            //                    associated queue
            Column {
                curPrefQueue = feedToSet.queueText
                @Composable
                fun SetAssociatedQueue(selectedOption: String, onDismiss: () -> Unit) {
                    CommonPopupCard(onDismiss = { onDismiss() }) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val custom = "Custom"
                            val none = "None"
                            var selected by remember {mutableStateOf(if (selectedOption == none) none else custom)}
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = none == selected,
                                    onCheckedChange = {
                                        selected = none
                                        runOnIOScope {
                                            realm.write { for (f in feedsToSet) { findLatest(f)?.let {
                                                it.queue = null
                                                it.autoDownload = false
                                                it.autoEnqueue = false
                                            } } }
                                        }
                                        curPrefQueue = selected
                                        onDismiss()
                                    })
                                Text(stringResource(R.string.archive_no_queue))
                                Spacer(Modifier.width(50.dp))
                                Checkbox(checked = custom == selected, onCheckedChange = { selected = custom })
                                Text(stringResource(R.string.filter_custom))
                            }
                            if (selected == custom) {
                                Logd(TAG) { "queues: ${queuesLive.size}" }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (i in queuesLive.indices.filter { queuesLive[it].id != ac.mdiq.podcini.storage.database.LISTENING_QUEUE_ID && !queuesLive[it].smart }) {
                                        FilterChip(label = { Text(queuesLive[i].displayName) }, selected = false, border = BorderStroke(1.dp, borderColor),
                                            onClick = {
                                                val q = queuesLive[i]
                                                runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.queue = q } } }
                                                curPrefQueue = q.name
                                                onDismiss()
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
                var showDialog by remember { mutableStateOf(false) }
                var selectedOption by remember { mutableStateOf(feedToSet.queueText) }
                if (showDialog) SetAssociatedQueue(selectedOption = selectedOption, onDismiss = { showDialog = false })
                Row(Modifier.fillMaxWidth()) {
                    Icon(ImageVector.vectorResource(id = R.drawable.ic_playlist_play), "", tint = textColor)
                    Spacer(modifier = Modifier.width(20.dp))
                    Text(text = stringResource(R.string.pref_feed_associated_queue), style = CustomTextStyles.titleCustom, color = textColor,
                        modifier = Modifier.clickable {
                            selectedOption = feedToSet.queueText
                            showDialog = true
                        })
                }
                Text(text = (if (curPrefQueue == "None") stringResource(R.string.archive_no_queue) else ac.mdiq.podcini.storage.model.queueDisplayName(feedToSet.queueId, curPrefQueue)) + " : " + stringResource(R.string.pref_feed_associated_queue_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
            }

            // feed type
            Column {
                var feedType by remember { mutableStateOf(FeedType.fromName(feedToSet.type)) }
                if (feedToSet.isSynthetic()) {
                    var showDialog by remember { mutableStateOf(false) }
                    if (showDialog) CommonPopupCard(onDismiss = { showDialog = false }) {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                            for (type in FeedType.entries + listOf(null)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = type == feedType, onCheckedChange = { feedType = type })
                                    Text(text = type?.name ?: stringResource(R.string.archive_automatic), style = MaterialTheme.typography.bodyMedium, color = textColor, modifier = Modifier.padding(start = 10.dp))
                                }
                            }
                            Row {
                                Button({ showDialog = false }) { Text(stringResource(R.string.cancel_label)) }
                                Spacer(Modifier.weight(1f))
                                Button({
                                    runOnIOScope { upsert(feedToSet) { it.type = feedType?.name} }
                                    showDialog = false
                                }) { Text(stringResource(R.string.confirm_label)) }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Icon(ImageVector.vectorResource(id = R.drawable.outline_square_dot_24), "", tint = textColor)
                        Spacer(modifier = Modifier.width(20.dp))
                        Text(text = stringResource(R.string.pref_feed_type), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable {
                            showDialog = true
                        })
                    }
                }
                Text(text = (feedType?.name ?: stringResource(R.string.archive_automatic)) + " : " + stringResource(R.string.pref_feed_type_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
            }

            // audio type
            Column {
                var showDialog by remember { mutableStateOf(false) }
                @Composable
                fun SetAudioType(selectedOption: String, onDismiss: () -> Unit) {
                    CommonPopupCard(onDismiss = { onDismiss() }) {
                        var selected by remember {mutableStateOf(selectedOption)}
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Feed.AudioType.entries.forEach { option ->
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = option.tag == selected,
                                        onCheckedChange = { isChecked ->
                                            selected = option.tag
                                            if (isChecked) Logd(TAG) { "$option is checked" }
                                            val type = Feed.AudioType.fromTag(selected)
                                            audioType = type.tag
                                            runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.audioType = type.code } } }
                                            onDismiss()
                                        }
                                    )
                                    Text(option.tag)
                                }
                            }
                        }
                    }
                }
                if (showDialog) SetAudioType(selectedOption = audioType, onDismiss = { showDialog = false })
                Row(Modifier.fillMaxWidth()) {
                    Icon(ImageVector.vectorResource(id = R.drawable.baseline_audiotrack_24), "", tint = textColor)
                    Spacer(modifier = Modifier.width(20.dp))
                    Text(text = stringResource(R.string.pref_feed_audio_type), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog = true })
                    Spacer(modifier = Modifier.width(30.dp))
                    Text(audioType, style = MaterialTheme.typography.bodyMedium, color = textColor)
                }
                Text(text = stringResource(R.string.pref_feed_audio_type_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
            }
            // preferred language
            if (feedToSet.langSet.size > 1 || feedsToSet.size > 1) {
                Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 10.dp)) {
                    Text(stringResource(R.string.preferred_languages), color = textColor, style = CustomTextStyles.titleCustom, fontWeight = FontWeight.Bold)
                    var showIcon by remember { mutableStateOf(false) }
                    var newName by remember { mutableStateOf(feedToSet.preferredLnaguages.joinToString(", ")) }
                    TextField(value = newName, singleLine = true, label = { Text(stringResource(R.string.ui_language_tracks_hint), style = MaterialTheme.typography.bodySmall) },
                        onValueChange = {
                            newName = it
                            showIcon =  true
                        },
                        trailingIcon = {
                            if (showIcon) Icon(imageVector = Icons.Filled.Settings, contentDescription = stringResource(R.string.archive_settings), modifier = Modifier.size(30.dp).clickable(
                                onClick = {
                                    runOnIOScope {
                                        realm.write { for (f in feedsToSet) { findLatest(f)?.let { att ->
                                            att.preferredLnaguages.clear()
                                            att.preferredLnaguages.addAll(newName.split(',').map { it.trim() }.filter { it.isNotEmpty() })
                                        } } }
                                        val player0 = theatres[0].mPlayerFlow.value
                                        val episode0 = player0?.curMediaFlow?.value
                                        if (episode0?.feedId in feedsToSet.map { it.id }) withContext(Dispatchers.Main) {
                                            player0?.pause(false)
                                            getCache().removeResource(episode0!!.id.toString())
                                            player0.startPlaying(episode0)
                                        }
                                    }
                                    showIcon =  false
                                }))
                        })
                    val langs = remember { feedToSet.langSet.joinToString(", ") }
                    Text(stringResource(R.string.ui_candidates, langs), color = textColor, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.preferred_languages_sum), color = textColor, style = MaterialTheme.typography.bodySmall)
                }
            }
            SettingsSection(R.string.video_mode)
            //                    video mode
            if ((feedToSet.id >= MAX_NATURAL_SYNTHETIC_ID && feedToSet.hasVideoMedia) || feedsToSet.size > 1) {
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        var showDialog by remember { mutableStateOf(false) }
                        val isDemuxed = remember { clientByFeed(feedToSet)?.attributes?.hasSeparateAVs == true }
                        if (showDialog) VideoModeDialog(initMode = feedToSet.videoModePolicy, isDemuxed = isDemuxed, muxed = feedToSet.useMuxedVideo, onDismiss = { showDialog = false }) { mode, muxed ->
                            videoModeSummaryResId = when (mode) {
                                VideoMode.DEFAULT -> R.string.global_default
                                VideoMode.WINDOW -> R.string.video_mode_window
                                VideoMode.FULL_SCREEN -> R.string.video_mode_fullscreen
                                VideoMode.AUDIO_ONLY -> R.string.video_mode_audio_only
                            }
                            runOnIOScope {
                                realm.write {
                                    for (f in feedsToSet) {
                                        if (f.hasVideoMedia) findLatest(f)?.let {
                                            it.videoModePolicy = mode
                                            it.useMuxedVideo = if (mode == VideoMode.AUDIO_ONLY) false else muxed
                                        }
                                    }
                                }
                                val media = theatres[0].mPlayerFlow.value?.curMediaFlow?.value
                                val isPlaying = theatres[0].mPlayerFlow.value?.isPlaying
                                if (media?.feedId in feedsToSet.map { it.id }) withContext(Dispatchers.Main) {
                                    forcePlaybackReset = true
                                    if (isPlaying == true) PlaybackStarter(media!!).shouldStreamThisTime(null).start()
                                    theatres[0].mPlayerFlow.value?.playingVideoFlow?.value = mode != VideoMode.AUDIO_ONLY
                                }
                            }
                        }
                        val effectiveMode = if (feedToSet.videoModePolicy == VideoMode.DEFAULT) VideoMode.fromCode(appPrefs.videoPlaybackMode) else feedToSet.videoModePolicy
                        val modeText = stringResource(when (effectiveMode) {
                            VideoMode.WINDOW -> R.string.video_mode_window
                            VideoMode.FULL_SCREEN -> R.string.video_mode_fullscreen
                            VideoMode.AUDIO_ONLY -> R.string.video_mode_audio_only
                            else -> R.string.archive_automatic
                        })
                        SettingsAction(stringResource(R.string.video_mode), value = if (feedToSet.videoModePolicy == VideoMode.DEFAULT) stringResource(R.string.ux_effective_global, modeText) else modeText) { showDialog = true }
                    }
                }
            }
            // qualities
            val haveMultiQ = remember(feedsToSet.size) { (feedsToSet.size > 1 && clientsHaveMultiQ()) }
            if (extClient?.attributes?.hasMultiQualities == true || feedToSet.isSynthetic() || haveMultiQ) {
                //                    audio quality
                if ((!feedToSet.useMuxedVideo && (extClient?.attributes?.hasSeparateAVs == true || feedToSet.isSynthetic())) || haveMultiQ) Column {
                    var showDialog by remember { mutableStateOf(false) }
                    if (showDialog) SetAVQuality(selectedOption = audioQuality, onDismiss = { showDialog = false }) { type ->
                        audioQuality = type.tag
                        runOnIOScope {
                            realm.write {
                                for (f in feedsToSet) {
                                    val client = clientByFeed(f)
                                    if (client?.attributes?.hasSeparateAVs == true) findLatest(f)?.let {
                                        if (!it.hasVideoMedia) it.hasVideoMedia = true
                                        it.audioQuality = type.code
                                    }
                                }
                            }
                            val media = theatres[0].mPlayerFlow.value?.curMediaFlow?.value
                            val isPlaying = theatres[0].mPlayerFlow.value?.isPlaying
                            if (media?.feedId in feedsToSet.map { it.id }) withContext(Dispatchers.Main) {
                                forcePlaybackReset = true
                                if (isPlaying == true) PlaybackStarter(media!!).shouldStreamThisTime(null).start()
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Icon(ImageVector.vectorResource(id = R.drawable.baseline_audiotrack_24), "", tint = textColor)
                        Spacer(modifier = Modifier.width(20.dp))
                        Text(text = stringResource(R.string.pref_feed_audio_quality), style = CustomTextStyles.titleCustom, color = textColor,
                            modifier = Modifier.clickable {
//                                audioQuality = feed.audioQualitySetting.tag
                                showDialog = true
                            })
                        Spacer(modifier = Modifier.width(30.dp))
                        Text(audioQuality, style = MaterialTheme.typography.bodyMedium, color = textColor)
                    }
                    Text(text = stringResource(R.string.pref_feed_audio_quality_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
                }
                if (feedToSet.useMuxedVideo || feedToSet.videoModePolicy != VideoMode.AUDIO_ONLY || extClient?.attributes?.hasSeparateAVs == false || feedToSet.isSynthetic() || haveMultiQ) {
                    //                    video quality
                    Column {
                        var showDialog by remember { mutableStateOf(false) }
                        if (showDialog) SetAVQuality(selectedOption = videoQuality, onDismiss = { showDialog = false }) { type->
                            videoQuality = type.tag
                            runOnIOScope {
                                realm.write {
                                    for (f in feedsToSet) {
                                        val client = clientByFeed(f)
                                        if (client?.attributes?.hasMultiQualities == true && f.videoModePolicy != VideoMode.AUDIO_ONLY) findLatest(f)?.videoQuality = type.code
                                    }
                                }
                                val media = theatres[0].mPlayerFlow.value?.curMediaFlow?.value
                                val isPlaying = theatres[0].mPlayerFlow.value?.isPlaying
                                if (media?.feedId in feedsToSet.map { it.id }) withContext(Dispatchers.Main) {
                                    forcePlaybackReset = true
                                    if (isPlaying == true) PlaybackStarter(media!!).shouldStreamThisTime(null).start()
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Icon(ImageVector.vectorResource(id = R.drawable.ic_videocam), "", tint = textColor)
                            Spacer(modifier = Modifier.width(20.dp))
                            Text(text = stringResource(R.string.pref_feed_video_quality), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog = true })
                            Spacer(modifier = Modifier.width(30.dp))
                            Text(videoQuality, style = MaterialTheme.typography.bodyMedium, color = textColor)
                        }
                        Text(text = stringResource(R.string.pref_feed_video_quality_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
                    }
                }
            }

            var autoDLEQIndex by remember { mutableIntStateOf(when {
                feedToSet.autoEnqueue -> 0
                feedToSet.autoDownload -> 2
                else -> 1
            }) }
            //                    prefer streaming
            var preferStreaming by remember { mutableStateOf(feedToSet.prefStreamOverDownload) }
            if (extClient?.attributes?.supportDownload != false || !preferStreaming || feedsToSet.size > 1) {
                TitleSummarySwitch(R.string.pref_stream_over_download_title, R.string.pref_stream_over_download_sum, R.drawable.ic_stream, preferStreaming) {
                    preferStreaming = it
                    if (preferStreaming) {
                        prefStreamOverDownload = true
                        if (autoDLEQIndex == 2) autoDLEQIndex = 0
                    }
                    runOnIOScope {
                        realm.write { for (f in feedsToSet) {
                            val client = clientByFeed(f)
                            if (client?.attributes?.supportDownload == true || preferStreaming) findLatest(f)?.let { f ->
                                f.prefStreamOverDownload = preferStreaming
                                if (preferStreaming) f.autoDownload = false
                            }
                        } }
                    }
                }
            }

            //                    preferred action
            val actions = remember { listOf("Auto") + (if (extClient?.attributes?.supportDownload != false) playActions.map { it.name }  else listOf()) + streamActions.map { it.name } + listOf(ButtonTypes.TTS_NOW.name, ButtonTypes.TTS.name, ButtonTypes.WEBSITE.name) }
            val curAction = remember(feedToSet.prefActionType) { feedToSet.prefActionType ?: "Auto" }
            var showChooseAction by remember { mutableStateOf(false) }
            if (showChooseAction) Popup(onDismissRequest = { showChooseAction = false }, alignment = Alignment.TopStart, offset = IntOffset(100, 100), properties = PopupProperties(focusable = true)) {
                Card(modifier = Modifier.width(300.dp), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, borderColor), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(10.dp)) {
                        for (action in actions) {
                            FilterChip(label = { Text(stringResource(if (action == "Auto") R.string.archive_automatic else ButtonTypes.valueOf(action).labelRes)) }, selected = curAction == action, border = filterChipBorder(curAction == action),
                                onClick = {
                                    if (action == "Auto") runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.let { it.prefActionType = null } } } }
                                    else {
                                        if (action in streamActions.map { it.name }) preferStreaming = true else if (action in playActions.map { it.name }) preferStreaming = false
                                        if (preferStreaming) {
                                            prefStreamOverDownload = true
                                            if (autoDLEQIndex == 2) autoDLEQIndex = 0
                                        }
                                        runOnIOScope {
                                            realm.write {
                                                for (f in feedsToSet) {
                                                    findLatest(f)?.let {
                                                        it.prefActionType = action
                                                        it.prefStreamOverDownload = preferStreaming
                                                        if (preferStreaming) it.autoDownload = false
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    showChooseAction = false
                                })
                        }
                    }
                }
            }
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SettingsAction(stringResource(R.string.preferred_action), stringResource(R.string.preferred_action_sum)) { showChooseAction = true }
                }
            }

            SettingsSection(R.string.playback_pref)
            //                    playback speed
            Column {
                Row(Modifier.fillMaxWidth()) {
                    val showDialog = remember { mutableStateOf(false) }
                    if (showDialog.value) PlaybackSpeedDialog(feedsToSet, initSpeed = feedToSet.playSpeed, maxSpeed = 3f,
                        onDismiss = { showDialog.value = false }) { newSpeed -> runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.playSpeed = newSpeed } } } }
                    SettingsAction(stringResource(R.string.playback_speed), stringResource(R.string.pref_feed_playback_speed_sum), value = if (feedToSet.playSpeed <= 0f) stringResource(R.string.ux_effective_global, "${appPrefs.playbackSpeed}×") else "${feedToSet.playSpeed}×") { showDialog.value = true }
                }
            }

            //              skip silence
            Column {
                Row(Modifier.fillMaxWidth()) {
                    Icon(ImageVector.vectorResource(id = R.drawable.ic_volume_adaption), "", tint = textColor)
                    Spacer(modifier = Modifier.width(20.dp))
                    Text(text = stringResource(R.string.pref_skip_silence_title), style = CustomTextStyles.titleCustom, color = textColor)
                }
                var selectedIndex by remember(feedToSet.skipSilence) { mutableIntStateOf(when (feedToSet.skipSilence) { null -> 0; false -> 1; true -> 2 }) }
                val options = listOf(stringResource(R.string.global), stringResource(R.string.off), stringResource(R.string.on))
                SingleChoiceSegmentedButtonRow {
                    options.forEachIndexed { index, label ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                            onClick = {
                                selectedIndex = index
                                runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.let { f ->
                                    f.skipSilence = when (index) { 0 -> null; 1 -> false; else -> true }
                                } } } }
                            },
                            selected = index == selectedIndex
                        ) { Text(label) }
                    }
                }
                Text(if (feedToSet.skipSilence == null) stringResource(R.string.ux_effective_global, stringResource(if (appPrefs.skipSilence) R.string.on else R.string.off)) else stringResource(R.string.pref_skip_silence_sum), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            //                    auto skip
            Column {
                Row(Modifier.fillMaxWidth()) {
                    val showDialog = remember { mutableStateOf(false) }
                    @Composable
                    fun AutoSkipDialog(onDismiss: () -> Unit) {
                        CommonPopupCard(onDismiss = onDismiss) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                var intro by remember { mutableIntStateOf((feedToSet.introSkip)) }
                                NumberEditor(intro, label = stringResource(R.string.skip_first_hint), nz = false, instant = true, modifier = Modifier) { intro = it }
                                var ending by remember { mutableIntStateOf((feedToSet.endingSkip)) }
                                NumberEditor(ending, label = stringResource(R.string.skip_last_hint), nz = false, instant = true, modifier = Modifier) { ending = it }
                                Button(onClick = {
                                    runOnIOScope {
                                        realm.write { for (f in feedsToSet) { findLatest(f)?.let {
                                            it.introSkip = intro
                                            it.endingSkip = ending
                                        } } }
                                    }
                                    onDismiss()
                                }) { Text(stringResource(R.string.confirm_label)) }
                            }
                        }
                    }
                    if (showDialog.value) AutoSkipDialog(onDismiss = { showDialog.value = false })
                    SettingsAction(stringResource(R.string.pref_feed_skip), stringResource(R.string.pref_feed_skip_sum)) { showDialog.value = true }
                }
            }
            //                    volume adaption
            Column {
                Row(Modifier.fillMaxWidth()) {
                    val showDialog = remember { mutableStateOf(false) }
                    @Composable
                    fun VolumeAdaptionDialog(onDismiss: () -> Unit) {
                        ArchiveChoiceDialog(stringResource(R.string.volume_adaptation), VolumeAdaptionSetting.entries.map { stringResource(it.resId) },
                            VolumeAdaptionSetting.entries.indexOf(feedToSet.volumeAdaptionSetting), onDismiss) { index ->
                            runOnIOScope { realm.write { for (f in feedsToSet) findLatest(f)?.volumeAdaptionSetting = VolumeAdaptionSetting.entries[index] } }
                            onDismiss()
                        }
                    }
                    if (showDialog.value) VolumeAdaptionDialog(onDismiss = { showDialog.value = false })
                    SettingsAction(stringResource(R.string.volume_adaptation), stringResource(R.string.volume_adaptation_summary, stringResource(feedToSet.volumeAdaptionSetting.resId))) { showDialog.value = true }
                }
            }

            HorizontalDivider(modifier = Modifier.fillMaxWidth(), thickness = DividerDefaults.Thickness, color = MaterialTheme.colorScheme.outlineVariant)
            //                    max episodes
            if (feedToSet.id > MAX_SYNTHETIC_ID || feedsToSet.size > 1) {
                SettingsNumber(R.string.limit_episodes_to, R.string.limit_episodes_to_sum, feedToSet.limitEpisodesCount,
                    stringResource(R.string.episodes_label)) { count ->
                    runOnIOScope { realm.write { for (f in feedsToSet) if (f.id > MAX_SYNTHETIC_ID) findLatest(f)?.limitEpisodesCount = count } }
                }
            }

            var useEpisodeImage by remember { mutableStateOf(feedToSet.useEpisodeImage) }
            TitleSummarySwitch(R.string.use_episode_image, R.string.use_episode_image_summary, R.drawable.outline_broken_image_24, useEpisodeImage) {
                useEpisodeImage = it
                runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.useEpisodeImage = it } } }
            }
            if (feedsToSet.size > 1 || useEpisodeImage) {
                var useWideLayout by remember { mutableStateOf(feedToSet.useWideLayout) }
                TitleSummarySwitch(R.string.use_wide_layout, R.string.use_wide_layout_summary, R.drawable.rounded_responsive_layout_24, useWideLayout) {
                    useWideLayout = it
                    runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.useWideLayout = it } } }
                }
            }

            // sorting
            var showSortDialog by remember { mutableStateOf(false) }
            if (showSortDialog) {
                EpisodeSortDialog(initOrder = feedToSet.episodeSortOrder, onDismiss = { showSortDialog = false }) { order ->
                    runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.let { f -> f.episodeSortOrder = order ?: EpisodeSortOrder.DATE_DESC } } } }
                }
            }
            Column {
                Row(Modifier.fillMaxWidth()) {
                    SettingsAction(stringResource(R.string.sort), stringResource(R.string.sort_sum)) { showSortDialog = true }
                }
            }
            // filtering
            var showFilterDialog by remember {  mutableStateOf(false) }
            if (showFilterDialog) {
                EpisodesFilterDialog(filter_ = feedToSet.episodeFilter, scopeQuery = "feedId IN ${feedsToSet.map { it.id }.joinToString(prefix = "{", postfix = "}")}", onDismiss = { showFilterDialog = false }) { filter ->
                    runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.let { f -> f.episodeFilter = filter } } } }
                }
            }
            Column {
                Row(Modifier.fillMaxWidth()) {
                    SettingsAction(stringResource(R.string.filter), stringResource(R.string.filter_sum)) { showFilterDialog = true }
                }
            }

            HorizontalDivider(modifier = Modifier.fillMaxWidth(), thickness = DividerDefaults.Thickness, color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSection(R.string.automation)
            //                    refresh
            if ((feedToSet.inNormalVolume && feedToSet.id > MAX_SYNTHETIC_ID) || feedsToSet.size > 1) {
                var autoUpdate by remember { mutableStateOf(feedToSet.keepUpdated) }
                TitleSummarySwitch(R.string.keep_updated, R.string.keep_updated_summary, R.drawable.ic_refresh, autoUpdate) {
                    autoUpdate = it
                    runOnIOScope { realm.write { for (f in feedsToSet) { if (f.id > MAX_SYNTHETIC_ID) findLatest(f)?.keepUpdated = autoUpdate } } }
                }
                var acceptTiny by remember { mutableStateOf(feedToSet.acceptTinyEpisodes) }
                TitleSummarySwitch(R.string.accept_tiny_episodes, R.string.accept_tiny_episodes_sum, R.drawable.ic_refresh, acceptTiny) {
                    acceptTiny = it
                    runOnIOScope { realm.write { for (f in feedsToSet) { if (f.id > MAX_SYNTHETIC_ID) findLatest(f)?.acceptTinyEpisodes = acceptTiny } } }
                }
            }

            SingleChoiceSegmentedButtonRow {
                val dleqOptions = listOf(stringResource(R.string.enqueue), stringResource(R.string.off), stringResource(R.string.download))
                dleqOptions.forEachIndexed { index, label ->
                    val isOptionEnabled = when (index) {
                        0 -> (feedToSet.inNormalVolume && curPrefQueue != "None") || feedsToSet.size > 1
                        2 -> ((feedToSet.inNormalVolume && extClient?.attributes?.supportDownload != false) || feedsToSet.size > 1) && appPrefs.enableAutoDl && !preferStreaming
                        else -> true
                    }
                    SegmentedButton(shape = SegmentedButtonDefaults.itemShape(index = index, count = dleqOptions.size), enabled = isOptionEnabled,  selected = index == autoDLEQIndex,
                        onClick = {
                            autoDLEQIndex = index
                            runOnIOScope {
                                realm.write { for (f in feedsToSet) { findLatest(f)?.let { f ->
                                    f.autoEnqueue = autoDLEQIndex == 0
                                    f.autoDownload = false
                                    if (autoDLEQIndex == 2 && clientByFeed(f)?.attributes?.supportDownload != false) f.autoDownload = true
                                    if (f.autoDLEQs.isEmpty()) f.autoDLEQs.add(AutoDLEQ())
                                    else f.autoDLEQs[0] = AutoDLEQ()
                                } } }
                            }
                        }
                    ) { Text(label) }
                }
            }

            if (autoDLEQIndex == 1 && (feedToSet.inNormalVolume || feedsToSet.size > 1)) {
                Text(text = stringResource(R.string.auto_enqueue_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
                if (curPrefQueue == "None") Text(text = stringResource(R.string.auto_enqueue_sum1), style = MaterialTheme.typography.bodyMedium, color = textColor)
                Text(text = stringResource(R.string.auto_download_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
                if (!appPrefs.enableAutoDl) Text(text = stringResource(R.string.auto_download_disabled_sum), style = MaterialTheme.typography.bodyMedium, color = textColor)
            }

            if (autoDLEQIndex in listOf(0, 2)) {
                var newCache by remember { mutableIntStateOf((feedToSet.autoDLMaxEpisodes)) }
                @Composable
                fun SetAutoDLEQCacheDialog(onDismiss: () -> Unit) {
                    CommonPopupCard(onDismiss = onDismiss) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberEditor(newCache, label = stringResource(R.string.max_episodes_cache), nz = false, instant = true, modifier = Modifier) { newCache = it }
                            //                    counting played
                            var countingPlayed by remember { mutableStateOf(feedToSet.countingPlayed) }
                            if (autoDLEQIndex == 2) Column {
                                HorizontalDivider(modifier = Modifier.fillMaxWidth().padding(top = 5.dp))
                                SettingsCheckbox(stringResource(R.string.pref_auto_download_counting_played_title), countingPlayed) { countingPlayed = it }
                                Text(text = stringResource(R.string.pref_auto_download_counting_played_summary), style = MaterialTheme.typography.bodySmall, color = textColor)
                                HorizontalDivider(modifier = Modifier.fillMaxWidth().padding(top = 5.dp))
                            }
                            Button(onClick = {
                                if (newCache > 0) {
                                    runOnIOScope {
                                        realm.write { for (f in feedsToSet) { findLatest(f)?.let {
                                            it.autoDLMaxEpisodes = newCache
                                            if (autoDLEQIndex == 2) it.countingPlayed = countingPlayed
                                        } } }
                                    }
                                    onDismiss()
                                }
                            }) { Text(stringResource(R.string.confirm_label)) }
                        }
                    }
                }
                //                    episode cache
                Column(modifier = Modifier.padding(start = 20.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        val showDialog = remember { mutableStateOf(false) }
                        if (showDialog.value) SetAutoDLEQCacheDialog(onDismiss = { showDialog.value = false })
                        Text(text = stringResource(R.string.pref_episode_cache_title), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog.value = true })
                        Spacer(modifier = Modifier.width(30.dp))
                        Text(newCache.toString(), style = MaterialTheme.typography.bodyMedium, color = textColor)
                    }
                    Text(text = stringResource(R.string.pref_episode_cache_summary), style = MaterialTheme.typography.bodyMedium, color = textColor)
                }

                var includeSoon by remember(feedToSet.autoDLSoon) { mutableStateOf(feedToSet.autoDLSoon) }
                SettingsSwitch(R.string.pref_auto_download_include_soon_title, R.string.pref_auto_download_include_soon_summary, includeSoon) { checked ->
                    includeSoon = checked
                    runOnIOScope { realm.write { for (f in feedsToSet) findLatest(f)?.autoDLSoon = checked } }
                }

                @Composable
                fun ConfigAutoDLEQ(index: Int) {
                    Text(text = stringResource(R.string.algorithm) + " ${index+1}: ", style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.padding(start = 20.dp))

                    val (selectedPolicy, onPolicySelected) = remember(index) { mutableStateOf(feedToSet.autoDLEQs[index].autoDLPolicy) }
                    var episodesSortOrder by remember { mutableStateOf(feedToSet.autoDLEQs[index].episodesSortOrderADL) }
                    var episodeFilter by remember { mutableStateOf(feedToSet.autoDLEQs[index].episodeFilterADL) }
                    @Composable
                    fun AutoDLEQPolicyDialog(onDismiss: () -> Unit) {
                        AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = { onDismiss() },
                            title = { Text(stringResource(R.string.feed_automation_policy), style = CustomTextStyles.titleCustom) },
                            text = {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    AutoDLEQPolicy.entries.forEach { policy ->
                                        SettingsChoice(stringResource(policy.resId), policy == selectedPolicy) { onPolicySelected(policy) }
                                        if (selectedPolicy == AutoDLEQPolicy.ONLY_NEW && policy == selectedPolicy)
                                            Row(Modifier.fillMaxWidth().padding(start = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                                                var replaceChecked by remember { mutableStateOf(selectedPolicy.replace) }
                                                Checkbox(checked = replaceChecked, onCheckedChange = {
                                                    replaceChecked = it
                                                    selectedPolicy.replace = it
                                                    policy.replace = it
                                                })
                                                Text(text = stringResource(R.string.replace), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
                                            }
                                    }
                                    if (selectedPolicy == AutoDLEQPolicy.FILTER_SORT) Text(stringResource(R.string.current_filter_sort_sum), color = textColor, style = MaterialTheme.typography.bodySmall)
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    Logd(TAG) { "autoDLPolicy: ${selectedPolicy.name} ${selectedPolicy.replace}" }
                                    runOnIOScope {
                                        realm.write { for (f in feedsToSet) { findLatest(f)?.let {
                                            Logd(TAG) { "feed episodeFilter: ${it.episodeFilter} episodeSortOrder: ${it.episodeSortOrder}" }
                                            it.autoDLEQs[index].autoDLPolicy = selectedPolicy
                                            if (selectedPolicy == AutoDLEQPolicy.FILTER_SORT) {
                                                it.autoDLEQs[index].episodeFilterADL = it.episodeFilter
                                                it.autoDLEQs[index].episodesSortOrderADL = it.episodeSortOrder
                                                episodesSortOrder = it.episodeSortOrder
                                                episodeFilter = it.episodeFilter
                                            }
                                        } } }
                                    }
                                    onDismiss()
                                }) { Text(stringResource(R.string.confirm_label)) }
                            },
                            dismissButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.cancel_label)) } }
                        )
                    }
                    //                    automation policy
                    Column(modifier = Modifier.padding(start = 20.dp, bottom = 5.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            val showDialog = remember { mutableStateOf(false) }
                            if (showDialog.value) AutoDLEQPolicyDialog(onDismiss = { showDialog.value = false })
                            Text(text = stringResource(R.string.feed_automation_policy) + ":", style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog.value = true })
                            Text(stringResource(selectedPolicy.resId), modifier = Modifier.padding(start = 20.dp))
                        }
                    }
                    if (selectedPolicy != AutoDLEQPolicy.FILTER_SORT) {
                        @OptIn(ExperimentalLayoutApi::class)
                        @Composable
                        fun AutoDownloadFilterDialog(filter: FeedAutoDLEQFilter, inexcl: ADLIncExc, onDismiss: () -> Unit, onConfirmed: (FeedAutoDLEQFilter) -> Unit) {
                            val exclude = inexcl == ADLIncExc.EXCLUDE
                            val terms = remember { (if (exclude) filter.excludeTerms else filter.includeTerms).toMutableStateList() }
                            var term by rememberSaveable { mutableStateOf("") }
                            var minimumEnabled by rememberSaveable { mutableStateOf(filter.hasMinDurationFilter()) }
                            var maximumEnabled by rememberSaveable { mutableStateOf(filter.hasMaxDurationFilter()) }
                            var minimum by rememberSaveable { mutableStateOf((filter.minDurationFilter / 60).coerceAtLeast(1).toString()) }
                            var maximum by rememberSaveable { mutableStateOf((filter.maxDurationFilter / 60).coerceAtLeast(1).toString()) }
                            var markPlayed by rememberSaveable { mutableStateOf(filter.markExcludedPlayed) }
                            val min = minimum.toIntOrNull()
                            val max = maximum.toIntOrNull()
                            val valid = !exclude || ((!minimumEnabled || min != null && min in 1..35791394) &&
                                (!maximumEnabled || max != null && max in 1..35791394) &&
                                (!minimumEnabled || !maximumEnabled || min != null && max != null && max >= min))
                            fun addTerm() {
                                val value = term.replace("\"", "").trim()
                                if (value.isNotEmpty() && value !in terms) terms.add(value)
                                term = ""
                            }
                            AlertDialog(onDismissRequest = onDismiss,
                                title = { Text(stringResource(if (exclude) R.string.episode_exclusive_filters_label else R.string.episode_inclusive_filters_label)) },
                                text = {
                                    Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(stringResource(R.string.episode_filters_description))
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            terms.forEach { value -> InputChip(selected = false, onClick = { terms.remove(value) },
                                                label = { Text(value) }, trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.delete_label)) }) }
                                        }
                                        OutlinedTextField(term, { term = it }, label = { Text(stringResource(R.string.add_term_hint)) },
                                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { addTerm() }),
                                            trailingIcon = { IconButton(onClick = { addTerm() }, enabled = term.isNotBlank()) { Icon(Icons.Default.Add, stringResource(R.string.ui_add_term)) } })
                                        if (exclude) {
                                            SettingsCheckbox(stringResource(R.string.exclude_shorter_than), minimumEnabled) { minimumEnabled = it }
                                            if (minimumEnabled) OutlinedTextField(minimum, { minimum = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                                label = { Text(stringResource(R.string.time_minutes)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = min == null || min !in 1..35791394)
                                            SettingsCheckbox(stringResource(R.string.exclude_longer_than), maximumEnabled) { maximumEnabled = it }
                                            if (maximumEnabled) OutlinedTextField(maximum, { maximum = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                                label = { Text(stringResource(R.string.time_minutes)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = max == null || max !in 1..35791394)
                                            SettingsCheckbox(stringResource(R.string.mark_excluded_episodes_played), markPlayed) { markPlayed = it }
                                            if (!valid) Text(stringResource(R.string.ux_filter_duration_error), color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }, confirmButton = {
                                    TextButton(enabled = valid, onClick = {
                                        addTerm()
                                        val value = terms.joinToString(" ") { "\"$it\"" }
                                        onConfirmed(if (exclude) FeedAutoDLEQFilter(filter.includeFilterRaw, value,
                                            if (minimumEnabled) min!! * 60 else -1, if (maximumEnabled) max!! * 60 else -1, markPlayed)
                                            else FeedAutoDLEQFilter(value, filter.excludeFilterRaw, filter.minDurationFilter, filter.maxDurationFilter, filter.markExcludedPlayed))
                                        onDismiss()
                                    }) { Text(stringResource(R.string.settings_save)) }
                                }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
                        }
                        //                    inclusive filter
                        Column(modifier = Modifier.padding(start = 20.dp)) {
                            Row(Modifier.fillMaxWidth()) {
                                val showDialog = remember { mutableStateOf(false) }
                                if (showDialog.value) AutoDownloadFilterDialog(feedToSet.autoDLEQs[index].autoDownloadFilter!!, ADLIncExc.INCLUDE, onDismiss = { showDialog.value = false }) { filter -> runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.autoDLEQs[index]?.autoDownloadFilter = filter } } } }
                                Text(text = stringResource(R.string.episode_inclusive_filters_label), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog.value = true })
                            }
                            Text(text = stringResource(R.string.episode_filters_description), style = MaterialTheme.typography.bodyMedium, color = textColor)
                        }
                        //                    exclusive filter
                        Column(modifier = Modifier.padding(start = 20.dp)) {
                            Row(Modifier.fillMaxWidth()) {
                                val showDialog = remember { mutableStateOf(false) }
                                if (showDialog.value) AutoDownloadFilterDialog(feedToSet.autoDLEQs[index].autoDownloadFilter!!, ADLIncExc.EXCLUDE, onDismiss = { showDialog.value = false }) { filter -> runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.autoDLEQs[index]?.autoDownloadFilter = filter } } } }
                                Text(text = stringResource(R.string.episode_exclusive_filters_label), style = CustomTextStyles.titleCustom, color = textColor, modifier = Modifier.clickable { showDialog.value = true })
                            }
                            Text(text = stringResource(R.string.episode_filters_description), style = MaterialTheme.typography.bodyMedium, color = textColor)
                        }
                    } else {
                        Column(modifier = Modifier.padding(start = 20.dp, bottom = 5.dp)) {
                            Text(stringResource(R.string.ui_sorted_by, stringResource(episodesSortOrder?.res ?: R.string.archive_automatic)), modifier = Modifier.padding(start = 10.dp))
                            Text(stringResource(R.string.ui_filtered_by), modifier = Modifier.padding(start = 10.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(start = 20.dp)) {
                                episodeFilter.propertySet.forEach { FilterChip(onClick = { }, label = { Text(it) }, selected = false) }
                            }
                        }
                    }
                }

                if (feedToSet.autoDLEQs.isNotEmpty() || feedsToSet.size > 1) ConfigAutoDLEQ(0)

                HorizontalDivider(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), thickness = DividerDefaults.Thickness, color = MaterialTheme.colorScheme.outlineVariant)
                //                    second algorithm
                var enabledSecond by remember { mutableStateOf(feedToSet.enabledSecondDLEQ) }
                SettingsSwitch(R.string.pref_enable_second_algorithm, R.string.pref_enable_second_algorithm_sum, enabledSecond) { checked ->
                    runOnIOScope {
                        realm.write { for (f in feedsToSet) findLatest(f)?.let { latest ->
                            if (checked) {
                                if (latest.autoDLEQs.size < 2) latest.autoDLEQs.add(AutoDLEQ())
                            } else if (latest.autoDLEQs.size == 2) latest.autoDLEQs.removeAt(1)
                            latest.enabledSecondDLEQ = checked
                        } }
                        withContext(Dispatchers.Main) { enabledSecond = checked }
                    }
                }

                if (enabledSecond && (feedToSet.autoDLEQs.size > 1 || feedsToSet.size > 1)) ConfigAutoDLEQ(1)
            }

            SettingsSection(R.string.settings_media_cleanup)
            //                    auto delete
            if (extClient?.attributes?.supportDownload != false || feedsToSet.size > 1) {
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        val showDialog = remember { mutableStateOf(false) }
                        @Composable
                        fun AutoDeleteDialog(onDismiss: () -> Unit) {
                            CommonPopupCard(onDismiss = { onDismiss() }) {
                                val (selectedOption, onOptionSelected) = remember { mutableStateOf(autoDeletePolicy) }
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FeedAutoDeleteOptions.forEach { text ->
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = (text == selectedOption),
                                                onCheckedChange = {
                                                    Logd(TAG) { "row clicked: $text $selectedOption" }
                                                    if (text != selectedOption) {
                                                        onOptionSelected(text)
                                                        val action_ = when (text) {
                                                            AutoDeleteAction.GLOBAL.tag -> AutoDeleteAction.GLOBAL
                                                            AutoDeleteAction.ALWAYS.tag -> AutoDeleteAction.ALWAYS
                                                            AutoDeleteAction.NEVER.tag -> AutoDeleteAction.NEVER
                                                            else -> AutoDeleteAction.GLOBAL
                                                        }
                                                        runOnIOScope { realm.write { for (f in feedsToSet) {
                                                            val client = clientByFeed(f)
                                                            if (client?.attributes?.supportDownload != false) findLatest(f)?.autoDeleteAction = action_
                                                        } } }
                                                        onDismiss()
                                                    }
                                                }
                                            )
                                            Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (showDialog.value) AutoDeleteDialog(onDismiss = { showDialog.value = false })
                        SettingsAction(stringResource(R.string.auto_delete_episode), stringResource(R.string.auto_delete_sum), value = if (feedToSet.autoDeleteAction == AutoDeleteAction.GLOBAL) stringResource(R.string.ux_effective_global, stringResource(if (appPrefs.autoDelete) R.string.on else R.string.off)) else stringResource(autoDeleteSummaryResId)) { showDialog.value = true }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.fillMaxWidth(), thickness = DividerDefaults.Thickness, color = MaterialTheme.colorScheme.outlineVariant)
            //                    repeat intervals
            Row(Modifier.fillMaxWidth()) {
                val showDialog = remember { mutableStateOf(false) }
                @Composable
                fun RepeatIntervalsDialog(onDismiss: () -> Unit) {
                    CommonPopupCard(onDismiss = onDismiss) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            var intervals = remember { feedToSet.repeatIntervals.toMutableList() }
                            if (intervals.isEmpty()) intervals = DEFAULT_INTERVALS.toMutableList()
                            val units = INTERVAL_UNITS.map { stringResource(it) }
                            for (i in intervals.indices) {
                                NumberEditor(intervals[i], label = stringResource(R.string.ui_in_units, units[i]), nz = false, instant = true, modifier = Modifier) { intervals[i] = it }
                            }
                            Button(onClick = {
                                runOnIOScope { realm.write { for (f in feedsToSet) { findLatest(f)?.repeatIntervals = intervals.toRealmList() } } }
                                onDismiss()
                            }) { Text(stringResource(R.string.confirm_label)) }
                        }
                    }
                }
                if (showDialog.value) RepeatIntervalsDialog(onDismiss = { showDialog.value = false })
                SettingsAction(stringResource(R.string.pref_feed_intervals), stringResource(R.string.pref_feed_intervals_sum)) { showDialog.value = true }
            }

            //                    authentication
            if ((feedToSet.id > 0 && !feedToSet.isLocal) || feedsToSet.size > 1) {
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        val showDialog = remember { mutableStateOf(false) }
                        @Composable
                        fun AuthenticationDialog(onDismiss: () -> Unit) {
                            val oldName = feedToSet.username.orEmpty()
                            val oldPassword = feedToSet.password.orEmpty()
                            var username by rememberSaveable { mutableStateOf(oldName) }
                            var password by remember { mutableStateOf(oldPassword) }
                            var visible by remember { mutableStateOf(false) }
                            var saving by remember { mutableStateOf(false) }
                            var failed by remember { mutableStateOf(false) }
                            val scope = rememberCoroutineScope()
                            val valid = username.isNotBlank() || password.isBlank()
                            AlertDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text(stringResource(R.string.authentication_label)) },
                                text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    OutlinedTextField(username, { username = it; failed = false }, enabled = !saving, singleLine = true,
                                        label = { Text(stringResource(R.string.ui_username)) }, modifier = Modifier.fillMaxWidth(), isError = !valid)
                                    OutlinedTextField(password, { password = it; failed = false }, enabled = !saving, singleLine = true,
                                        label = { Text(stringResource(R.string.ui_password)) }, modifier = Modifier.fillMaxWidth(),
                                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                                    SettingsCheckbox(stringResource(R.string.ux_show_password), visible) { visible = it }
                                    if (failed) Text(stringResource(R.string.ux_save_failed), color = MaterialTheme.colorScheme.error)
                                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                                } }, confirmButton = {
                                    TextButton(enabled = !saving && valid && (username != oldName || password != oldPassword), onClick = {
                                        saving = true
                                        val targets = feedsToSet.toList()
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) { realm.write { for (f in targets) if (!f.isLocal) findLatest(f)?.let {
                                                    it.username = username; it.password = password
                                                } } }
                                                FeedUpdater(targets).start()
                                                onDismiss()
                                            } catch (e: kotlinx.coroutines.CancellationException) { throw e
                                            } catch (e: Exception) { failed = true; UserError.Save.report(TAG, e)
                                            } finally { saving = false }
                                        }
                                    }) { Text(stringResource(R.string.settings_save)) }
                                }, dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } })
                        }
                        if (showDialog.value) AuthenticationDialog(onDismiss = { showDialog.value = false })
                        SettingsAction(stringResource(R.string.authentication_label), stringResource(R.string.authentication_descr)) { showDialog.value = true }
                    }
                }
            }
            // edit feed url
            if (feedToSet.id > MAX_SYNTHETIC_ID) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.ui_podcast_url), style = CustomTextStyles.titleCustom)
                        Spacer(Modifier.weight(1f))
                        @Composable
                        fun EditUrlSettingsDialog(onDismiss: () -> Unit) {
                            var url by remember { mutableStateOf(feedToSet.downloadUrl ?: "") }
                            AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = onDismiss, title = { Text(stringResource(R.string.edit_url_menu)) },
                                text = {
                                    Column {
                                        Text(stringResource(R.string.edit_url_confirmation_msg))
                                        TextField(value = url, onValueChange = { url = it }, modifier = Modifier.fillMaxWidth())
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        runOnIOScope {
                                            feedToSet = upsert(feedToSet) { it.downloadUrl = url }
                                            FeedUpdater(listOf(feedToSet)).start()
                                        }
                                        onDismiss()
                                    }) { Text(stringResource(R.string.OK)) }
                                },
                                dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } }
                            )
                        }

                        var showDialog by remember { mutableStateOf(false) }
                        if (showDialog) EditUrlSettingsDialog { showDialog = false }
                        IconButton(onClick = { showDialog = true }) { Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.ui_edit_url)) }
                    }
                    Text(text = feedToSet.downloadUrl ?: "", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 15.dp))
                }
            }
        }
    }
    }
}
