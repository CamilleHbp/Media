package ac.mdiq.podcini.lyrics

/** Keeps untimed passages in place, while resolving timed lines for playback and seeks. */
internal class LyricTimeline(input: List<LyricLine>) {
    val lines = if (input.all { it.start != null }) input.sortedBy { it.start } else input
    val timed = lines.indices.filter { lines[it].start != null }.sortedBy { lines[it].start }
    val hasTiming get() = timed.isNotEmpty()

    fun activeIndex(position: Int): Int {
        var low = 0
        var high = timed.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (lines[timed[middle]].start!! <= position) low = middle + 1 else high = middle
        }
        return timed.getOrNull(low - 1) ?: -1
    }
}
