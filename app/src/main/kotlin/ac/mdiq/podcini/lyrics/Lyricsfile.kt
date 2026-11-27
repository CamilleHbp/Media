package ac.mdiq.podcini.lyrics

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/** LRCLIB returns word starts separately from its ordinary line-timed LRC. */
internal fun parseLyricsfile(input: String): List<LyricLine> {
    require(input.length <= 1024 * 1024)
    val limits = LoaderOptions().apply { maxAliasesForCollections = 0; nestingDepthLimit = 12; codePointLimit = 1024 * 1024 }
    val document = Yaml(SafeConstructor(limits)).load<Map<*, *>>(input)
    val rows = document["lines"] as? List<*> ?: return emptyList()
    return rows.mapNotNull { entry ->
        val row = entry as? Map<*, *> ?: return@mapNotNull null
        val text = row["text"] as? String ?: return@mapNotNull null
        fun millis(value: Any?) = (value as? Number)?.toLong()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
        val start = millis(row["start_ms"])
        val end = millis(row["end_ms"])
        val source = (row["words"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        var offset = 0
        val spans = mutableListOf<LyricWord>()
        for ((i, word) in source.withIndex()) {
            val fragment = word["text"] as? String ?: break
            val pos = text.indexOf(fragment, offset)
            val at = millis(word["start_ms"]) ?: break
            if (pos < 0) break
            if (pos > offset && spans.isNotEmpty()) {
                val last = spans.last()
                spans[spans.lastIndex] = last.copy(text = last.text + text.substring(offset, pos))
            }
            val until = millis(word["end_ms"]) ?: millis(source.getOrNull(i + 1)?.get("start_ms")) ?: end ?: at
            spans += LyricWord(if (i == 0) text.substring(0, pos) + fragment else fragment, at, until.coerceAtLeast(at))
            offset = pos + fragment.length
        }
        if (spans.size == source.size && spans.isNotEmpty()) {
            val last = spans.last()
            spans[spans.lastIndex] = last.copy(text = last.text + text.substring(offset))
        } else spans.clear()
        LyricLine(text, start, end, spans)
    }
}

