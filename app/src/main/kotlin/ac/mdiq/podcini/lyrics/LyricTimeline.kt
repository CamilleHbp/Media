package ac.mdiq.podcini.lyrics

/** A timed blank ends the highlight during an instrumental, while the viewport holds its last lyric. */
internal class LyricTimeline(input: List<LyricLine>) {
    data class Cue(val start: Int, val highlighted: Int, val anchor: Int)

    private val cues = mutableListOf<Cue>()
    val lines: List<LyricLine> = buildList {
        val chronological = input.filter { it.start != null }.sortedBy { it.start }.iterator()
        var anchor = -1
        for (original in input) {
            val line = if (original.start == null) original else chronological.next()
            val visible = line.text.isNotBlank()
            val row = if (visible) size else -1
            if (visible) add(line.forReading())
            line.start?.let { time ->
                if (visible) anchor = row
                cues.add(Cue(time, row, anchor))
            }
        }
    }
    val hasTiming get() = cues.isNotEmpty()

    private fun upperBound(position: Int): Int {
        var low = 0
        var high = cues.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (cues[middle].start <= position) low = middle + 1 else high = middle
        }
        return low
    }

    fun cueAt(position: Int): Cue? = cues.getOrNull(upperBound(position) - 1)

    fun nextCueAfter(position: Int): Int? = cues.getOrNull(upperBound(position))?.start

    private val wordBoundaries by lazy {
        lines.map { line -> line.words.flatMap { listOf(it.start, it.end) }.distinct().sorted().toIntArray() }
    }

    /** The reader renders word starts and ends. Artwork previews only render whole lines. */
    fun nextChangeAfter(position: Int, words: Boolean): Int? {
        val next = upperBound(position)
        val lineBoundary = cues.getOrNull(next)?.start
        val row = cues.getOrNull(next - 1)?.highlighted ?: -1
        if (!words || row < 0) return lineBoundary
        val times = wordBoundaries[row]
        val found = times.binarySearch(position)
        val wordBoundary = times.getOrNull(if (found < 0) -found - 1 else found + 1)
        return listOfNotNull(lineBoundary, wordBoundary).minOrNull()
    }

    fun activeIndex(position: Int): Int = cueAt(position)?.highlighted ?: -1
}

/** Some word-sync files bunch several whole words into a few decoder frames. Keep their line cue. */
private fun LyricLine.forReading(): LyricLine {
    var consecutiveShortWords = 0
    var wordStart = true
    for (word in words) {
        val endsAtSpace = word.text.lastOrNull()?.isWhitespace() == true
        val complete = wordStart && endsAtSpace && word.text.any(Char::isLetter)
        consecutiveShortWords = if (complete && word.end.toLong() - word.start in 0L..50L)
            consecutiveShortWords + 1 else 0
        if (consecutiveShortWords == 3) return copy(words = emptyList())
        wordStart = endsAtSpace
    }
    return this
}
