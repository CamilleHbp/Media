package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.actions.ButtonTypes
import ac.mdiq.podcini.ui.actions.hasReadableText
import ac.mdiq.podcini.R
import ac.mdiq.podcini.lyrics.LyricsPreview
import ac.mdiq.podcini.playback.MediaPlayerBase
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.utils.durationStringAdapt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat

@Composable
internal fun ReadEpisodeAloud(episode: Episode) {
    if (episode.hasReadableText) TextButton(onClick = { ActionButton(episode, typeInit = ButtonTypes.TTS_NOW).onClick() }) {
        Text(stringResource(R.string.TTS_now))
    }
}

/** Empty values and their section headings are omitted together. */
internal fun playerDetailSections(item: Episode, tagSummary: String): List<Pair<Int, String>> = buildList {
    fun section(label: Int, value: String?) {
        value?.trim()?.takeIf(String::isNotEmpty)?.let { add(label to it) }
    }
    section(R.string.archive_notes, item.comment)
    section(R.string.tags_label, tagSummary)
    section(R.string.lyrics_artist, item.artist)
    section(R.string.player_album, item.album)
    section(R.string.player_album_artist, item.albumArtist.takeIf { it != item.artist })
    section(R.string.player_source, item.feed?.title ?: item.parentTitle)
    section(R.string.player_duration, item.duration.takeIf { it > 0 }?.let(::durationStringAdapt))
    section(R.string.description_label, HtmlCompat.fromHtml(item.description?.takeIf(String::isNotBlank)
        ?: item.shortDescription.orEmpty(), HtmlCompat.FROM_HTML_MODE_COMPACT).toString())
    section(R.string.archive_bookmarks, item.marks.sorted().joinToString(" · ") { durationStringAdapt(it.toInt()) })
    section(R.string.archive_chapters, item.chapters.filter { !it.title.isNullOrBlank() }.joinToString("\n") {
        durationStringAdapt(it.start.toInt()) + "  " + it.title.orEmpty()
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.PlayerReadingPreview(item: Episode, player: MediaPlayerBase?, tab: Int, selectTab: (Int) -> Unit,
                                  onDetails: () -> Unit, onLyrics: () -> Unit) {
    val open = if (tab == 1) onLyrics else onDetails
    val action = stringResource(if (tab == 1) R.string.player_open_lyrics else R.string.player_open_details)
    PrimaryTabRow(selectedTabIndex = tab) {
        listOf(R.string.player_details_notes, R.string.lyrics_title).forEachIndexed { index, title ->
            Tab(selected = tab == index, onClick = { selectTab(index) }, text = { Text(stringResource(title)) })
        }
    }
    key(item.id, tab) {
        if (tab == 1) LyricsPreview(item, player, Modifier.weight(1f).fillMaxWidth(), onOpen = onLyrics)
        else {
            // Read the current Realm snapshot on recomposition so edits are immediately reflected.
            val sections = playerDetailSections(item, tagLabels(item.tags).joinToString(" · "))
            LazyColumn(Modifier.weight(1f).fillMaxWidth().clickable(role = Role.Button, onClickLabel = action, onClick = open),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (item.hasReadableText) item { ReadEpisodeAloud(item) }
                items(sections.size, key = { sections[it].first }) { index ->
                    val (label, value) = sections[index]
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(value, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
    OutlinedButton(onClick = open, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(action)
        Spacer(Modifier.weight(1f))
    }
}
