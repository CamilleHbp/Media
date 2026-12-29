package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.MediaPlayerBase
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** Shares saved/local lyrics and playback lookup results without starting another online search. */
@Composable
internal fun rememberPreviewTimeline(item: Episode): LyricTimeline {
    val song = remember(item.id, item.title, item.artist, item.albumArtist, item.album, item.duration, item.fileUrl) { Song(item) }
    val owner = LocalLifecycleOwner.current
    var lyrics by remember(song) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(song, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val changes = withContext(Dispatchers.IO) { LyricsRepository.lyricsChanges(song) }
            changes.map { change ->
                change.list.map {
                    listOf(it.manual, it.cache, it.query, it.downloaded, it.localLyrics, it.localLocation)
                }
            }.distinctUntilChanged().collectLatest {
                try { lyrics = LyricsRepository.lookup(song, online = false, refreshFiles = false) { result ->
                    withContext(Dispatchers.Main.immediate) { lyrics = result.selected }
                }.selected }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { lyrics = null }
            }
        }
    }
    return remember(lyrics?.lines) { LyricTimeline(lyrics?.lines.orEmpty()) }
}

@Composable
internal fun LyricsPreview(item: Episode, player: MediaPlayerBase?, modifier: Modifier = Modifier, emptyContent: (@Composable () -> Unit)? = null, caption: Boolean = false, timeline: LyricTimeline = rememberPreviewTimeline(item), onOpen: () -> Unit) {
    val list = key(item.id) { rememberLazyListState() }
    val playback = lyricPosition(player, item.id, timeline, showTimeAndWords = false)
    var follow by rememberLyricFollow(list, item.id, playback.seekRevision)
    val position = playback.position
    val cue by remember(timeline, position) { derivedStateOf { timeline.cueAt(position.intValue) } }
    val openLabel = stringResource(R.string.player_open_lyrics)
    if (caption && timeline.lines.isEmpty()) return
    FollowLyricLine(list, timeline, cue?.anchor ?: -1, position, follow, playback.seekRevision, player?.getPlaybackSpeed() ?: 1f)
    BoxWithConstraints(if (caption) modifier.background(Color(0xC221172B)) else modifier) {
        if (timeline.lines.isEmpty() && emptyContent != null) {
            Box(Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen),
                contentAlignment = Alignment.Center) { emptyContent() }
        } else LazyColumn(Modifier.fillMaxSize(), state = list,
            contentPadding = if (caption) PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp,
                bottom = if (timeline.hasTiming) (maxHeight - 12.dp).coerceAtLeast(0.dp) else 12.dp)
                else PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp,
                    bottom = if (timeline.hasTiming) (maxHeight - 24.dp).coerceAtLeast(0.dp) else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (caption) 8.dp else 12.dp)) {
            items(timeline.lines.size) { index ->
                val focused = index == cue?.highlighted
                Text(timeline.lines[index].text, modifier = Modifier
                    .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                    .then(if (caption) Modifier.fillMaxWidth() else Modifier.heightIn(min = 48.dp))
                    .lyricMarker(focused, if (caption) Color.White else MaterialTheme.colorScheme.onSurface)
                    .padding(horizontal = 8.dp).wrapContentHeight(Alignment.CenterVertically)
                    .semantics { if (focused) selected = true },
                    textAlign = if (caption) TextAlign.Center else TextAlign.Start,
                    color = if (caption) {
                        if (focused || !timeline.hasTiming) Color.White else Color(0xFFEEE5F2)
                    } else if (focused || !timeline.hasTiming) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium)
            }
        }
        if (!follow && timeline.hasTiming) FilledTonalButton(onClick = { follow = true },
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)) { Text(stringResource(R.string.lyrics_follow)) }
    }
}
