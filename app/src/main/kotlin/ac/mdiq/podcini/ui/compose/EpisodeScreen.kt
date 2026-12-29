package ac.mdiq.podcini.ui.compose

import androidx.compose.material.icons.automirrored.filled.ArrowBack

import androidx.compose.foundation.layout.size

import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider

import ac.mdiq.podcini.utils.localizedString
import ac.mdiq.podcini.utils.UserError
import ac.mdiq.podcini.R
import ac.mdiq.podcini.lyrics.LyricsPanel
import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.ui.screens.actPlayerId
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import ac.mdiq.podcini.playback.PlayerStatusSimple
import ac.mdiq.podcini.playback.playerOf
import ac.mdiq.podcini.playback.isPlaying
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.sourcing.clientByEpisode
import ac.mdiq.podcini.sourcing.download.DownloadStatus
import ac.mdiq.podcini.sourcing.download.Downloader.Companion.downloadStatesFlow
import ac.mdiq.podcini.sourcing.isExtFeed
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.canCheckMediaSize
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Timer
import ac.mdiq.podcini.storage.model.toIPC
import ac.mdiq.podcini.storage.model.toTranscriptMeta
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.storage.utils.div
import ac.mdiq.podcini.storage.utils.durationStringFull
import ac.mdiq.podcini.storage.utils.durationStringShort
import ac.mdiq.podcini.storage.utils.internalDir
import ac.mdiq.podcini.ui.actions.playbackType
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.actions.Combo
import ac.mdiq.podcini.ui.screens.FeedDetails
import ac.mdiq.podcini.ui.screens.PSState
import ac.mdiq.podcini.ui.screens.handleBackSubScreens
import ac.mdiq.podcini.ui.screens.navBack
import ac.mdiq.podcini.ui.screens.navTo
import ac.mdiq.podcini.ui.screens.psState
import ac.mdiq.podcini.ui.utils.ShownotesCleaner
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.NetworkUtils.fetchHtmlSource
import ac.mdiq.podcini.utils.NetworkUtils.imageLoader
import ac.mdiq.podcini.utils.NetworkUtils.isImageDownloadAllowed
import ac.mdiq.podcini.utils.formatDateTimeFlex
import ac.mdiq.podcini.utils.formatShortFileSize
import ac.mdiq.podcini.utils.openInSystemDefault
import ac.mdiq.podcini.utils.shareText
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.collection.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import androidx.core.text.parseAsHtml
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.xilinjia.krdb.ext.toRealmList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import net.dankito.readability4j.extended.Readability4JExtended
import java.util.Locale
import kotlin.collections.map
import kotlin.time.Duration.Companion.milliseconds

private const val TAG: String = "EpisodeScreen"

private const val MAX_CHUNK_LENGTH = 2000

private val notesCache = LruCache<Long, String>(10)

var episodeForInfo by mutableStateOf<Episode?>(null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeScreen(episode_: Episode, listFlow: StateFlow<List<Episode>> = MutableStateFlow(emptyList()), allowOpenFeed: Boolean = false, showClose: Boolean = true) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context by rememberUpdatedState(LocalContext.current)

    val episodeFlow = remember(episode_.id) { listFlow.map { list -> list.firstOrNull { it.id == episode_.id } } }
    val eOfFlow by episodeFlow.collectAsStateWithLifecycle(initialValue = null)
    val episode = if (eOfFlow != null) eOfFlow!! else episode_

    val episodeFeed = episode.feed
    var showHomeScreen by remember { mutableStateOf(false) }

    val comboAction = remember { Combo() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> {
                    Logd(TAG) { "ON_CREATE episode downloaded: ${episode.downloaded}" }
                    Logd(TAG) { "ON_CREATE episode downloadurl: ${episode.downloadUrl}" }
                    Logd(TAG) { "ON_CREATE episode fileurl: ${episode.fileUrl}" }
                }
                Lifecycle.Event.ON_START -> {}
                Lifecycle.Event.ON_RESUME -> {}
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

    DisposableEffect(showHomeScreen) {
        if (showHomeScreen) handleBackSubScreens.add(TAG)
        else handleBackSubScreens.remove(TAG)
        onDispose { handleBackSubScreens.remove(TAG) }
    }

    BackHandler(enabled = handleBackSubScreens.contains(TAG)) { showHomeScreen = false }

    var showShareDialog by remember { mutableStateOf(false) }
    var futureState by remember { mutableStateOf(EpisodeState.UNSPECIFIED) }
    var showAddTimerDialog by remember { mutableStateOf(false) }
    var showTimetableDialog by remember { mutableStateOf(false) }
    var onTimer by remember { mutableStateOf(Timer()) }
    var showEditTimerDialog by remember { mutableStateOf(false) }
    var showTransDialog by remember { mutableStateOf(false) }
    var showTransMetaDialog by remember { mutableStateOf(false) }

    val appAttribs by appAttribsFlow!!.collectAsStateWithLifecycle()

    val timers = remember(episode.id, appAttribs ) { appAttribs.timetable.filter { it.episodeId == episode.id } }
    timers.forEach { Logd(TAG) { "timer: ${it.triggerTime}" } }

    val player = playerOf(episode)
    var cueIndex by remember { mutableIntStateOf(-1) }
    LaunchedEffect(player?.status, showTransDialog, episode.id, episode.transcriptStartPos) {
        while (isActive && showTransDialog && player?.isPlaying == true) {
            val pos = player.getPosition() - episode.transcriptStartPos
            cueIndex = episode.captionIndexAt(pos.toLong()+500, cueIndex)
            delay(500.milliseconds)
        }
    }

    @Composable
    fun OpenDialogs() {
        if (futureState in listOf(EpisodeState.AGAIN, EpisodeState.FOREVER, EpisodeState.LATER)) FutureStateDialog(listOf(episode), futureState, onDismiss = { futureState = EpisodeState.UNSPECIFIED })
        if (showShareDialog) ShareDialog(episode) { showShareDialog = false }

        if (showEditTimerDialog) EditTimerDialog(timer = onTimer, onDismiss = { showEditTimerDialog = false },  cb = { onTimer = it })

        if (showAddTimerDialog) EditTimerDialog(episode = episode) { showAddTimerDialog = false }

        if (showTimetableDialog) EpisodeTimetableDialog(episode, { showTimetableDialog = false }) {
            onTimer = it
            showEditTimerDialog = true
        }

        if (showTransDialog) TranscriptDialog(episode, player, cueIndex) { showTransDialog = false }
        if (showTransMetaDialog) CommonPopupCard(onDismiss = { showTransMetaDialog = false }) {
            val client = remember(episode.id) { clientByEpisode(episode) }
            if (client == null) {
                UserError.ExternalApp.report(TAG, localizedString(R.string.message_can_not_find_service_app_for_episode))
                return@CommonPopupCard
            }
            LaunchedEffect(Unit) {
                runOnIOScope {
                    val captions = client.withProvider { it.getCaptionSpecs(episode.toIPC()) }
                    if (!captions.isNullOrEmpty()) {
                        val tm = captions.map { it.toTranscriptMeta() }.toRealmList()
                        upsert(episode) { it.transcriptMetas = tm }
                    }
                }
            }
            TranscriptMeta(episode)
        }
    }

    OpenDialogs()
    comboAction.ActionOptions(onTimer = {
        if (timers.isEmpty()) showAddTimerDialog = true else showTimetableDialog = true
    })

    var actionButton by remember { mutableStateOf<ActionButton?>(null) }
    val player0 by theatres[0].mPlayerFlow.collectAsStateWithLifecycle()
    val player1 by theatres[1].mPlayerFlow.collectAsStateWithLifecycle()
    val isSong = episode.libraryKind == "music"
    var showLyrics by rememberSaveable(episode.id, isSong) { mutableStateOf(isSong) }
    val closeInfo: () -> Unit = { if (showClose) episodeForInfo = null else navBack() }
    val dismissGesture = if (isSong) Modifier.swipeDownToDismiss(closeInfo) else Modifier
    if (showLyrics) {
        val current0 by player0?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
        val current1 by player1?.curMediaFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
        val songPlayer = when (episode.id) {
            current0?.id -> player0
            current1?.id -> player1
            else -> null
        }
        Surface(modifier = Modifier.fillMaxSize().then(dismissGesture)) {
            Box(Modifier.statusBarsPadding()) {
                key(episode.id) {
                    LyricsPanel(episode, songPlayer, songPlayer?.playerId ?: actPlayerId,
                        onDetails = { showLyrics = false }, closeLabel = R.string.archive_back, close = closeInfo)
                }
            }
        }
        return
    }
    val status0 by player0?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf( PlayerStatusSimple.OTHER) }
    val status1 by player1?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
    LaunchedEffect(key1 = status0, status1, episode) {
        actionButton = ActionButton(episode)
        actionButton?.type = when {
            isPlaying(episode) -> ButtonTypes.PAUSE
            episodeFeed != null && episodeFeed.isLocal -> ButtonTypes.PLAY_LOCAL
            episode.downloaded -> ButtonTypes.PLAY
            !episode.downloadUrl.isNullOrBlank() -> ButtonTypes.STREAM
            else -> ButtonTypes.NULL
        }
    }

    @Composable
    fun TopBar() {
        var expanded by remember { mutableStateOf(false) }
        val podcastTitle = if (episodeFeed?.isSynthetic() == true && episode.origFeedTitle != null) episode.origFeedTitle.orEmpty() else episodeFeed?.title.orEmpty()
        val states by downloadStatesFlow.collectAsStateWithLifecycle()
        val download = states[episode.downloadUrl]
        if (download != null) {
            actionButton?.processing?.intValue = download.progress
            if (download.state == DownloadStatus.State.COMPLETED.code) actionButton?.type = ButtonTypes.PLAY
        }
        Column(Modifier.fillMaxWidth().statusBarsPadding().background(MaterialTheme.colorScheme.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ArchiveArtwork(episode, Modifier.size(48.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (allowOpenFeed && episodeFeed != null) {
                        TextButton(onClick = {
                            navTo(FeedDetails(feedId = episodeFeed.id))
                            episodeForInfo = null
                            psState = PSState.PartiallyExpanded
                        }) { Text(podcastTitle.ifBlank { stringResource(R.string.ui_open_podcast) }) }
                    } else if (podcastTitle.isNotBlank()) Text(podcastTitle, style = MaterialTheme.typography.titleSmall)
                    val metadata = listOfNotNull(formatDateTimeFlex(episode.pubDate).takeIf { episode.pubDate > 0L },
                        durationStringFull(episode.duration).takeIf { episode.duration > 0 }).joinToString(" · ")
                    if (metadata.isNotBlank()) Text(metadata, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = closeInfo) {
                    Icon(if (showClose) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack, stringResource(if (showClose) R.string.ui_close else R.string.archive_back))
                }
            }
            SelectionContainer { Text(episode.title ?: stringResource(R.string.archive_no_title), style = MaterialTheme.typography.titleLarge) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    actionButton?.let { action ->
                        if (action.type != ButtonTypes.NULL) FilledTonalButton(onClick = { action.onClick() }) {
                            Icon(ImageVector.vectorResource(action.drawable), null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(action.type.labelRes))
                        }
                    }
                }
                if (isSong) FilledTonalButton(onClick = { showLyrics = true }) { Text(stringResource(R.string.lyrics_title)) }
                EpisodeQueueButton(episode)
                Box {
                    IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.archive_more)) }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.episode_library_actions)) }, onClick = { expanded = false; comboAction.performAction(episode) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.share_label)) }, onClick = { showShareDialog = true; expanded = false })
                        episode.playbackType(single = true)?.let { type ->
                            DropdownMenuItem(text = { Text(stringResource(R.string.play_only_item)) }, onClick = {
                                expanded = false
                                ActionButton(episode, typeInit = type).onClick()
                            })
                        }

                    }
                }
            }
            HorizontalDivider()
        }
    }

    if (showHomeScreen) EpisodeWebView(episode)
    else {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().then(dismissGesture)) {
            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surface)) {
                TopBar()
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                    if (episode.captionCues.isNotEmpty()) TextButton(onClick = { showTransDialog = true }) { Text(stringResource(R.string.transcript)) }
                    if (episode.transcriptMetas.isEmpty() && isExtFeed(episode.feed)) TextButton(onClick = { showTransMetaDialog = true }) { Text(stringResource(R.string.ui_fetch_transcript)) }
                    EpisodeDetails(episode)
                    if (!isExtFeed(episode.feed) && !episode.link.isNullOrBlank()) TextButton(onClick = { showHomeScreen = true }) {
                        Text(stringResource(R.string.context_episode_website))
                    }

                    episode.linkOrFeedlink?.takeIf { it.isNotBlank() }?.let { url ->
                        Text(url, color = textColor, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 15.dp).combinedClickable(
                        onClick = { openInSystemDefault(url) },
                        onLongClick = { context.shareText(url, R.string.share_url_label) }
                        ))
                    }
                    if (episode.timeSpent > 0) Text(stringResource(R.string.ui_time_spent, durationStringShort(episode.timeSpent, true)))
                    if (episode.playedDuration > 0) Text(stringResource(R.string.ui_played_duration, durationStringShort(episode.playedDuration.toLong(), true)))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeWebView(episode: Episode) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context by rememberUpdatedState(LocalContext.current)

    var startIndex by remember { mutableIntStateOf(0) }
    var ttsSpeed by remember { mutableFloatStateOf(1.0f) }

    var readerText: String? by remember { mutableStateOf(null) }
    var cleanedNotes by remember { mutableStateOf<String?>(null) }
    var readerhtml: String? by remember { mutableStateOf(null) }
    var readMode by remember { mutableStateOf(true) }

    var ttsPlaying by remember {  mutableStateOf(false) }
    var jsEnabled by remember { mutableStateOf(false) }
    var webUrl by remember { mutableStateOf("") }

    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    val episodeFeed = remember { episode.feed }

    fun prepareContent() {
        when {
            readMode -> {
                runOnIOScope {
                    if (!episode.link.isNullOrEmpty()) {
                        cleanedNotes = notesCache[episode.id]
                        if (cleanedNotes == null) {
                            if (episode.transcript == null) {
//                                val client = clientByEpisode(episode)
//                                val htmlSource = if (client != null) {
//                                    ""    // TODO: how to do
//                                } else {
//                                    fetchHtmlSource(episode.link!!)
//                                }
                                val htmlSource = fetchHtmlSource(episode.link!!)
                                val article = Readability4JExtended(episode.link!!, htmlSource).parse()
                                readerText = article.textContent
                                readerhtml = article.contentWithDocumentsCharsetOrUtf8
                            } else {
                                readerhtml = episode.transcript
                                readerText = readerhtml!!.parseAsHtml(HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
                            }
                            if (!readerhtml.isNullOrEmpty()) {
                                val shownotesCleaner = ShownotesCleaner()
                                cleanedNotes = shownotesCleaner.processShownotes(readerhtml!!, 0)
                                runOnIOScope { upsert(episode) { it.setTranscriptIfLonger(readerhtml) } }
                                notesCache.put(episode.id, cleanedNotes!!)
                            }
                        }
                    }
                    if (!cleanedNotes.isNullOrEmpty()) {
                        val file = internalDir / "test_content.html"
                        file.writeString(cleanedNotes ?: "No content")
                        if (tts == null) {
                            tts = TextToSpeech(context) { status: Int ->
                                if (status == TextToSpeech.SUCCESS) {
                                    if (!episodeFeed?.langSet.isNullOrEmpty()) {
                                        val lang = episodeFeed.langSet.first()
                                        val result = tts?.setLanguage(Locale.forLanguageTag(lang))
                                        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED)
                                            UserError.Speech.report(TAG, context.getString(R.string.language_not_supported_by_tts) + lang)
                                    }
                                    Logt(TAG, localizedString(R.string.message_tts_init_success))
                                } else UserError.Speech.report(TAG, context.getString(R.string.tts_init_failed))
                            }
                        }
                        withContext(Dispatchers.Main) { readMode = true }
                    } else UserError.Content.report(TAG, context.getString(R.string.web_content_not_available))
                }
            }
            !episode.link.isNullOrEmpty() -> {
                webUrl = episode.link!!
                readMode = false
            }
            else -> UserError.Content.report(TAG, context.getString(R.string.web_content_not_available))
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> {
                    if (!episode.link.isNullOrEmpty()) prepareContent()
                    else UserError.Content.report(TAG, context.getString(R.string.web_content_not_available))
                }
                Lifecycle.Event.ON_START -> {}
                Lifecycle.Event.ON_RESUME -> {}
                Lifecycle.Event.ON_STOP -> {}
                Lifecycle.Event.ON_DESTROY -> {}
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            tts?.stop()
            tts?.shutdown()
            tts = null
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    @Composable
    fun Toolbar() {
        var expanded by remember { mutableStateOf(false) }
        val context = LocalContext.current
        Row(modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = stringResource(R.string.archive_back), modifier = Modifier.padding(7.dp).clickable { navBack() })
            Spacer(Modifier.weight(1f))
            if (readMode && tts != null) {
                val iconRes = if (ttsPlaying) R.drawable.ic_pause else R.drawable.ic_play_24dp
                IconButton(onClick = {
                    if (tts!!.isSpeaking) tts?.stop()
                    if (!ttsPlaying) {
                        ttsPlaying = true
                        if (!readerText.isNullOrEmpty()) {
                            ttsSpeed = episodeFeed?.playSpeed ?: 1.0f
                            tts?.setSpeechRate(ttsSpeed)
                            while (startIndex < readerText!!.length) {
                                val endIndex = minOf(startIndex + MAX_CHUNK_LENGTH, readerText!!.length)
                                val chunk = readerText!!.substring(startIndex, endIndex)
                                tts?.speak(chunk, TextToSpeech.QUEUE_ADD, null, null)
                                startIndex += MAX_CHUNK_LENGTH
                            }
                        }
                    } else ttsPlaying = false
                }) { Icon(imageVector = ImageVector.vectorResource(iconRes), contentDescription = stringResource(R.string.ui_home)) }
            }
            val showJSIconRes = if (readMode) R.drawable.outline_eyeglasses_24 else R.drawable.javascript_icon_245402
            IconButton(onClick = { jsEnabled = !jsEnabled }) { Icon(imageVector = ImageVector.vectorResource(showJSIconRes), contentDescription = stringResource(R.string.ui_javascript)) }
            val homeIconRes = if (readMode) R.drawable.baseline_home_24 else R.drawable.outline_home_24
            IconButton(onClick = {
                readMode = !readMode
                Logd(TAG) { "readMode: $readMode" }
                jsEnabled = false
                prepareContent()
            }) { Icon(imageVector = ImageVector.vectorResource(homeIconRes), contentDescription = stringResource(R.string.ui_switch_home)) }
            Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.archive_more)) }
                DropdownMenu(expanded = expanded, border = BorderStroke(1.dp, borderColor), onDismissRequest = { expanded = false }) {
                    if (readMode && !readerhtml.isNullOrEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.share_notes_label)) }, onClick = {
                        val shareText = readerhtml!!.parseAsHtml(HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
                        context.shareText(shareText, R.string.share_notes_label)
                        expanded = false
                    })
                }
            }
        }
    }

    fun Color.toHex(): String {
        val red = (red * 255).toInt().toString(16).padStart(2, '0')
        val green = (green * 255).toInt().toString(16).padStart(2, '0')
        val blue = (blue * 255).toInt().toString(16).padStart(2, '0')
        return "#$red$green$blue"
    }

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surface)) {
            Toolbar()
            if (readMode) {
                val backgroundColor = MaterialTheme.colorScheme.background.toHex()
                val textColor = MaterialTheme.colorScheme.onBackground.toHex()
                val primaryColor = MaterialTheme.colorScheme.primary.toHex()
                AndroidView(modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = jsEnabled
                            settings.domStorageEnabled = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val url = request?.url?.toString() ?: return false
                                    openInSystemDefault(url)
                                    return true
                                }
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val isEmpty = view?.title.isNullOrEmpty() && view?.contentDescription.isNullOrEmpty()
                                    if (isEmpty) Logd(TAG) { "content is empty" }
                                    view?.evaluateJavascript("document.querySelectorAll('[hidden]').forEach(el => el.removeAttribute('hidden'));", null)
                                }
                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                    view?.let { v->
                                        (v.parent as? ViewGroup)?.removeView(v)
                                        v.destroy()
                                    }
                                    UserError.Content.report(TAG, localizedString(R.string.message_webviewclient_failure))
                                    return true
                                }
                            }
                        }
                    },
                    update = { webView ->
                        webView.settings.javaScriptEnabled = jsEnabled
                        val htmlContent = """
                            <html>
                                <style>
                                    body {
                                        background-color: $backgroundColor;
                                        color: $textColor;
                                    }
                                    a {
                                        color: ${primaryColor};
                                    }
                                </style>
                                <body>${cleanedNotes ?: "No notes"}</body>
                            </html>
                        """.trimIndent()
                        webView.loadDataWithBaseURL("about:blank", htmlContent, "text/html", "utf-8", null)
                    })
            } else {
                //                    val navigator = rememberWebViewNavigator()
                //                    val webViewState = rememberWebViewState(webUrl) {
                //                        logSeverity = KLogSeverity.Info
                //                        desktopWebSettings.transparent = true
                //                        backgroundColor = Color.White
                //                    }
                //                    val jsBridge = rememberWebViewJsBridge(navigator)
                //                    val webViewContent = remember(webViewState, navigator, jsBridge) {
                //                        movableContentOf<Modifier> { webViewModifier -> WebView(state = webViewState, navigator = navigator, webViewJsBridge = jsBridge, modifier = webViewModifier) } }
                //                    webViewContent(Modifier.weight(1f, fill = true).fillMaxWidth())

                AndroidView(modifier = Modifier.fillMaxSize(),
                    factory = {
                        WebView(it).apply {
                            settings.javaScriptEnabled = jsEnabled
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val isEmpty = view?.title.isNullOrEmpty() && view?.contentDescription.isNullOrEmpty()
                                    if (isEmpty) Logd(TAG) { "content is empty" }
                                }
                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                    view?.let { v->
                                        (v.parent as? ViewGroup)?.removeView(v)
                                        v.destroy()
                                    }
                                    UserError.Content.report(TAG, localizedString(R.string.message_webviewclient_failure))
                                    return true
                                }
                            }
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.setSupportZoom(true)
                        }
                    },
                    update = {
                        it.settings.javaScriptEnabled = jsEnabled
                        it.loadUrl(webUrl)
                    })
            }
        }
    }
}
