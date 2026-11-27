package ac.mdiq.podcini.lyrics

internal data class HeardWord(val text: String, val time: Int)

internal fun recognizedWords(tokens: String): List<HeardWord> {
    val words = mutableListOf<HeardWord>()
    var pending = StringBuilder()
    var time = 0
    fun flush() {
        normalized(pending.toString()).split(' ').filter(String::isNotBlank).forEach { words += HeardWord(it, time) }
        pending = StringBuilder()
    }
    tokens.lineSequence().forEach { row ->
        val stamp = row.substringBefore('\t').toIntOrNull() ?: return@forEach
        for (ch in row.substringAfter('\t')) {
            if (ch.isWhitespace() || ch == '-' || ch == '\'') flush()
            else {
                if (pending.isEmpty()) time = stamp
                pending.append(ch)
            }
        }
    }
    flush()
    return words
}

/** Ordered alignment across the entire song keeps later choruses from reusing earlier anchors. */
internal fun alignLyrics(lines: List<LyricLine>, heard: List<HeardWord>): List<LyricLine> {
    val phrases = lines.map { normalized(it.text).split(' ').filter(String::isNotBlank) }
    val target = phrases.flatten()
    val width = heard.size + 1
    require((target.size + 1L) * width <= 32_000_000)
    val path = ByteArray((target.size + 1) * width)
    var previous = IntArray(width)
    var current = IntArray(width)
    for (i in target.indices) {
        for (j in heard.indices) {
            val diagonal = if (target[i] == heard[j].text) previous[j] + 1 else -1
            val best = maxOf(diagonal, previous[j + 1], current[j])
            current[j + 1] = best
            path[(i + 1) * width + j + 1] = when {
                diagonal == best -> 1
                previous[j + 1] == best -> 2
                else -> 3
            }
        }
        val tmp = previous
        previous = current
        current = tmp
    }
    val matches = IntArray(target.size) { -1 }
    var i = target.size
    var j = heard.size
    while (i > 0 && j > 0) when (path[i * width + j].toInt()) {
        1 -> { matches[--i] = --j }
        2 -> i--
        else -> j--
    }
    var cursor = 0
    return lines.mapIndexed { index, line ->
        val size = phrases[index].size
        val indices = matches.slice(cursor until cursor + size).filter { it >= 0 }
        val firstMatched = (0 until size).firstOrNull { matches[cursor + it] >= 0 }
        cursor += size
        // Use a short, continuous phrase as an anchor when the opening word was missed.
        val first = indices.firstOrNull()
        val span = if (first != null) indices.last() - first else 0
        val direct = firstMatched == 0 && indices.size >= minOf(size, 2) && indices.size * 3 >= size * 2
        val partial = firstMatched != null && firstMatched <= 2 && indices.size >= 3 &&
            indices.size * 2 >= size && span <= indices.size + 1
        if (first != null && (direct || partial) && span <= size * 2) {
            val steps = indices.zipWithNext { a, b -> (heard[b].time - heard[a].time) / (b - a) }
                .filter { it in 60..1200 }.sorted()
            val step = steps.getOrNull(steps.size / 2) ?: 250
            val estimate = heard[first].time - (firstMatched ?: 0) * step
            val earliest = heard.getOrNull(first - 1)?.time ?: 0
            val start = estimate.coerceIn(earliest.coerceAtMost(heard[first].time), heard[first].time)
            val complete = size >= 3 && indices.size == size && span == size - 1
            line.at(start).copy(needsReview = !complete)
        }
        else line.copy(start = null, end = null, words = emptyList(), needsReview = true)
    }
}


/** Prefer the supplied lyric language when a long instrumental introduction obscures detection. */
internal fun recognitionLanguage(lines: List<LyricLine>): String {
    val words = normalized(lines.joinToString(" ") { it.text }).split(' ').toSet()
    val english = setOf("the", "you", "and", "your", "with", "that", "my", "what", "this", "are", "meant", "here")
    val french = setOf("je", "les", "que", "dans", "une", "avec", "pour", "est", "pas", "mon", "mes", "qui", "toi")
    val en = english.count { it in words }
    val fr = french.count { it in words }
    return when {
        en >= 3 && en >= fr + 2 -> "en"
        fr >= 3 && fr >= en + 2 -> "fr"
        else -> "auto"
    }
}
