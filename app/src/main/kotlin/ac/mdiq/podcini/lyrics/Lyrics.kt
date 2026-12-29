package ac.mdiq.podcini.lyrics

import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeAlignment
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeSyllable
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import com.mocharealm.accompanist.lyrics.core.parser.AutoParser
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

@Serializable
data class LyricWord(val text: String, val start: Int, val end: Int)

@Serializable
data class LyricLine(val text: String, val start: Int? = null, val end: Int? = null, val words: List<LyricWord> = emptyList(), val needsReview: Boolean = false) {
    fun at(time: Int): LyricLine {
        val delta = time - (start ?: time)
        return copy(start = time, end = end?.plus(delta)?.coerceAtLeast(time),
            words = words.map { it.copy(start = (it.start + delta).coerceAtLeast(0), end = (it.end + delta).coerceAtLeast(0)) })
    }
}

@Serializable
data class Recording(val title: String, val artist: String, val album: String = "", val duration: Int = 0)

@Serializable
data class Lyrics(val source: String, val track: Recording, val lines: List<LyricLine>, val instrumental: Boolean = false, val recordingLookup: Boolean = false) {
    val timed get() = lines.any { it.start != null }
    val wordTimed get() = lines.any { it.words.isNotEmpty() }
    fun render(duration: Int): SyncedLyrics {
        val ordered = lines.filter { it.start != null }.sortedBy { it.start }
        return SyncedLyrics(ordered.mapIndexed { index, line ->
            val start = line.start!!
            val next = ordered.getOrNull(index + 1)?.start ?: duration.takeIf { it > start } ?: (start + 5000)
            val end = (line.end?.takeIf { it > start } ?: next).coerceIn(start, next.coerceAtLeast(start))
            if (line.words.isEmpty()) SyncedLine(line.text, null, start, end)
            else KaraokeLine.MainKaraokeLine(line.words.map { KaraokeSyllable(it.text, it.start, it.end) },
                null, KaraokeAlignment.Start, start, end)
        })
    }
}

private val stamp = Regex("""\[(\d+):([0-5]\d)(?:[.:](\d{1,3}))?]""")
private val offsetTag = Regex("""(?im)^\[offset:([+-]?\d+)]\s*$""")
private val infoTag = Regex("""^\[[a-zA-Z]+:.*]$""")

fun timeLabel(ms: Int) = String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000)

fun parseLyrics(raw: String): List<LyricLine> {
    require(raw.length <= 1024 * 1024)
    val text = raw.removePrefix("\uFEFF").trim()
    if (text.isEmpty()) return emptyList()
    val parser = AutoParser()
    fun convert(input: String): List<LyricLine> = parser.parse(input).lines.mapNotNull { line ->
        when (line) {
            is SyncedLine -> LyricLine(line.content, line.start, line.end.takeIf { it > line.start && it < Int.MAX_VALUE })
            is KaraokeLine -> {
                val words = line.syllables.filter { it.content.isNotEmpty() }.map { LyricWord(it.content, it.start, it.end) }
                LyricLine(words.joinToString("") { it.text }, line.start, line.end, words)
            }
            else -> null
        }
    }
    // Parse LRC per row so repeated timestamps and partially timed edits keep their original positions.
    if (text.lineSequence().any { stamp.find(it)?.range?.first == 0 }) {
        val shift = offsetTag.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return text.lines().flatMap { row ->
            val tags = stamp.findAll(row).takeWhile { it.range.first == 0 || row.substring(0, it.range.first).replace(stamp, "").isEmpty() }.toList()
            if (tags.isEmpty()) return@flatMap if (infoTag.matches(row) || row.isBlank()) emptyList() else listOf(LyricLine(row))
            val content = row.substring(tags.last().range.last + 1)
            tags.map { tag ->
                val (_, minutes, seconds, fraction) = tag.groupValues
                val start = (minutes.toLong().coerceAtMost(35000) * 60000 + seconds.toInt() * 1000 + fraction.padEnd(3, '0').toInt()).toInt()
                val line = if ('<' in content) convert("[" + timeLabel(start) + "]" + content).firstOrNull() else null
                (line ?: LyricLine(content, start)).at((start - shift).coerceAtLeast(0))
            }
        }
    }
    if (parser.canParse(text)) convert(text).takeIf { it.isNotEmpty() }?.let { return it }
    return text.lines().filter(String::isNotBlank).map { LyricLine(it) }
}

/** LRCLIB can supply two independent timelines. Keep its LRC cues authoritative. */
internal fun mergeWordTimings(lines: List<LyricLine>, rich: List<LyricLine>): List<LyricLine> {
    if (rich.isEmpty()) return lines
    if (lines.none { it.start != null }) return rich
    val cues = java.util.TreeSet(lines.mapNotNull { it.start })
    val byText = rich.filter { it.words.isNotEmpty() && it.start != null }
        .groupBy { normalized(it.text) }.mapValues { it.value.toMutableList() }
    return lines.map { line ->
        val start = line.start ?: return@map line
        val candidates = byText[normalized(line.text)] ?: return@map line
        val match = candidates.minByOrNull { abs(it.start!! - start) } ?: return@map line
        if (abs(match.start!! - start) > 500) return@map line
        candidates.remove(match)
        val next = cues.higher(start) ?: Int.MAX_VALUE
        val words = match.at(start).words
        if (words.any { it.start < start || it.start >= next || it.end <= it.start } ||
            words.zipWithNext().any { (a, b) -> a.start > b.start }) return@map line
        line.copy(words = words.map { it.copy(end = minOf(it.end, next)) })
    }
}

fun exportLyrics(lines: List<LyricLine>): String = lines.joinToString("\n") { line ->
    val start = line.start ?: return@joinToString line.text
    buildString {
        append('[').append(timeLabel(start)).append(']')
        if (line.words.isEmpty()) append(line.text)
        else {
            line.words.forEach { append('<').append(timeLabel(it.start)).append('>').append(it.text) }
            append('<').append(timeLabel(line.words.last().end)).append('>')
        }
    }
}

internal fun normalized(value: String): String = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

private val versions = Regex("""\b(live|remix|radio edit|acoustic|demo|instrumental|karaoke|remaster(?:ed)?|extended|cover)\b""")
private fun similarity(a: String, b: String): Double {
    val left = normalized(a).split(' ').filter(String::isNotBlank).toSet()
    val right = normalized(b).split(' ').filter(String::isNotBlank).toSet()
    if (left.isEmpty() || right.isEmpty()) return 0.0
    return 2.0 * left.intersect(right).size / (left.size + right.size)
}

private fun recordingVersions(track: Recording): Set<String> =
    versions.findAll(normalized(track.title + " " + track.album)).map { it.value }.toSet()

fun matchScore(query: Recording, result: Recording): Double {
    val title = similarity(query.title, result.title)
    val artist = similarity(query.artist, result.artist)
    val durationKnown = result.duration > 0 && query.duration > 0
    val difference = abs(result.duration.toLong() - query.duration)
    val versionMismatch = recordingVersions(query) != recordingVersions(result)
    return 0.52 * title + 0.35 * artist + 0.05 * similarity(query.album, result.album) +
        (if (durationKnown) 0.08 * (1.0 - difference / 15000.0).coerceAtLeast(0.0) else 0.0) -
        (if (versionMismatch) 0.35 else 0.0) - (if (durationKnown && difference > 15000) 0.18 else 0.0)
}

private fun exactRecording(query: Recording, lyrics: Lyrics): Boolean {
    val track = lyrics.track
    return query.album.isNotBlank() && query.artist.isNotBlank() &&
        normalized(query.album) == normalized(track.album) && normalized(query.title) == normalized(track.title) &&
        normalized(query.artist) == normalized(track.artist) && query.duration > 0 && track.duration > 0 &&
        abs(query.duration.toLong() - track.duration) <= 750
}

internal fun preferredLyrics(manual: Lyrics?, local: Lyrics?, remote: Lyrics?): Lyrics? =
    manual ?: local?.takeIf { it.timed || it.instrumental } ?: remote?.takeIf { it.timed } ?: local ?: remote

private fun confidentTimed(query: Recording, lyrics: Lyrics): Boolean {
    val track = lyrics.track
    return lyrics.timed && query.artist.isNotBlank() && normalized(query.artist) == normalized(track.artist) &&
        normalized(query.title) == normalized(track.title) && recordingVersions(query) == recordingVersions(track) &&
        query.duration > 0 && track.duration > 0 && abs(query.duration.toLong() - track.duration) <= 3000
}

fun ranked(query: Recording, pool: List<Lyrics>) = pool.sortedWith(
    compareByDescending<Lyrics> { exactRecording(query, it) && (it.timed || it.instrumental) }.thenByDescending { confidentTimed(query, it) }.thenByDescending { matchScore(query, it.track) }
        .thenByDescending { it.recordingLookup }
        .thenByDescending { it.wordTimed }.thenByDescending { it.timed }).distinctBy { it.copy(recordingLookup = false) }

fun clearMatch(query: Recording, options: List<Lyrics>): Lyrics? {
    // Cached candidates can predate the current matching rules.
    val eligible = ranked(query, options.filter { lyrics ->
        val last = lyrics.lines.maxOfOrNull { it.start ?: 0 } ?: 0
        val durationFits = !lyrics.timed || query.duration <= 0 || lyrics.track.duration <= 0 ||
            abs(query.duration.toLong() - lyrics.track.duration) <= 3000
        durationFits && listOf(query.duration, lyrics.track.duration).all { it <= 0 || last.toLong() <= it.toLong() + 1500 }
    })
    val first = eligible.firstOrNull() ?: return null
    if (matchScore(query, first.track) < 0.85) return null
    if (exactRecording(query, first) && (first.timed || first.instrumental)) {
        return first.takeUnless { eligible.drop(1).any {
            exactRecording(query, it) && (it.instrumental != first.instrumental ||
                ((!first.recordingLookup || it.recordingLookup) && conflictingTiming(first, it)))
        } }
    }
    val alternative = eligible.drop(1).filterNot { confidentTimed(query, first) && !it.timed && !it.instrumental }.firstOrNull {
        normalized(it.track.title) != normalized(first.track.title) || normalized(it.track.artist) != normalized(first.track.artist) ||
            recordingVersions(it.track) != recordingVersions(first.track) ||
            (it.track.duration > 0 && first.track.duration > 0 && abs(it.track.duration - first.track.duration) > 3000) ||
            it.instrumental != first.instrumental || conflictingTiming(first, it)
    }
    return first.takeIf { alternative == null || matchScore(query, first.track) - matchScore(query, alternative.track) >= 0.06 ||
        (query.album.isNotBlank() && normalized(first.track.album) == normalized(query.album) &&
            normalized(alternative.track.album) != normalized(query.album) && matchScore(query, first.track) > matchScore(query, alternative.track)) }
}

private fun conflictingTiming(a: Lyrics, b: Lyrics): Boolean {
    if (!a.timed || !b.timed) return false
    val left = a.lines.mapNotNull { it.start }.sorted()
    val right = b.lines.mapNotNull { it.start }.sorted()
    // Compare onsets across the song, including the chorus. Provider rounding alone is harmless.
    return (0..4).count { part ->
        abs(left[(left.lastIndex * part) / 4] - right[(right.lastIndex * part) / 4]) > 1500
    } >= 3
}
