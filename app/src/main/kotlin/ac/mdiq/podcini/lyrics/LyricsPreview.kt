package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.MediaPlayerBase
import androidx.compose.foundation.interaction.DragInteraction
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
import kotlinx.coroutines.launch

/** Shares saved/local lyrics and playback lookup results without starting another online search. */
@Composable
internal fun LyricsPreview(item: Episode, player: MediaPlayerBase?, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val song = remember(item.id, item.title, item.artist, item.albumArtist, item.album, item.duration, item.fileUrl) { Song(item) }
    val owner = LocalLifecycleOwner.current
    var lyrics by remember(song) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(song, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                LyricsRepository.playbackResults.collect { (recording, result) ->
                    if (recording == song) lyrics = result.selected
                }
            }
            LyricsRepository.timingChanges(song.id).map { change ->
                change.list.firstOrNull()?.let { Triple(it.manual, it.cache, it.query) }
            }.distinctUntilChanged().collectLatest {
                try { lyrics = LyricsRepository.lookup(song, online = false).selected }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { lyrics = null }
            }
        }
    }
    val timeline = remember(lyrics?.lines) { LyricTimeline(lyrics?.lines.orEmpty().filter { it.text.isNotBlank() }) }
    val list = rememberLazyListState()
    var follow by remember(song.id) { mutableStateOf(true) }
    val position = lyricPosition(player, song.id)
    val active by remember(timeline, position) { derivedStateOf { timeline.activeIndex(position.intValue) } }
    val openLabel = stringResource(R.string.player_open_lyrics)
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow = false }
    }
    FollowLyricLine(list, active, follow)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        LazyColumn(Modifier.fillMaxSize(), state = list,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = if (timeline.hasTiming) (maxHeight - 24.dp).coerceAtLeast(0.dp) else 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(timeline.lines.size) { index ->
                val focused = index == active
                Text(timeline.lines[index].text, modifier = Modifier
                    .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                    .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically)
                    .semantics { if (focused) selected = true },
                    color = if (focused || !timeline.hasTiming) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium))
            }
        }
        if (!follow && timeline.hasTiming) FilledTonalButton(onClick = { follow = true },
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)) { Text(stringResource(R.string.lyrics_follow)) }
    }
}
