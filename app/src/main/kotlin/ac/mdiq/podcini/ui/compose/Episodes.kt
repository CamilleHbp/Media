package ac.mdiq.podcini.ui.compose

import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsCheckbox
import ac.mdiq.podcini.ui.screens.prefscreens.SettingsAction

import ac.mdiq.podcini.storage.model.playedPercentage
import ac.mdiq.podcini.storage.model.displayName
import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import androidx.compose.foundation.selection.selectable
import ac.mdiq.podcini.utils.UserError
import ac.mdiq.podcini.R
import ac.mdiq.podcini.automation.cancel
import ac.mdiq.podcini.automation.cancelTimer
import ac.mdiq.podcini.automation.playEpisodeAtTime
import ac.mdiq.podcini.automation.reset
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.MediaPlayerBase
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.shared.nowInMillis
import ac.mdiq.podcini.sourcing.DiscoveredReceiver
import ac.mdiq.podcini.sourcing.clientByEpisode
import ac.mdiq.podcini.sourcing.clientByFeed
import ac.mdiq.podcini.sourcing.clientsHaveLikeCounts
import ac.mdiq.podcini.sourcing.clientsHaveViewCounts
import ac.mdiq.podcini.sourcing.download.RequestType
import ac.mdiq.podcini.sourcing.isExtFeed
import ac.mdiq.podcini.sourcing.listenForUDPBroadcasts
import ac.mdiq.podcini.sourcing.sendEpisodes
import ac.mdiq.podcini.storage.database.addToAssQueue
import ac.mdiq.podcini.storage.database.addToQueue
import ac.mdiq.podcini.storage.database.allFeeds
import ac.mdiq.podcini.storage.database.allowForAutoDelete
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.deleteMedia
import ac.mdiq.podcini.storage.database.eraseEpisodes
import ac.mdiq.podcini.storage.database.queuesLive
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.removeFromAllQueues
import ac.mdiq.podcini.storage.database.removeFromAllQueuesQuiet
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.shelveToFeed
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.database.upsertBlkEmb
import ac.mdiq.podcini.storage.model.CaptionCue
import ac.mdiq.podcini.storage.model.DownloadResult
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.Feed.Companion.DEFAULT_INTERVALS
import ac.mdiq.podcini.storage.model.Feed.Companion.INTERVAL_UNITS
import ac.mdiq.podcini.storage.model.Feed.Companion.intervalMillis
import ac.mdiq.podcini.storage.model.Timer
import ac.mdiq.podcini.storage.model.Todo
import ac.mdiq.podcini.storage.specs.EpisodeFilter
import ac.mdiq.podcini.storage.specs.EpisodeFilter.EpisodesFilterGroup
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.fromCode
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.storage.utils.durationStringAdapt
import ac.mdiq.podcini.storage.utils.durationStringFull
import ac.mdiq.podcini.storage.utils.durationStringShort
import ac.mdiq.podcini.storage.utils.loadChapters
import ac.mdiq.podcini.storage.utils.toAndroidUri
import ac.mdiq.podcini.sync.SynchronizationSettings.isSyncProviderConnected
import ac.mdiq.podcini.sync.model.EpisodeAction
import ac.mdiq.podcini.sync.queue.SynchronizationQueueSink
import ac.mdiq.podcini.ui.actions.ActionButton.Companion.playVideoIfNeeded
import ac.mdiq.podcini.ui.screens.SearchBy
import ac.mdiq.podcini.ui.utils.SearchAlgo
import ac.mdiq.podcini.ui.utils.ShownotesCleaner
import ac.mdiq.podcini.ui.utils.ShownotesWebView
import ac.mdiq.podcini.utils.EventFlow
import ac.mdiq.podcini.utils.FlowEvent
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import ac.mdiq.podcini.utils.Logs
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.formatDateTimeFlex
import ac.mdiq.podcini.utils.fullDateTimeString
import ac.mdiq.podcini.utils.sessionLogsFlow
import ac.mdiq.podcini.utils.shareFile
import ac.mdiq.podcini.utils.shareText
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.Gravity
import androidx.collection.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.text.HtmlCompat
import androidx.core.text.parseAsHtml
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import io.github.xilinjia.krdb.ext.realmListOf
import io.github.xilinjia.krdb.query.Sort
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.format
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.io.File
import kotlin.time.Instant

private const val TAG = "ComposeEpisodes"

@Composable
fun ShareDialog(item: Episode, onDismiss: () -> Unit) {
    val context = LocalContext.current

    var option by remember { mutableIntStateOf(1) }
    var withPosition by remember { mutableStateOf(false) }
    var withComment by remember { mutableStateOf(false) }
    AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.share_label), style = CustomTextStyles.titleCustom) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == 1, onClick = { option = 1 })
                    Text(stringResource(R.string.share_dialog_for_social))
                }
                if (option == 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp)) {
                        Checkbox(checked = withPosition, onCheckedChange = { withPosition = it })
                        Text(stringResource(R.string.share_playback_position_dialog_label))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp)) {
                        Checkbox(checked = withComment, onCheckedChange = { withComment = it })
                        Text(stringResource(R.string.include_comment))
                    }
                }
                if (!item.downloadUrl.isNullOrBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == 2, onClick = { option = 2 })
                    Text(stringResource(R.string.share_dialog_media_address))
                }
                if (item.downloaded) Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == 3, onClick = { option = 3 })
                    Text(stringResource(R.string.share_dialog_media_file_label))
                }
                if (!item.description.isNullOrBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == 4, onClick = { option = 4 })
                    Text(stringResource(R.string.share_notes_label))
                }
                if (!item.transcript.isNullOrBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == 5, onClick = { option = 5 })
                    Text(stringResource(R.string.share_transcript))
                }
                if (item.captionCues.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == 6, onClick = { option = 6 })
                    Text(stringResource(R.string.share_captions))
                }
            }
        },
        confirmButton = {
            val authorityText = stringResource(R.string.provider_authority)
            TextButton(onClick = {
                when (option) {
                    1 -> {
                        var text: String? = item.feed?.title + ": " + item.title
                        if (withComment) text += """
                            ${item.comment}
                        """.trimIndent()
                        val context = getAppContext()
                        var pos = 0
                        if (withPosition) {
                            text += """
                
                            ${context.getString(R.string.share_starting_position_label)}: ${durationStringFull(pos)}
                            """.trimIndent()
                            pos = item.position
                        }
                        val link = item.linkOrFeedlink
                        if (link != null) {
                            text += """
                
                
                            ${context.getString(R.string.share_dialog_episode_website_label)}: $link
                            """.trimIndent()
                        }
                        if (item.downloadUrl != null) {
                            text += """
                
                
                            ${context.getString(R.string.share_dialog_media_file_label)}: ${item.downloadUrl}
                            """.trimIndent()
                            if (withPosition) text += "#t=" + pos / 1000
                        }
                        context.shareText(text!!, R.string.share_url_label)
                    }
                    2 -> context.shareText(item.downloadUrl!!, R.string.share_url_label)
                    3 -> {
                        val furl = item.fileUrl
                        if (!furl.isNullOrEmpty()) {
                            val fileUri = FileProvider.getUriForFile(context, authorityText, File(furl))
                            if (fileUri != null) context.shareFile(fileUri, item.mimeType?:"", R.string.share_file_label)
                            else UserError.Share.report(TAG, localizedString(R.string.message_share_file_failed_fileuri_is_null))
                        }
                    }
                    4 -> {
                        val shareText = item.description!!.parseAsHtml(HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
                        context.shareText(shareText, R.string.share_notes_label)
                    }
                    5 -> context.shareText(item.transcript!!, R.string.share_transcript)
                    6 -> context.shareText(item.joinCaptions(), R.string.share_captions)
                }
                onDismiss()
            }) { Text(text = stringResource(R.string.OK)) }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.cancel_label)) } }
    )
}

val webDataCache = LruCache<Long, String>(10)

fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun TranscriptDialog(episode: Episode, player:  MediaPlayerBase? = null, cueIndex: Int = -1, onDismiss: () -> Unit) {
    Dialog(properties = DialogProperties(usePlatformDefaultWidth = false), onDismissRequest = onDismiss) {
        var isExpanded by remember { mutableStateOf(false) }
        val dialogWindowProvider = LocalView.current.parent as? DialogWindowProvider
        dialogWindowProvider?.window?.setGravity(if (isExpanded) Gravity.TOP else Gravity.CENTER)
        Surface(shape = RoundedCornerShape(4.dp), border = BorderStroke(1.dp, borderColor), modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).then(
            if (isExpanded) Modifier.fillMaxHeight(0.80f) else { Modifier.height(300.dp) }
        )) {
            var selectMode by remember { mutableStateOf(false) }
            val selected = remember { mutableStateSetOf<CaptionCue>() }
            Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp)) {
                var letScroll by remember { mutableStateOf(player != null) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (player != null) Icon(imageVector = ImageVector.vectorResource(R.drawable.outline_center_focus_strong_24), tint = if (letScroll) Color.Green else Color.Red, contentDescription = stringResource(R.string.ui_center), modifier = Modifier.padding(start = 10.dp).clickable { letScroll = !letScroll })
                    Spacer(Modifier.weight(1f))
                    Icon(imageVector = ImageVector.vectorResource(R.drawable.outline_expansion_panels_24), tint = textColor, contentDescription = stringResource(R.string.ui_expand), modifier = Modifier.padding(end = 10.dp).clickable { isExpanded = !isExpanded })
                }
                val listState = rememberLazyListState()
                LaunchedEffect(cueIndex, letScroll) {
                    if (cueIndex < 0 || !letScroll) return@LaunchedEffect
                    val viewportHeight = listState.layoutInfo.viewportSize.height
                    if (viewportHeight == 0) return@LaunchedEffect
                    listState.animateScrollToItem(index = cueIndex, scrollOffset = 2 * (-viewportHeight) / 5)
                }
                LaunchedEffect(listState) { listState.interactionSource.interactions.collect { interaction -> when (interaction) {is DragInteraction.Start -> letScroll = false } } }
                LazyColumn(state = listState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    itemsIndexed(episode.captionCues) { i, c ->
                        val color = if (cueIndex == -1 || i == cueIndex) textColor else textColor.copy(alpha = 0.75f)
                        var isSelected by remember(i,  selectMode, selected.size) { mutableStateOf( selectMode && c in selected ) }
                        Text("${durationStringAdapt(c.startMs.toInt())}| ${c.speaker}: ${c.text}", color = color, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.then(if (i == cueIndex) Modifier.border(width = 1.dp, color = borderColor.copy(alpha = 0.5f)) else Modifier).background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface).combinedClickable(
                            onClick = {
                                if (selectMode) {
                                    if (c in selected) selected.remove(c)
                                    else selected.add(c)
                                } else player?.seekTo(c.startMs.toInt() + episode.transcriptStartPos)
                            },
                            onLongClick = {
                                letScroll = false
                                selectMode = !selectMode
                                if (selectMode) selected.add(c)
                                else selected.clear()
                            }
                        ) )
                    }
                }
                if (selected.isNotEmpty()) {
                    HorizontalDivider()
                    TextButton(modifier = Modifier.align(Alignment.End), onClick = {
                        val selList = selected.sortedBy { it.startMs }
                        runOnIOScope {
                            val commentText = buildString {
                                for (t in selList) {
                                    if (isNotEmpty()) append('\n')
                                    append(durationStringAdapt(t.startMs.toInt()))
                                    append("| ")
                                    append(t.speaker)
                                    append(": ")
                                    append(t.text)
                                }
                            }
                            upsert(episode) {
                                it.marks.add(selList[0].startMs)
                                it.addComment(commentText)
                            }
                        }
                        selected.clear()
                        selectMode = false
                    }) { Text(text = stringResource(R.string.save)) }
                }
            }
        }
    }
}

@Composable
fun TranscriptMeta(episode: Episode) {
    val context by rememberUpdatedState(LocalContext.current)
    var transIndex by remember { mutableIntStateOf(if (episode.captionCues.isNotEmpty()) episode.transcriptIndex else -1) }
    for (i in episode.transcriptMetas.indices) {
        val t = episode.transcriptMetas[i]
        Column(modifier = Modifier.padding(start = 20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = transIndex == i, onCheckedChange = {
                    transIndex = if (transIndex != i) i else -1
                    if (transIndex >= 0 && (transIndex != episode.transcriptIndex || episode.captionCues.isEmpty())) runOnIOScope { episode.fetchCaption(transIndex) }
                    Logt(TAG, context.getString(R.string.transcript_fetched))
                })
                Spacer(Modifier.width(20.dp))
                Text(text = t.language ?: stringResource(R.string.ui_unknown_language), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(20.dp))
                Text(text = t.type ?: stringResource(R.string.ui_unknown_type), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(20.dp))
                Text(text = t.rel ?: "", style = MaterialTheme.typography.bodyMedium)
            }
            Text(text = t.url ?: stringResource(R.string.ui_unavailable), style = MaterialTheme.typography.bodySmall, maxLines = 1, modifier = Modifier.clickable {
                ContextCompat.getSystemService(context, ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), t.url ?: "No url"))
                Logt(TAG, localizedString(R.string.message_url_copied_to_clipboard))
            })
        }
    }
}

@Composable
fun EpisodeDetails(episode: Episode, fetchWebdata: Boolean = true, fetchChapters: Boolean = false) {
    val context by rememberUpdatedState(LocalContext.current)
    val activity = context.findActivity() ?: error("WebView requires an Activity context")

    var webviewData by remember { mutableStateOf<String?>("") }
    var playerLocal: ExoPlayer? by remember { mutableStateOf(null) }

    var showEditComment by remember { mutableStateOf(false) }
    var showTagsSettingDialog by remember { mutableStateOf(false) }
    var showTodoDialog by remember { mutableStateOf(false) }
    var onTodo by remember { mutableStateOf<Todo?>(null) }

    LaunchedEffect(Unit) { if (fetchChapters) withContext(Dispatchers.IO) { loadChapters(episode, false) }}  // TODO: test

    if (showEditComment) {
        var commentText by remember { mutableStateOf(TextFieldValue(episode.compileCommentText())) }
        CommentEditingDialog(textState = commentText, onTextChange = { commentText = it }, onDismiss = { showEditComment = false},
            onSave = { runOnIOScope { upsert(episode) { it.addComment(commentText.text, addition = false) } } })
    }
    if (showTagsSettingDialog) MediaTagsDialog(listOf(episode.id)) { showTagsSettingDialog = false }
    if (showTodoDialog) TodoDialog(episode, onTodo) { showTodoDialog = false}

    val sessionLogs by sessionLogsFlow.collectAsStateWithLifecycle()
    val playerLogs = remember(episode.id) { sessionLogs.filter { it.contains(episode.id.toString()) } }
    val dlLogs = remember(episode.id) { realm.query(DownloadResult::class).query("feedfileId == ${episode.id} AND feedfileType == ${RequestType.FEEDMEDIA.code}").sort("completionTime",  Sort.DESCENDING).find() }

    LaunchedEffect(episode.id, fetchWebdata) {
        Logd(TAG) { "LaunchedEffect(episode, episodeId)" }
        suspend fun buildCleanedNotes(curItem: Episode, shownotesCleaner: ShownotesCleaner?): Pair<Episode, String?> {
            var curItem_ = curItem
            val url = curItem_.downloadUrl
            var cleanedNotes: String? = null
            val client = clientByEpisode(curItem_)
            if (client != null && curItem_.description?.startsWith("Short:") == true) {
                Logd(TAG) { "buildCleanedNotes getting extended description: ${curItem_.title}" }
                try {
                    val desc = client.withProvider { it.getEpisodeDescription(url) }
                    cleanedNotes = if (!desc.isNullOrBlank()) {
                        curItem_ = upsertBlk(curItem_) { it.description = desc }
                        shownotesCleaner?.processShownotes(desc, curItem_.duration)
                    } else shownotesCleaner?.processShownotes(curItem_.description ?: "", curItem_.duration)
                } catch (e: Exception) { UserError.Content.report(TAG, e, localizedString(R.string.message_streaminfo_error)) }
            } else cleanedNotes = shownotesCleaner?.processShownotes(curItem_.description ?: "", curItem_.duration)
            return Pair(curItem_, cleanedNotes)
        }
        if (fetchWebdata) {
            webviewData = webDataCache[episode.id]
            if (webviewData.isNullOrBlank()) {
//                Logd(TAG) { "description: ${episode.description}" }
                webviewData = withContext(Dispatchers.IO) { buildCleanedNotes(episode, ShownotesCleaner()).second }
                if (!webviewData.isNullOrBlank()) webDataCache.put(episode.id, webviewData!!)
            }
        }
    }

    LaunchedEffect(episode.id, episode.clips.size) {
        if (episode.clips.isNotEmpty()) {
            if (playerLocal == null) playerLocal = ExoPlayer.Builder(getAppContext()).build()
        } else {
            playerLocal?.release()
            playerLocal = null
        }
    }

    LaunchedEffect(Unit) {
        if (episode.transcriptMetas.isNotEmpty() && isExtFeed(episode.feed)) {
            Logd(TAG) { "resetting transcriptMetas" }
            val url = episode.transcriptMetas[0].url
            val expireTime = url?.let { Uri.parse(it).getQueryParameter("expire")?.toLongOrNull() }
            if (expireTime != null && expireTime <= nowInMillis() / 1000) {
                upsert(episode) {
                    it.transcriptMetas = realmListOf()
                    it.transcriptIndex = -1
                }
            }
        }
    }

    Column {
        ReadEpisodeAloud(episode)
        if (!webviewData.isNullOrBlank()) {
            Text(stringResource(R.string.description_label), color = textColor, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp))
            AndroidView(modifier = Modifier.fillMaxSize(),
                factory = {
                    ShownotesWebView(activity).apply {
                        setTimecodeSelectedListener { time: Int -> theatres[0].mPlayerFlow.value?.seekTo(time) }
                        setPageFinishedListener { postDelayed({ }, 50) }
                    } },
                update = { view ->
                    val currentTag = view.tag as? String
                    if (currentTag != webviewData) {
                        view.tag = webviewData
                        view.loadDataWithBaseURL("about:blank", webviewData.orEmpty(), "text/html", "utf-8", "about:blank")
                    }
            })
        }
        if (episode.lastPlayedTime > 0 || (episode.playedPercentage ?: 0) > 0)
            EpisodePlaybackHistory(episode, Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp))
        if (episode.aiContent == true) Text(stringResource(R.string.is_ai_content), color = textColor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp))
        if (episode.transcriptMetas.isNotEmpty()) {
            var showTransOptions by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.transcript_selections), color = textColor, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp))
                Spacer(Modifier.width(20.dp))
                Checkbox(checked = showTransOptions, onCheckedChange = { showTransOptions = it })
            }
            if (showTransOptions) TranscriptMeta(episode)
        }

        if (episode.todos.isNotEmpty()) {
            var showTodos by remember { mutableStateOf(false) }
            var showDone by remember { mutableStateOf(false) }
            Row(modifier = Modifier.padding(start = 15.dp, end = 10.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ui_todos), color = MaterialTheme.colorScheme.primary, style = CustomTextStyles.titleCustom, modifier = Modifier.clickable {
                    onTodo = null
                    showTodoDialog = true
                })
                Spacer(Modifier.width(20.dp))
                Checkbox(checked = showTodos, onCheckedChange = { showTodos = it })
                Text(text = stringResource(R.string.show), style = MaterialTheme.typography.bodyMedium)
                if (showTodos) {
                    Spacer(Modifier.width(20.dp))
                    Checkbox(checked = showDone, onCheckedChange = { showDone = it })
                    Text(text = stringResource(R.string.show_done), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (showTodos) Column(modifier = Modifier.padding(start = 20.dp).fillMaxWidth()) {
                val localTime = remember { nowInMillis() }
                for (todo in episode.todos) {
                    var done by remember(todo) { mutableStateOf(todo.completed) }
                    if (!done || showDone) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = done, onCheckedChange = {
                                done = it
                                upsertBlkEmb(todo) { todo -> todo.completed = done }
                            })
                            Text(text = todo.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clickable {
                                onTodo = todo
                                showTodoDialog = true
                            })
                            Spacer(Modifier.weight(1f))
                            Icon(ImageVector.vectorResource(id = R.drawable.ic_delete), contentDescription = stringResource(R.string.ui_delete), modifier = Modifier.padding(end = 15.dp).clickable { upsertBlk(episode) { it.todos.remove(todo) } })
                        }
                        Row {
                            if (todo.dueTime > 0) {
                                val dueText = remember(todo.dueTime) { "D:" + formatDateTimeFlex(todo.dueTime) }
                                val bgColor = if (localTime > todo.dueTime) Color.Cyan else MaterialTheme.colorScheme.surface
                                Text(dueText, color = textColor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.background(bgColor).alignBy(FirstBaseline))
                            }
                            if (todo.note.isNotBlank()) Text(text = todo.note, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp).alignBy(FirstBaseline))
                        }
                    }
                }
            }
        }

        LibraryMetadataLinks(episode) { showTagsSettingDialog = true }
        if (episode.comment.isNotBlank()) {
            Text(stringResource(R.string.comments), color = MaterialTheme.colorScheme.primary, style = CustomTextStyles.titleCustom, modifier = Modifier.padding(start = 15.dp, top = 5.dp, bottom = 5.dp).clickable { showEditComment = true })
            Text(episode.comment, color = textColor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 15.dp, bottom = 5.dp))
        }
        if (episode.marks.isNotEmpty()) {
            var markToRemove by remember { mutableLongStateOf(0L) }
            if (markToRemove != 0L) {
                AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = { markToRemove = 0L }, text = { Text(stringResource(R.string.ask_remove_mark, markToRemove)) }, confirmButton = {
                    TextButton(onClick = {
                        upsertBlk(episode) { it.marks.remove(markToRemove) }
                        markToRemove = 0L
                    }) { Text(stringResource(R.string.confirm_label)) }
                }, dismissButton = { TextButton(onClick = { markToRemove = 0L }) { Text(stringResource(R.string.cancel_label)) } })
            }
            Text(stringResource(R.string.marks), style = CustomTextStyles.titleCustom, modifier = Modifier.padding(start = 15.dp, top = 5.dp, bottom = 5.dp))
            FlowRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                episode.marks.forEach { mark ->
                    FilterChip(label = { Text(durationStringShort(mark, false)) }, selected = false,
                        onClick = {
                            if (episode.id == theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id) {
                                if (!theatres[0].mPlayerFlow.value!!.isPlaying) theatres[0].mPlayerFlow.value?.play()
                                theatres[0].mPlayerFlow.value?.seekTo(mark.toInt())
                            } else Logt(TAG, context.getString(R.string.play_mark_msg))
                        },
                        trailingIcon = { Icon(imageVector = Icons.Filled.Delete, contentDescription = stringResource(R.string.ui_delete), modifier = Modifier.size(FilterChipDefaults.IconSize).padding(start = 3.dp).clickable { markToRemove = mark }) }
                    )
                }
            }
        }

        if (episode.clips.isNotEmpty()) {
            var cliptToRemove by remember { mutableStateOf("") }
            if (cliptToRemove.isNotBlank()) {
                AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = { cliptToRemove = "" }, text = { Text(stringResource(R.string.ask_remove_clip, cliptToRemove.substringBefore("."))) }, confirmButton = {
                    TextButton(onClick = {
                        runOnIOScope {
                            episode.getClipFile(cliptToRemove).delete()
                            upsert(episode) { it.clips.remove(cliptToRemove) }
                            withContext(Dispatchers.Main) { cliptToRemove = "" }
                        }
                    }) { Text(stringResource(R.string.confirm_label)) }
                }, dismissButton = { TextButton(onClick = { cliptToRemove = "" }) { Text(stringResource(R.string.cancel_label)) } })
            }
            Text(stringResource(R.string.clips), style = CustomTextStyles.titleCustom, modifier = Modifier.padding(start = 15.dp, top = 5.dp, bottom = 5.dp))
            FlowRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                episode.clips.forEach { clip ->
                    FilterChip(label = { Text(clip.substringBefore(".")) }, selected = false,
                        onClick = {
                            val file = episode.getClipFile(clip)
                            val uri = file.toAndroidUri()
                            Logd(TAG) { "clip file: ${file.absPath} uri: $uri" }
                            if (playerLocal != null && uri != null && runBlocking { file.exists() }) {
                                playerLocal!!.setMediaItem(MediaItem.fromUri(uri))
                                playerLocal!!.prepare()
                                playerLocal!!.play()
                            } else UserError.Share.report(TAG, localizedString(R.string.message_clip_file_doesn_t_exist, (file.absPath).toString()))
                        },
                        trailingIcon = { Icon(imageVector = Icons.Filled.Delete, contentDescription = stringResource(R.string.ui_delete), modifier = Modifier.size(FilterChipDefaults.IconSize).padding(start = 3.dp).clickable { cliptToRemove = clip }) }
                    )
                }
            }
        }
        //        Logd(TAG) { "episode.related: ${episode.related.size}" }
        if (episode.related.isNotEmpty()) {
            var showTodayStats by remember { mutableStateOf(false) }
            if (showTodayStats) RelatedEpisodesDialog(episode) { showTodayStats = false }
            Text(stringResource(R.string.related), color = MaterialTheme.colorScheme.primary, style = CustomTextStyles.titleCustom, modifier = Modifier.padding(start = 15.dp, top = 10.dp, bottom = 10.dp).clickable {
                showTodayStats = true
            })
        }

        //                    if (!episode?.chapters.isNullOrEmpty()) Text(stringResource(id = R.string.chapters_label), color = textColor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 15.dp, top = 10.dp, bottom = 5.dp).clickable(onClick = { showChaptersDialog = true }))
        if (episode.chapters.isNotEmpty()) {
            val chapters = remember { episode.chapters }
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Text(stringResource(R.string.chapters_label))
                var curChapterIndex by remember { mutableIntStateOf(-1) }
                for (index in chapters.indices) {
                    val ch = remember(index) { chapters[index] }
                    //            Text(ch.link?: "")
                    Row(modifier = Modifier.clickable {
                        when {
                            theatres[0].mPlayerFlow.value?.curMediaFlow?.value?.id == episode.id -> {
                                if (!theatres[0].mPlayerFlow.value!!.isPlaying) theatres[0].mPlayerFlow.value?.play()
                                theatres[0].mPlayerFlow.value?.seekTo(ch.start.toInt())
                            }
                            theatres[1].mPlayerFlow.value?.curMediaFlow?.value?.id == episode.id -> {
                                if (!theatres[1].mPlayerFlow.value!!.isPlaying) theatres[1].mPlayerFlow.value?.play()
                                theatres[1].mPlayerFlow.value?.seekTo(ch.start.toInt())
                            }
                            else -> {
                                PlaybackStarter(episode).start(0)
                                playVideoIfNeeded(episode)
                                theatres[0].mPlayerFlow.value?.seekTo(ch.start.toInt())
                            }
                        }
                        curChapterIndex = index
                    }) {
                        Text(durationStringFull(ch.start.toInt()), color = buttonColor, modifier = Modifier.padding(end = 5.dp))
                        Text(ch.title ?: stringResource(R.string.archive_no_title), color = textColor, fontWeight = if (index == curChapterIndex) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }

        if (dlLogs.isNotEmpty() || playerLogs.isNotEmpty()) {
            var showLogs by remember { mutableStateOf(false) }
            Text(stringResource(R.string.logs), color = MaterialTheme.colorScheme.primary, style = CustomTextStyles.titleCustom, modifier = Modifier.padding(start = 15.dp, top = 16.dp, bottom = 4.dp).clickable { showLogs = !showLogs})
            if (showLogs) Column(modifier = Modifier.padding(10.dp)) {
                for (log in dlLogs) {
                    val message = stringResource(if (!log.isSuccessful) R.string.failed else R.string.download_successful)
                    Row {
                        Text(formatDateTimeFlex(log.completionTime))
                        Text(": $message", color = textColor)
                    }
                    if (!log.isSuccessful) {
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text(log.reasonDetailed)
                            Text(stringResource(log.reason?.res ?: R.string.download_error_error_unknown))
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
                for (log in playerLogs) Text(log.replace(episode.id.toString(), ""))
            }
        }
    }
}

@Composable
fun RelatedEpisodesDialog(episode: Episode, onDismiss: () -> Unit) {
    // TODO: somehow, episode is not updated after unrelate
    AlertDialog(properties = DialogProperties(usePlatformDefaultWidth = false), modifier = Modifier.fillMaxWidth().height(300.dp).padding(5.dp).border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = { onDismiss() },  confirmButton = {},
        text = {
            Logd(TAG) { "episode.related: ${episode.related.size}" }
            EpisodeLazyColumn(episode.related.toList(), layoutMode = LayoutMode.FeedTitle.code, forceFeedImage = true, showActionButtons = false,
                preparePlayback = { e1 ->
                    runOnIOScope {
                        realm.write {
                            val es = query(Episode::class, "id IN $0", listOf(episode.id, e1.id)).find()
                            if (es.size == 2) {
                                es[0].related.remove(es[1])
                                es[1].related.remove(es[0])
                            }
                        }
                    }
                } ) },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.cancel_label)) } } )
}

@Composable
fun ChooseRatingDialog(selected: List<Episode>, onDismiss: () -> Unit) {
    val items = remember(ReferenceKey(selected)) { if (selected is EpisodeSelection) selected.frozen() else selected }
    val commonRating by produceState<Int?>(null, ReferenceKey(items)) {
        value = withContext(Dispatchers.Default) {
            val first = items.firstOrNull()?.rating
            var same = true
            for ((i, item) in items.withIndex()) {
                if (i % 250 == 0) kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (item.rating != first) { same = false; break }
            }
            first?.takeIf { same }
        }
    }
    CommonPopupCard(onDismiss = onDismiss) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.archive_choose_rating), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.archive_rate_help), style = MaterialTheme.typography.bodyMedium)
            for (rating in Rating.entries.reversed()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)
                    .selectable(selected = commonRating == rating.code, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = {
                        runOnIOScope { ac.mdiq.podcini.storage.database.updateEpisodeBatches(items, { it.setRating(rating) }) }
                        onDismiss()
                    })) {
                    RadioButton(selected = commonRating == rating.code, onClick = null)
                    Icon(imageVector = ImageVector.vectorResource(id = rating.res), null)
                    Text(stringResource(rating.labelRes), Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
fun PlayStateDialog(selected: List<Episode>, onDismiss: () -> Unit, futureCB: (EpisodeState)->Unit, ignoreCB: ()->Unit) {
    val items = remember(ReferenceKey(selected)) { if (selected is EpisodeSelection) selected.frozen() else selected }
    CommonPopupCard(onDismiss = onDismiss) {
        val appPrefs by appPrefsFlow!!.collectAsStateWithLifecycle()
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (state in EpisodeState.entries.reversed()) {
                if (state.userSet) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp).clickable {
                        when (state) {
                            EpisodeState.IGNORED -> ignoreCB()
                            EpisodeState.AGAIN, EpisodeState.LATER -> futureCB(state)
                            else -> runOnIOScope {
                                val ended = HashMap<Long, Boolean>()
                                ac.mdiq.podcini.storage.database.updateEpisodeBatches(items, { item ->
                                    val almost = item.hasAlmostEnded(); ended[item.id] = almost
                                    item.setPlayState(state, almost)
                                    if (state == EpisodeState.PLAYED && almost) item.playbackCompletionTime = nowInMillis()
                                }) { batch -> for (e in batch) {
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    val hasAlmostEnded = ended.remove(e.id) == true
                                    var item_ = e
                                    when (state) {
                                        EpisodeState.UNPLAYED -> {
                                            if (isSyncProviderConnected && item_.feed?.isLocal != true) {
                                                val actionNew: EpisodeAction = EpisodeAction.Builder(item_, EpisodeAction.NEW).currentTimestamp().build()
                                                SynchronizationQueueSink.enqueueEpisodeActionIfSyncActive(actionNew)
                                            }
                                        }
                                        EpisodeState.PLAYED -> {
                                            val shouldAutoDelete = if (item_.feed == null) false else allowForAutoDelete(item_.feed!!)
                                            if (hasAlmostEnded && shouldAutoDelete) {
                                                item_ = deleteMedia(item_)
                                                if (appPrefs.deleteRemovesFromQueue) removeFromAllQueues(listOf(item_))
                                            } else if (appPrefs.removeFromQueueMarkPlayed) removeFromAllQueues(listOf(item_))
                                            if (item_.feed?.isLocal != true && isSyncProviderConnected) { // not all items have media, Gpodder only cares about those that do
                                                val actionPlay: EpisodeAction = EpisodeAction.Builder(item_, EpisodeAction.PLAY).currentTimestamp().started(item_.duration / 1000).position(item_.duration / 1000).total(item_.duration / 1000).build()
                                                SynchronizationQueueSink.enqueueEpisodeActionIfSyncActive(actionPlay)
                                            }
                                        }
                                        EpisodeState.QUEUE -> if (item_.feed?.queue != null) addToAssQueue(listOf(e))
                                        EpisodeState.PASSED, EpisodeState.SKIPPED -> {
                                            val shouldAutoDelete = if (item_.feed == null) false else allowForAutoDelete(item_.feed!!)
                                            if (shouldAutoDelete) {
                                                item_ = deleteMedia(item_)
                                                if (appPrefs.deleteRemovesFromQueue) removeFromAllQueues(listOf(item_))
                                            } else if (appPrefs.removeFromQueueMarkPlayed) removeFromAllQueues(listOf(item_))
                                            if (item_.feed?.isLocal != true && isSyncProviderConnected) { // not all items have media, Gpodder only cares about those that do
                                                val actionPlay: EpisodeAction = EpisodeAction.Builder(item_, EpisodeAction.PLAY).currentTimestamp().started(item_.duration / 1000).position(item_.duration / 1000).total(item_.duration / 1000).build()
                                                SynchronizationQueueSink.enqueueEpisodeActionIfSyncActive(actionPlay)
                                            }
                                        }
                                        else -> {}
                                    }
                                } }
                            }
                        }
                        onDismiss()
                    }) {
                        Icon(imageVector = ImageVector.vectorResource(id = state.res), "")
                        Text(stringResource(state.labelRes), Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun PutToQueueDialog(selected: List<Episode>, onDismiss: () -> Unit) {
    LaunchedEffect(ReferenceKey(selected)) {
        addToQueue(selected, actQueueFlow.value, ac.mdiq.podcini.storage.specs.EnqueueLocation.BACK)
        onDismiss()
    }
}

@Composable
fun ShelveDialog(selected: List<Episode>, onDismiss: () -> Unit) {
    PlaylistPickerDialog(selected, onDismiss)
}

@Composable
fun EraseEpisodesDialog(selected: List<Episode>, feed: Feed?, onDismiss: () -> Unit) {
    CommonPopupCard(onDismiss = onDismiss) {
        val message = stringResource(R.string.erase_episodes_confirmation_msg)
        var textState by remember { mutableStateOf(TextFieldValue("")) }
        if (feed == null) Text(stringResource(R.string.not_erase_message), modifier = Modifier.padding(10.dp))
        else Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(message + ": ${selected.size}")
            Text(stringResource(R.string.reason_to_delete_msg))
            BasicTextField(value = textState, onValueChange = { textState = it }, textStyle = TextStyle(fontSize = 16.sp, color = textColor), modifier = Modifier.fillMaxWidth().height(100.dp).padding(start = 10.dp, end = 10.dp, bottom = 10.dp).border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small))
            Button(onClick = {
                CoroutineScope(Dispatchers.IO).launch { eraseEpisodes(selected, textState.text) }
                onDismiss()
            }) { Text(stringResource(R.string.archive_remove_library)) }
        }
    }
}

@Composable
fun TodoDialog(episode: Episode, todo: Todo? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(episode.id, todo?.id) { mutableStateOf(todo?.title.orEmpty()) }
    var note by rememberSaveable(episode.id, todo?.id) { mutableStateOf(todo?.note.orEmpty()) }
    var hasDueTime by rememberSaveable { mutableStateOf((todo?.dueTime ?: 0L) > 0L) }
    var dueTime by rememberSaveable { mutableLongStateOf(todo?.dueTime?.takeIf { it > 0 } ?: nowInMillis()) }
    var notify by rememberSaveable { mutableStateOf(todo != null && appAttribsFlow!!.value.timetable.any { it.episodeId == episode.id && it.triggerTime == todo.dueTime }) }
    val newTodoId = remember(episode.id) { getEntityId() }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val futureReminder = !hasDueTime || !notify || dueTime > nowInMillis()
    fun chooseDate() {
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = dueTime }
        android.app.DatePickerDialog(context, { _, year, month, day ->
            calendar.set(year, month, day)
            dueTime = calendar.timeInMillis
        }, calendar.get(java.util.Calendar.YEAR), calendar.get(java.util.Calendar.MONTH), calendar.get(java.util.Calendar.DAY_OF_MONTH)).show()
    }
    fun chooseTime() {
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = dueTime }
        android.app.TimePickerDialog(context, { _, hour, minute ->
            calendar.set(java.util.Calendar.HOUR_OF_DAY, hour)
            calendar.set(java.util.Calendar.MINUTE, minute)
            calendar.set(java.util.Calendar.SECOND, 0)
            dueTime = calendar.timeInMillis
        }, calendar.get(java.util.Calendar.HOUR_OF_DAY), calendar.get(java.util.Calendar.MINUTE),
            android.text.format.DateFormat.is24HourFormat(context)).show()
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.ux_todo)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { title = it; saveFailed = false }, enabled = !saving,
                    label = { Text(stringResource(R.string.title)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it; saveFailed = false }, enabled = !saving,
                    label = { Text(stringResource(R.string.add_notes)) }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth())
                if (!saving) {
                    SettingsCheckbox(stringResource(R.string.set_due_time), hasDueTime) { hasDueTime = it }
                    if (hasDueTime) {
                        SettingsAction(stringResource(R.string.ux_due_date),
                            value = android.text.format.DateFormat.getMediumDateFormat(context).format(java.util.Date(dueTime))) { chooseDate() }
                        SettingsAction(stringResource(R.string.ux_due_time),
                            value = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(dueTime))) { chooseTime() }
                        SettingsCheckbox(stringResource(R.string.notify), notify) { notify = it }
                    }
                }
                if (!futureReminder) Text(stringResource(R.string.ux_future_reminder), color = MaterialTheme.colorScheme.error)
                if (saveFailed) Text(stringResource(R.string.ux_save_failed), color = MaterialTheme.colorScheme.error)
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && title.isNotBlank() && futureReminder, onClick = {
                saving = true
                saveFailed = false
                val priorDueTime = todo?.dueTime ?: 0L
                val savedTitle = title.trim()
                val savedNote = note
                val savedDueTime = if (hasDueTime) dueTime else 0L
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (todo == null) {
                                upsert(episode) { latest ->
                                    val saved = latest.todos.firstOrNull { it.id == newTodoId }
                                    if (saved != null) { saved.title = savedTitle; saved.note = savedNote; saved.dueTime = savedDueTime }
                                    else latest.todos.add(Todo().apply { id = newTodoId; title = savedTitle; note = savedNote; dueTime = savedDueTime })
                                }
                            } else upsertBlkEmb(todo) {
                                it.title = savedTitle
                                it.note = savedNote
                                it.dueTime = savedDueTime
                            }
                            if (priorDueTime > 0L && (priorDueTime != savedDueTime || !notify)) cancelTimer(priorDueTime)
                            if (hasDueTime && notify) {
                                playEpisodeAtTime(savedDueTime, episode.id)
                            }
                        }
                        onDismiss()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        saveFailed = true
                        UserError.Save.report(TAG, e, localizedString(R.string.message_editing_todo_error))
                    } finally { saving = false }
                }
            }) { Text(stringResource(if (saving) R.string.ux_saving else R.string.settings_save)) }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } }
    )
}

@Composable
fun EpisodeTimetableDialog(episode: Episode, onDismiss: () -> Unit, cb: (Timer)->Unit) {
    CommonDialogSurface(onDismiss = onDismiss) {
        val timers = remember { appAttribsFlow!!.value.timetable.filter { it.episodeId == episode.id } }
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (timer in timers) {
                Row {
                    Text(fullDateTimeString(timer.triggerTime), modifier = Modifier.clickable {
                        cb(timer)
                        onDismiss()
                    })
                    Spacer(Modifier.width(100.dp))
                    Icon(imageVector = Icons.Filled.Delete, contentDescription = stringResource(R.string.ui_delete), modifier = Modifier.clickable {
                        cancel(timer)
                        upsertBlk(appAttribsFlow!!.value) { it.timetable.remove(timer) }
                        onDismiss()
                    })
                }
            }
        }
    }
}

@SuppressLint("LocalContextGetResourceValueCall")
@Composable
fun EditTimerDialog(timer: Timer? = null, episode: Episode? = null, cb: (Timer)->Unit = {}, onDismiss: () -> Unit) {
    val context = LocalContext.current
    CommonPopupCard(onDismiss = onDismiss) {
        val zdt = remember(timer?.triggerTime) { Instant.fromEpochMilliseconds(timer?.triggerTime ?: nowInMillis()).toLocalDateTime(TimeZone.currentSystemDefault()) }
        var ymdhm by remember { mutableStateOf("${zdt.year}.${zdt.month.number}.${zdt.day}.${zdt.hour}.${zdt.minute}") }
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TextField(value = ymdhm,  onValueChange = { ymdhm = it }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), label = { Text("${stringResource(R.string.year)}.${stringResource(R.string.month)}.${stringResource(R.string.date)}.${stringResource(R.string.hour)}.${stringResource(R.string.minute)}") } )
            var isRepeat by remember { mutableStateOf(false) }
            if (episode != null) Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = isRepeat, onCheckedChange = { isChecked -> isRepeat = isChecked })
                Text(stringResource(R.string.repeat_current_media))
            }
            var wantText by remember { mutableStateOf("") }
            if (wantText.isNotBlank()) Text(wantText, color = Color.Red)
            Button(onClick = {
                try {
                    val format = LocalDateTime.Format {
                        year()
                        char('.')
                        monthNumber(padding = Padding.NONE)
                        char('.')
                        day(padding = Padding.NONE)
                        char('.')
                        hour(padding = Padding.NONE)
                        char('.')
                        minute(padding = Padding.NONE)
                    }
                    val triggerTime = format.parse(ymdhm).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
                    Logd(TAG) { "triggerTime: $triggerTime" }
                    if (triggerTime < nowInMillis()) wantText = context.getString(R.string.warn_time_past)
                    else {
                        if (timer != null) {
                            Logd(TAG) { "triggerTime: ${timer.triggerTime} $triggerTime" }
                            val timer_ = upsertBlkEmb(timer) { it.triggerTime = triggerTime }
                            cb(timer_)
                            reset(timer_)
                        } else if (episode != null) playEpisodeAtTime(triggerTime, episode.id, isRepeat)
                        onDismiss()
                    }
                } catch (e: Throwable) {
                    wantText = context.getString(R.string.edit_timee_error) + ": " + e.message
                    Logs(TAG, wantText)
                }
            }) { Text(stringResource(R.string.confirm_label)) }
        }
    }
}

@Composable
fun IgnoreEpisodesDialog(selected: List<Episode>, onDismiss: () -> Unit) {
    CommonPopupCard(onDismiss = onDismiss) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val message = stringResource(R.string.ignore_episodes_confirmation_msg)
            
            var textState by remember { mutableStateOf(TextFieldValue("")) }
            Text(message + ": ${selected.size}")
            Text(stringResource(R.string.reason_to_delete_msg))
            BasicTextField(value = textState, onValueChange = { textState = it }, textStyle = TextStyle(fontSize = 16.sp, color = textColor), modifier = Modifier.fillMaxWidth().height(100.dp).padding(start = 10.dp, end = 10.dp, bottom = 10.dp).border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small))
            Button(onClick = {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        realm.write {
                            for (e in selected) {
                                val hasAlmostEnded = e.hasAlmostEnded()
                                findLatest(e)?.let {
                                    it.setPlayState(EpisodeState.IGNORED, hasAlmostEnded)
                                    it.addComment("Reason to ignore:\n${textState.text}")
                                }
                            }
                        }
                        for (e in selected) {
                            val shouldAutoDelete = if (e.feed == null) false else allowForAutoDelete(e.feed!!)
                            if (shouldAutoDelete) {
                                val e_ = deleteMedia(e)
                                if (appPrefsFlow!!.value.deleteRemovesFromQueue) removeFromAllQueues(listOf(e_))
                            } else if (appPrefsFlow!!.value.removeFromQueueMarkPlayed) removeFromAllQueues(listOf(e))
                        }
                    } catch (e: Throwable) { UserError.Save.report("IgnoreEpisodesDialog", e) }
                }
                onDismiss()
            }) { Text(stringResource(R.string.confirm_label)) }
        }
    }
}

@Composable
fun FutureStateDialog(selected: List<Episode>, state: EpisodeState, onDismiss: () -> Unit) {
    val message = stringResource(R.string.repeat_episodes_msg)
    CommonPopupCard(onDismiss = onDismiss) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(message + ": ${selected.size}")
            var intervals = remember { if (selected.size == 1) selected[0].feed?.repeatIntervals?.toMutableList() else null }
            if (intervals.isNullOrEmpty()) intervals = DEFAULT_INTERVALS.toMutableList()
            val units = INTERVAL_UNITS.map { stringResource(it) }
            var sel by remember { mutableIntStateOf(2) }
            for (i in intervals.indices) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = i==sel, onClick = { sel = i })
                    NumberEditor(intervals[i], label = units[i], nz = false, instant = true, modifier = Modifier.width(150.dp)) { intervals[i] = it }
                }
            }
            Button(onClick = {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val interval = intervalMillis(intervals[sel], sel)
                        val dueTime = interval + nowInMillis()
                        realm.write {
                            for (e in selected) {
                                val hasAlmostEnded = e.hasAlmostEnded()
                                findLatest(e)?.let {
                                    it.setPlayState(state, hasAlmostEnded)
                                    it.repeatTime = dueTime
                                    it.repeatInterval = interval
                                }
                            }
                        }
                    } catch (e: Throwable) { UserError.Save.report("AgainEpisodesDialog", e) }
                }
                onDismiss()
            }) { Text(stringResource(R.string.confirm_label)) }
        }
    }
}

@Composable
fun EpisodesFilterDialog(filter_: EpisodeFilter, disabledSet: MutableSet<EpisodesFilterGroup> = mutableSetOf(), showAndOr: Boolean = true,
                         scopeQuery: String = "id > 0", subtitle: String? = null, preview: Boolean = true,
                         onDismiss: () -> Unit, onFilterChanged: (EpisodeFilter) -> Unit) {
    EpisodeFilterEditor(filter = filter_, disabled = disabledSet, showAndOr = showAndOr, scopeQuery = scopeQuery, subtitle = subtitle,
        preview = preview, onDismiss = onDismiss, onApply = onFilterChanged)
}

@Composable
fun EpisodeSortDialog(initOrder: EpisodeSortOrder, includeConditionals: List<EpisodeSortOrder> = listOf(), feed: Feed? = null,
    options: Map<EpisodeSortOrder, Int>? = null, onDismiss: () -> Unit, onSelectionChanged: (EpisodeSortOrder?) -> Unit) {
    val client = remember(feed?.id) { feed?.let(::clientByFeed) }
    val orderList = options?.keys?.toList() ?: remember(feed?.id, client, includeConditionals) {
        val available = buildSet {
            addAll(includeConditionals)
            if (client?.attributes?.hasViewCount == true || (feed == null && clientsHaveViewCounts())) {
                add(EpisodeSortOrder.VIEWS_DESC); add(EpisodeSortOrder.VIEWS_SPEED_DESC)
            }
            if (client?.attributes?.hasLikeCount == true || (feed == null && clientsHaveLikeCounts())) add(EpisodeSortOrder.LIKES_DESC)
        }
        EpisodeSortOrder.entries.filterIndexed { index, order ->
            index % 2 != 0 && (!order.conditional || order in available || fromCode(order.code - 1) in available)
        }
    }
    var orderCode by rememberSaveable(initOrder) { mutableIntStateOf(initOrder.code) }
    val ascending = orderCode % 2 == 1
    val random = orderCode == EpisodeSortOrder.RANDOM.code || orderCode == EpisodeSortOrder.RANDOM1.code
    fun apply(code: Int) { orderCode = code; onSelectionChanged(fromCode(code)) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_sort)) },
        text = {
            Column {
                if (!random) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to R.string.ux_sort_ascending, false to R.string.ux_sort_descending).forEach { (up, label) ->
                        FilterChip(selected = ascending == up,
                            onClick = { if (ascending != up) apply(orderCode + if (up) -1 else 1) },
                            label = { Text(stringResource(label)) },
                            leadingIcon = { Icon(ImageVector.vectorResource(if (up) R.drawable.baseline_arrow_upward_24 else R.drawable.baseline_arrow_downward_24), null, Modifier.size(18.dp)) })
                    }
                }
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    orderList.forEach { candidate ->
                        val selected = orderCode == candidate.code || orderCode == candidate.code - 1
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.RadioButton,
                                onClick = { if (!selected) apply(candidate.code - if (ascending) 1 else 0) })
                            .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected, onClick = null)
                            Text(stringResource(options?.get(candidate) ?: candidate.res), Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}

@Composable
fun DatesFilterDialog(from: Long? = null, to: Long? = null, oldestDate: Long, onDismiss: ()->Unit, callback: (Long, Long) -> Unit) {
    @Composable
    fun MonthYearInput(default: String, onMonthYearChange: (String) -> Unit) {
        fun formatMonthYear(input: String): String {
            val sanitized = input.replace(Regex("[^0-9/]"), "")
            return when {
                sanitized.length > 7 -> sanitized.take(7)
                else -> sanitized
            }
        }
        fun isValidMonthYear(input: String): Boolean {
            val regex = Regex("^(0[1-9]|1[0-2])/\\d{4}$")
            return regex.matches(input)
        }
        var monthYear by remember { mutableStateOf(TextFieldValue(default)) }
        var isValid by remember { mutableStateOf(isValidMonthYear(monthYear.text)) }
        Column(modifier = Modifier.padding(16.dp)) {
            TextField(value = monthYear, label = { Text(stringResource(R.string.statistics_month_year)) },
                onValueChange = { input ->
                    monthYear = input
                    val formattedInput = formatMonthYear(monthYear.text)
                    isValid = isValidMonthYear(formattedInput)
                    if (isValid) onMonthYearChange(formattedInput)
                },
                isError = !isValidMonthYear(monthYear.text),
                modifier = Modifier.fillMaxWidth()
            )
            if (!isValid) Text(text = stringResource(R.string.ui_invalid_month), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
    fun convertMonthYearToUnixTime(monthYear: String, start: Boolean = true): Long? {
        val regex = Regex("^(0[1-9]|1[0-2])/\\d{4}$")
        if (!regex.matches(monthYear)) return null
        val (month, year) = monthYear.split("/").map { it.toInt() }
        val localDate = if (start) LocalDate(year, month, 1) else {
            val firstOfMonth = LocalDate(year, month, 1)
            firstOfMonth.plus(DatePeriod(months = 1)).minus(DatePeriod(days = 1))
        }
        return localDate.atTime(0, 0).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
    }
    fun convertUnixTimeToMonthYear(unixTime: Long): String {
        val instant = Instant.fromEpochMilliseconds(unixTime)
        val localDate = instant.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val monthYearFormat = LocalDate.Format {
            monthNumber()
            char('/')
            year()
        }
        return localDate.format(monthYearFormat)
    }
    var timeFilterFrom by remember { mutableLongStateOf(from ?: 0L) }
    var timeFilterTo by remember { mutableLongStateOf(to ?: Long.MAX_VALUE) }
    var useAllTime by remember { mutableStateOf((from == null || from == 0L) && (to == null || to == Long.MAX_VALUE)) }
    val timeFrom = remember(timeFilterFrom) { if (timeFilterFrom == 0L) oldestDate else timeFilterFrom }
    val timeTo = remember(timeFilterTo) { if (timeFilterTo == Long.MAX_VALUE) nowInMillis() else timeFilterTo }
    AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.dates_filter), style = CustomTextStyles.titleCustom) },
        text = {
            Column {
                if (!useAllTime) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.statistics_start_month))
                        MonthYearInput(convertUnixTimeToMonthYear(timeFrom)) { timeFilterFrom = convertMonthYearToUnixTime(it) ?: timeFrom }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.statistics_end_month))
                        MonthYearInput(convertUnixTimeToMonthYear(timeTo)) { timeFilterTo = convertMonthYearToUnixTime(it, false) ?: timeTo }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useAllTime, onCheckedChange = {
                        useAllTime = it
                        if (!useAllTime) {
                            timeFilterFrom = convertMonthYearToUnixTime(convertUnixTimeToMonthYear(timeFrom)) ?: timeFrom
                            timeFilterTo = convertMonthYearToUnixTime(convertUnixTimeToMonthYear(timeTo), false) ?: timeTo
                        }
                    })
                    Text(stringResource(R.string.statistics_filter_all_time))
                }
                Text(stringResource(R.string.statistics_speed_not_counted))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (useAllTime) {
                    timeFilterFrom = 0L
                    timeFilterTo = Long.MAX_VALUE
                }
                callback(timeFilterFrom, timeFilterTo)
                onDismiss()
            }) { Text(text = stringResource(R.string.OK)) }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.cancel_label)) } }
    )
}

@Composable
fun MulticastDialog(selected: List<Episode>, onDismiss: ()->Unit) {
    val appAttribs by appAttribsFlow!!.collectAsStateWithLifecycle()
    var udpPort by remember(appAttribs.udpPort) { mutableIntStateOf(appAttribs.udpPort) }
    var synthName by remember { mutableStateOf("") }
    var receivers by remember { mutableStateOf<List<DiscoveredReceiver>>(listOf()) }
    val sendJobs = remember { mutableStateMapOf<String, Job>() }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            listenForUDPBroadcasts(udpPort) { list ->
                if (list.isNotEmpty()) {
                    receivers = list
                    Logd("MulticastDialog") { "number of receivers: ${list.size}" }
                }
            }
        }
    }
    fun cleanup() {
        sendJobs.forEach { it.value.cancel() }
        onDismiss()
    }
    LaunchedEffect(sendJobs.size) {
        Logd(TAG) { "LaunchedEffect(sendJobs.size) ${sendJobs.size}" }
        if (sendJobs.isNotEmpty()) started = true
        if (started && sendJobs.isEmpty()) cleanup()
    }
    DisposableEffect(Unit) { onDispose { cleanup() } }

    AlertDialog(modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.tertiary, MaterialTheme.shapes.extraLarge), onDismissRequest = {  },
        title = { Text(stringResource(R.string.multicast_to_devices), style = CustomTextStyles.titleCustom) },
        text = {
            Column {
                Text(stringResource(R.string.send_to_device_sum))
                TextField(value = udpPort.toString(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text(stringResource(R.string.broadcast_port)) }, singleLine = true, modifier = Modifier.padding(end = 8.dp), onValueChange = { udpPort = it.toIntOrNull() ?: 0 })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(10.dp)) {
                    for (receiver in receivers) FilterChip(label = { Text(receiver.name) }, selected = false, onClick = {})
                }
                TextField(value = synthName, label = { Text(stringResource(R.string.ui_in_collection, stringResource(R.string.synthetic))) }, singleLine = true, modifier = Modifier.padding(end = 8.dp), onValueChange = { synthName = it })
            }
        },
        confirmButton = {
            if (sendJobs.isEmpty() && receivers.isNotEmpty()) TextButton(onClick = {
                if (udpPort != appAttribs.udpPort) upsertBlk(appAttribs) { it.udpPort = udpPort }
                for (r in receivers) {
                    val job = sendEpisodes(r.ip, r.port, synthName, selected) {
                        sendJobs[r.ip]?.let { j ->
                            Logd(TAG) { "closing job: ${r.ip} ${sendJobs.size}" }
                            j.cancel()
                            sendJobs.remove(r.ip)
                        }
                    }
                    sendJobs[r.ip] = job
                }
            }) { Text(stringResource(R.string.send)) }
        },
        dismissButton = { TextButton(onClick = { cleanup() }) { Text(stringResource(R.string.cancel_label)) } }
    )
}

@Composable
fun ConfirmAddToFeed(onDismiss: () -> Unit, cb: suspend (Feed)-> Unit) {
    val synthetics = remember { allFeeds.filter { it.id in 1..1000 } }
    Dialog(onDismissRequest = { onDismiss() }) {
        Card(modifier = Modifier.height(350.dp).padding(16.dp), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, borderColor)) {
            var toFeed by remember { mutableStateOf<Feed?>(null) }
            var showComfirmButton by remember { mutableStateOf(toFeed != null) }
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.add_to_feed), color = textColor, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (synthetics.isNotEmpty()) {
                    Text(text = stringResource(R.string.add_to_synthetic_note), style = MaterialTheme.typography.bodySmall, color = textColor)
                    LazyColumn(modifier = Modifier.weight(1f).padding(start = 10.dp, end = 10.dp), verticalArrangement = Arrangement.Top) {
                        items(synthetics, key = { it.id }) { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = toFeed == f, onClick = {
                                    toFeed = f
                                    showComfirmButton = true
                                })
                                Text(f.title ?: stringResource(R.string.archive_no_title), color = textColor)
                            }
                        }
                    }
                } else Text(text = stringResource(R.string.create_synthetic_first_note), color = textColor)
                var showProgress by remember { mutableStateOf(false) }
                if (showComfirmButton) {
                    Button(onClick = {
                        showComfirmButton = false
                        showProgress = true
                        CoroutineScope(Dispatchers.IO).launch { cb(toFeed!!) }
                        onDismiss()
                    }) { Text(stringResource(R.string.confirm_label)) }
                }
                if (showProgress) CircularProgressIndicator(strokeWidth = 4.dp, modifier = Modifier.padding(start = 40.dp, end = 40.dp).width(30.dp).height(30.dp))
            }
        }
    }
}
