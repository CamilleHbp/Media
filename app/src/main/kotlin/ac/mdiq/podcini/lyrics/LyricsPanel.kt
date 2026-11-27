package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.MediaPlayerBase
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.ui.compose.ArchiveArtwork
import ac.mdiq.podcini.ui.compose.ArchiveSeekBar
import ac.mdiq.podcini.ui.compose.isLightTheme
import ac.mdiq.podcini.ui.compose.startArchivePlayback
import ac.mdiq.podcini.playback.PlayerStatusSimple
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import java.io.IOException
import java.util.UUID
import androidx.work.WorkInfo
import androidx.work.WorkManager
import ac.mdiq.podcini.storage.model.libraryJson
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.KaraokeLineText
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import kotlinx.coroutines.*

@Composable
private fun sourceName(source: String): String = when {
    source.startsWith("file.") -> stringResource(R.string.lyrics_file, source.substringAfter('.').uppercase())
    source == "embedded" -> stringResource(R.string.lyrics_embedded)
    source == "manual" -> stringResource(R.string.lyrics_manual)
    source == "import" -> stringResource(R.string.lyrics_imported)
    else -> source
}

@Composable
private fun Action(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(enabled = enabled, onClick = onClick) { Text(stringResource(label)) }
}

@Composable
internal fun LyricsPanel(item: Episode, player: MediaPlayerBase?, playerId: Int = 0,
                         onDetails: (() -> Unit)? = null, closeLabel: Int = R.string.lyrics_back, close: (() -> Unit)? = null) {
    val song = remember(item.id, item.title, item.artist, item.album, item.duration, item.fileUrl) { Song(item) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lookup by remember { mutableStateOf(Lookup()) }
    var draft by remember { mutableStateOf<Lyrics?>(null) }
    var query by remember { mutableStateOf(song.tags) }
    var request by remember { mutableIntStateOf(0) }
    var force by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    val timing by remember(song.id) {
        LyricsRepository.timingChanges(song.id).map { change ->
            val row = change.list.firstOrNull()
            row?.timingId.orEmpty() to row?.timingProposal.orEmpty()
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = "" to "")
    val workId = timing.first
    val manager = remember(ctx) { WorkManager.getInstance(ctx) }
    val info by remember(workId) {
        if (workId.isEmpty()) kotlinx.coroutines.flow.flowOf(null)
        else manager.getWorkInfoByIdFlow(UUID.fromString(workId))
    }.collectAsStateWithLifecycle(initialValue = null)
    val running = workId.isNotEmpty() && info?.id?.toString() == workId && info?.state?.isFinished == false
    val proposal = remember(timing.second) { timing.second.takeIf(String::isNotBlank)?.let { libraryJson.decodeFromString<Lyrics>(it) } }
    LaunchedEffect(workId, proposal) { if (proposal != null) draft = null }
    val preview = draft ?: proposal
    var folder by remember { mutableStateOf<Uri?>(null) }
    var sidecarDraft by remember { mutableStateOf<Lyrics?>(null) }
    var baseline by remember { mutableStateOf<Map<String,String>?>(null) }
    val current = preview ?: lookup.selected
    val blank = Lyrics("manual", song.tags, emptyList())

    LaunchedEffect(song, request) {
        if (!force) LyricsRepository.playbackResults.collect { (recording, result) ->
            if (recording == song && !lookup.override && draft == null) lookup = result
        }
    }
    LaunchedEffect(song, request, "lookup") {
        busy = true
        try {
            val found = LyricsRepository.lookup(song, force || (song.music && LyricsRepository.automatic), query, force) {
                withContext(Dispatchers.Main.immediate) { if (!lookup.override || it.override) lookup = it }
            }
            lookup = if (lookup.override && !found.override) lookup.copy(options = found.options) else found
            if (draft == null && sidecarDraft == null) baseline = lookup.files
            if (folder == null) folder = lookup.folder.takeIf(String::isNotBlank)?.let(Uri::parse)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = R.string.lyrics_error }
        finally { busy = false }
    }
    fun edit(value: Lyrics) {
        if (draft == null) baseline = lookup.files
        draft = value
        message = 0
    }
    fun sidecar(value: Lyrics, replace: Boolean = false) {
        saving = true
        scope.launch {
            try {
                val text = exportLyrics(value.lines)
                val ext = if (value.timed) "lrc" else "txt"
                val success = LyricsRepository.saveSidecar(song, folder, ext, text, baseline, replace)
                if (success) {
                    folder?.let { chosen ->
                        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        if (runCatching { ctx.contentResolver.takePersistableUriPermission(chosen, flags) }.isSuccess)
                            LyricsRepository.rememberFolder(song, chosen.toString())
                    }
                    baseline = baseline.orEmpty() + (ext to text)
                    sidecarDraft = null
                    message = R.string.lyrics_saved_file
                } else dialog = "conflict"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { dialog = "folder" }
            finally { saving = false }
        }
    }
    fun save(value: Lyrics) {
        saving = true
        scope.launch {
            try {
                LyricsRepository.save(song, value)
                lookup = lookup.copy(selected = value, override = true)
                draft = null
                if (song.location.isNotBlank() && value.lines.isNotEmpty()) {
                    sidecarDraft = value
                    sidecar(value)
                } else { saving = false; message = R.string.lyrics_saved }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { saving = false; message = R.string.lyrics_error }
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val lines = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { parseLyrics(readLyricText(it)) }.orEmpty() }
                if (lines.isEmpty()) message = R.string.lyrics_error else edit(Lyrics("import", song.tags, lines))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.lyrics_error }
        }
    }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(lyricMimeType(if ((sidecarDraft ?: current)?.timed == true) "lrc" else "txt"))) { uri ->
        val value = sidecarDraft ?: current
        if (uri != null && value != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { it.write(exportLyrics(value.lines).encodeToByteArray()) }
                }
                message = R.string.lyrics_saved_file
                sidecarDraft = null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.lyrics_copy_failed }
        }
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { folder = uri; sidecarDraft?.let { sidecar(it) } }
    }
    fun suggest(value: Lyrics, allowDownload: Boolean) {
        message = 0
        scope.launch {
            try { LyricsTimingWorker.start(ctx, song, value, allowDownload) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.lyrics_timing_failed }
        }
    }

    val colors = MaterialTheme.colorScheme
    val light = isLightTheme()
    val stage = if (light) colors.onPrimaryContainer else colors.surfaceContainerLow
    val ink = if (light) colors.primaryContainer else colors.onSurface
    val canEdit = !saving && !running
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(colors.surface), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (close != null) IconButton(onClick = close) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(closeLabel))
            }
            ArchiveArtwork(item, Modifier.padding(start = 4.dp).size(40.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(song.tags.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (song.tags.artist.isNotBlank()) Text(song.tags.artist, style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onDetails != null) IconButton(onClick = onDetails) {
                Icon(ImageVector.vectorResource(R.drawable.ic_info), stringResource(R.string.player_open_details))
            }
            Box {
                IconButton(onClick = { menu = true }, enabled = canEdit) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.lyrics_options))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    fun open(name: String) { menu = false; dialog = name }
                    LyricMenuItem(R.string.lyrics_search) { open("search") }
                    if (lookup.options.isNotEmpty()) LyricMenuItem(R.string.lyrics_matches) { open("matches") }
                    LyricMenuItem(R.string.lyrics_import) { menu = false; importFile.launch(arrayOf("*/*")) }
                    HorizontalDivider()
                    LyricMenuItem(R.string.lyrics_edit) { open("edit") }
                    if (current != null && current.lines.isNotEmpty()) {
                        LyricMenuItem(R.string.lyrics_tap) { open("tap") }
                        if (current.timed) LyricMenuItem(R.string.lyrics_shift) { open("shift") }
                        if (song.location.isNotBlank()) LyricMenuItem(R.string.lyrics_suggest) {
                            menu = false
                            if (AudioTiming.installed) suggest(current, false) else dialog = "model"
                        }
                    }
                    if (lookup.override) {
                        HorizontalDivider()
                        LyricMenuItem(R.string.lyrics_reset) { open("reset") }
                    }
                }
            }
        }
        if (saving || running || (busy && current != null)) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth().background(stage), contentAlignment = Alignment.Center) {
            if (current != null && current.lines.isNotEmpty()) {
                Box(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                    key(current.lines) { LyricsReader(current, player, song, ink) }
                }
            } else {
                val stateLabel = when {
                    current?.instrumental == true -> R.string.lyrics_instrumental
                    busy -> R.string.lyrics_searching
                    lookup.options.isNotEmpty() -> R.string.lyrics_choose
                    lookup.failed -> R.string.lyrics_lookup_failed
                    else -> R.string.lyrics_empty
                }
                Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(28.dp), color = ink)
                    Text(stringResource(stateLabel), style = MaterialTheme.typography.titleLarge, color = ink,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (!busy && current?.instrumental != true) FilledTonalButton(onClick = {
                        dialog = if (lookup.options.isNotEmpty()) "matches" else "search"
                    }) { Text(stringResource(if (lookup.options.isNotEmpty()) R.string.lyrics_matches else R.string.lyrics_search)) }
                }
            }
        }
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val statusMessage = when {
                message != 0 -> message
                proposal != null -> R.string.lyrics_review_timing
                info?.id?.toString() != workId -> 0
                info?.state == WorkInfo.State.FAILED -> R.string.lyrics_timing_failed
                info?.state == WorkInfo.State.SUCCEEDED && info?.outputData?.getBoolean("matched", true) == false -> R.string.lyrics_no_alignment
                else -> 0
            }
            if (statusMessage != 0) Text(stringResource(statusMessage), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (running) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.lyrics_analyzing), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Action(R.string.cancel_label) { manager.cancelWorkById(UUID.fromString(workId)) }
            }
            if (preview != null) Text(stringResource(R.string.lyrics_preview, sourceName(preview.source)),
                style = MaterialTheme.typography.labelLarge, color = colors.primary)
            if (preview != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = canEdit, onClick = { preview.let(::save) }) { Text(stringResource(R.string.lyrics_save)) }
                Action(R.string.lyrics_discard, canEdit) { draft = null; message = 0; if (workId.isNotBlank()) scope.launch { LyricsTimingWorker.clear(song.id, workId) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) {
                    if (player != null) ArchiveSeekBar(playerId)
                    else if (item.duration > 0) Text(ac.mdiq.podcini.storage.utils.durationStringFull(item.duration), style = MaterialTheme.typography.labelLarge)
                }
                val status by player?.statusSimpleFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(PlayerStatusSimple.OTHER) }
                val loading by player?.loadingFlow?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
                val playing = status == PlayerStatusSimple.PLAYING
                FilledTonalIconButton(onClick = {
                    if (playing) player?.pause(false) else startArchivePlayback(item, player, playerId)
                }, enabled = !loading, modifier = Modifier.size(52.dp)) {
                    Icon(ImageVector.vectorResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_48dp),
                        stringResource(if (playing) R.string.archive_pause else R.string.archive_play), Modifier.size(28.dp))
                }
            }
        }
    }

    when (dialog) {
        "reset" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.lyrics_reset)) },
            text = { Text(stringResource(R.string.lyrics_reset_body)) },
            dismissButton = { Action(R.string.cancel_label) { dialog = "" } },
            confirmButton = { Action(R.string.lyrics_reset) {
                dialog = ""
                saving = true
                scope.launch {
                    try {
                        LyricsRepository.reset(song)
                        if (workId.isNotBlank()) LyricsTimingWorker.clear(song.id, workId)
                        lookup = Lookup(); draft = null; sidecarDraft = null; message = 0
                        force = false; query = song.tags; request++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { message = R.string.lyrics_error }
                    finally { saving = false }
                }
            } })
        "search" -> {
            var title by remember { mutableStateOf(query.title) }
            var artist by remember { mutableStateOf(query.artist) }
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.lyrics_search)) },
                text = { Column {
                    OutlinedTextField(title, { title = it }, singleLine = true, label = { Text(stringResource(R.string.lyrics_track)) })
                    OutlinedTextField(artist, { artist = it }, singleLine = true, label = { Text(stringResource(R.string.lyrics_artist)) })
                } }, confirmButton = { Action(R.string.lyrics_search, title.isNotBlank()) {
                    query = song.tags.copy(title = title.trim(), artist = artist.trim()); force = true; request++; dialog = "matches"
                } }, dismissButton = { Action(R.string.cancel_label) { dialog = "" } })
        }
        "matches" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.lyrics_matches)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                if (busy) LinearProgressIndicator()
                if (!busy && lookup.options.isEmpty()) Text(stringResource(if (lookup.failed) R.string.lyrics_lookup_failed else R.string.lyrics_empty))
                lookup.options.forEach { value ->
                    ListItem(headlineContent = { Text(value.track.title) }, supportingContent = {
                        Text(listOf(value.track.artist, value.track.album, value.track.duration.takeIf { it > 0 }?.let(::timeLabel).orEmpty(),
                            sourceName(value.source), stringResource(when {
                                value.instrumental -> R.string.lyrics_instrumental
                                value.wordTimed -> R.string.lyrics_word
                                value.timed -> R.string.lyrics_line
                                else -> R.string.lyrics_plain
                            })).filter(String::isNotBlank).joinToString(" · "))
                    }, modifier = Modifier.clickable { edit(value); dialog = "" })
                }
            } }, confirmButton = { Action(R.string.lyrics_search) { dialog = "search" } },
            dismissButton = { Action(R.string.close) { dialog = "" } })
        "edit" -> {
            val value = current ?: blank
            var text by remember { mutableStateOf(exportLyrics(value.lines)) }
            var invalid by remember { mutableStateOf(false) }
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.lyrics_edit)) },
                text = { OutlinedTextField(text, { text = it; invalid = false }, isError = invalid,
                    supportingText = if (invalid) ({ Text(stringResource(R.string.lyrics_check_text)) }) else null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 340.dp),
                    label = { Text(stringResource(R.string.lyrics_text)) }) },
                confirmButton = { Action(R.string.lyrics_preview_action, text.isNotBlank()) {
                    runCatching { parseLyrics(text) }.onSuccess { edit(value.copy(lines = it, instrumental = false)); dialog = "" }
                        .onFailure { invalid = true }
                } }, dismissButton = { Action(R.string.cancel_label) { dialog = "" } })
        }
        "tap" -> if (current != null) TapDialog(current, player, { edit(it); dialog = "" }, { dialog = "" })
        "shift" -> {
            var seconds by remember { mutableStateOf("0") }
            val delta = seconds.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 86400 }?.times(1000)?.toInt()
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.lyrics_shift)) },
                text = { OutlinedTextField(seconds, { seconds = it }, singleLine = true,
                    isError = seconds.isNotBlank() && delta == null,
                    supportingText = if (seconds.isNotBlank() && delta == null) ({ Text(stringResource(R.string.lyrics_shift_range)) }) else null,
                    label = { Text(stringResource(R.string.lyrics_seconds)) }) },
                confirmButton = { Action(R.string.lyrics_preview_action, delta != null) {
                    if (current != null && delta != null) edit(current.copy(lines = current.lines.map { line ->
                        line.start?.let { line.at((it + delta).coerceAtLeast(0)) } ?: line
                    }))
                    dialog = ""
                } }, dismissButton = { Action(R.string.cancel_label) { dialog = "" } })
        }
        "model" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.lyrics_suggest)) },
            text = { Text(stringResource(R.string.lyrics_model)) }, confirmButton = { Action(R.string.lyrics_download) { dialog = ""; current?.let { suggest(it, true) } } },
            dismissButton = { Action(R.string.cancel_label) { dialog = "" } })
        "folder", "conflict" -> {
            val conflict = dialog == "conflict"
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(stringResource(if (conflict) R.string.lyrics_conflict else R.string.lyrics_saved)) },
                text = { Column {
                    Text(stringResource(if (conflict) R.string.lyrics_conflict_body else R.string.lyrics_folder_body))
                    if (conflict) {
                        Action(R.string.lyrics_reload) {
                            dialog = ""
                            val saved = sidecarDraft ?: return@Action
                            scope.launch {
                                try {
                                    val files = withContext(Dispatchers.IO) { LyricFiles(song.location, folder).snapshot() }
                                    val ext = if (saved.timed) "lrc" else "txt"
                                    val external = files[ext] ?: throw IOException()
                                    edit(Lyrics("file." + ext, song.tags, parseLyrics(external))); baseline = files
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { message = R.string.lyrics_error }
                            }
                        }
                        Action(R.string.lyrics_replace) { dialog = ""; sidecarDraft?.let { sidecar(it, true) } }
                    } else Action(R.string.lyrics_select_folder) { dialog = ""; chooseFolder.launch(null) }
                    Action(R.string.lyrics_copy) { dialog = ""; copy.launch(song.tags.title + if (sidecarDraft?.timed == true) ".lrc" else ".txt") }
                } }, confirmButton = { Action(R.string.lyrics_keep) { dialog = ""; sidecarDraft = null; message = R.string.lyrics_saved } })
        }
    }
}

@Composable
private fun LyricMenuItem(label: Int, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = onClick)
}

@Composable
private fun LyricsReader(value: Lyrics, player: MediaPlayerBase?, song: Song, ink: Color) {
    val state = rememberLazyListState()
    val timeline = remember(value.lines) { LyricTimeline(value.lines) }
    val lines = timeline.lines
    val karaoke = remember(timeline, song.tags.duration) {
        val rendered = value.render(song.tags.duration).lines
        timeline.timed.zip(rendered).mapNotNull { (index, line) -> (line as? KaraokeLine)?.let { index to it } }.toMap()
    }
    var follow by remember(value) { mutableStateOf(true) }
    val position = lyricPosition(player, song.id)
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) follow = false
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val focusInset = (maxHeight * 0.18f).coerceAtMost(104.dp)
        val lyricStyle = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
        val active by remember(timeline, position) { derivedStateOf { timeline.activeIndex(position.intValue) } }
        FollowLyricLine(state, active, follow)
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = if (value.timed) focusInset else 24.dp, bottom = if (value.timed) maxHeight - focusInset else 24.dp)) {
                itemsIndexed(lines) { i, line ->
                    val focused = value.timed && i == active
                    val text = androidx.compose.ui.text.buildAnnotatedString {
                        if (line.needsReview || (value.timed && line.start == null)) append(if (line.start == null) "—  " else "≈  ")
                        if (!focused || line.words.isEmpty()) append(line.text)
                        else for (word in line.words) {
                            val offset = length
                            append(word.text)
                            if (position.intValue in word.start until word.end) addStyle(androidx.compose.ui.text.SpanStyle(
                                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), offset, length)
                        }
                    }
                    val modifier = if (line.start == null || player == null) Modifier else Modifier.clickable { player.seekTo(line.start) }
                    val wordLine = karaoke[i]
                    if (wordLine != null && !line.needsReview && android.os.Build.VERSION.SDK_INT >= 29) {
                        KaraokeLineText(wordLine, { position.intValue }, modifier = modifier.fillMaxWidth().semantics {
                            contentDescription = line.text
                            selected = focused
                        }, normalLineTextStyle = lyricStyle, activeColor = if (focused) ink else ink.copy(alpha = 0.72f),
                            blendMode = BlendMode.SrcOver)
                    } else Text(text, modifier = modifier.fillMaxWidth().heightIn(min = if (line.start != null) 48.dp else 0.dp)
                        .wrapContentHeight(Alignment.CenterVertically).padding(vertical = 10.dp).semantics { if (focused) selected = true },
                        style = when {
                            !value.timed -> MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium)
                            else -> lyricStyle
                        }, color = if (focused || !value.timed) ink else ink.copy(alpha = 0.72f))
                }
            }
        if (!follow && value.timed) FilledTonalButton(onClick = { follow = true },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) { Text(stringResource(R.string.lyrics_follow)) }
    }
}

@Composable
private fun TapDialog(value: Lyrics, player: MediaPlayerBase?, apply: (Lyrics) -> Unit, dismiss: () -> Unit) {
    var lines by remember { mutableStateOf(value.lines) }
    var index by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    LaunchedEffect(index) { list.animateScrollToItem(index.coerceAtMost(lines.lastIndex)) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.lyrics_tap)) },
        text = { Column {
            LazyColumn(Modifier.height(230.dp), state = list) {
                itemsIndexed(lines) { i, line ->
                    Text((if (line.needsReview && line.start != null) "≈ " else "") + (line.start?.let(::timeLabel) ?: "—") + "   " + line.text, Modifier.fillMaxWidth().selectable(selected = i == index, onClick = { index = i })
                        .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp, vertical = 6.dp),
                        fontWeight = if (i == index) FontWeight.Bold else FontWeight.Normal,
                        color = if (i == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
            Action(R.string.lyrics_transport, player != null) { player?.playPause() }
            Action(R.string.lyrics_stamp, index < lines.size && player != null) {
                val stamp = player?.getPosition()?.coerceAtLeast(0) ?: return@Action
                lines = lines.toMutableList().also { it[index] = it[index].at(stamp).copy(needsReview = false) }
                index++
            }
        } }, confirmButton = { Action(R.string.lyrics_preview_action) { apply(value.copy(lines = lines)) } },
        dismissButton = { Action(R.string.cancel_label, onClick = dismiss) })
}

