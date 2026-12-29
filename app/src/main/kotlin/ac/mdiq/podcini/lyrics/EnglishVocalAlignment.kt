package ac.mdiq.podcini.lyrics

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

// Token IDs of the pinned wav2vec2-base-960h English CTC vocabulary (0 is blank).
private const val vocabulary = "    |ETAONIHSRDLUMWCFGYPBVK'XJQZ"

private fun letters(text: String) = text.uppercase(Locale.ROOT).replace('’', '\'')
    .replace(Regex("[^A-Z' ]"), " ").trim().replace(Regex(" +"), "|")

internal suspend fun alignTimedEnglish(model: File, pcm: File, lines: List<LyricLine>): List<LyricLine> {
    val result = lines.map { it.copy(needsReview = true) }.toMutableList()
    val duration = (pcm.length() / 64).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val indices = lines.indices.filter { (lines[it].start ?: -1) in 0 until duration && lines[it].text.isNotBlank() }
        .sortedBy { lines[it].start }
    val env = OrtEnvironment.getEnvironment()
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        env.createSession(model.path, options).use { session ->
            RandomAccessFile(pcm, "r").use { audio ->
                var i = 0
                while (i < indices.size) {
                    currentCoroutineContext().ensureActive()
                    val first = i
                    val firstTime = lines[indices[first]].start!!
                    i++
                    while (i < indices.size && lines[indices[i]].start!! - firstTime < 20_000 && i - first < 12) i++
                    val group = indices.subList(first, i)
                    val lastTime = lines[group.last()].start!!
                    val nextStart = indices.getOrNull(i)?.let { lines[it].start!!.toLong() } ?: duration.toLong()
                    val text = group.map { letters(lines[it].text) }
                    if (text.any { it.isEmpty() } || text.sumOf { it.length } > 650) continue
                    val starts = group.map { lines[it].start!! }
                    fun measure(lead: Int, tail: Int): List<VocalCue?> {
                        val begin = (firstTime - lead).coerceAtLeast(0)
                        val end = minOf(duration.toLong(), lastTime + 8000L, nextStart + tail).toInt()
                        return if (end - begin < 100) List(group.size) { null } else
                            measureVocals(audio, env, session, begin, end, text, starts)
                    }
                    val primary = measure(2500, 500)
                    group.forEachIndexed { n, index ->
                        val cue = primary[n] ?: return@forEachIndexed
                        val prior = starts[n]
                        if (abs(cue.time - prior) < 120) {
                            if (cue.strong) result[index] = lines[index].at(cue.time).copy(needsReview = false)
                            return@forEachIndexed
                        }
                        currentCoroutineContext().ensureActive()
                        val left = (prior - 1500).coerceAtLeast(0)
                        val following = indices.getOrNull(first + n + 1)?.let { lines[it].start!!.toLong() } ?: duration.toLong()
                        val right = minOf(duration.toLong(), prior + 12000L, following + 750).toInt()
                        val local = measureVocals(audio, env, session, left, right, listOf(text[n]), listOf(prior)).single()
                        refineVocalOnset(prior, cue, local)?.let {
                            result[index] = lines[index].at(it).copy(needsReview = false)
                        }
                    }
                }
            }
        }
    }
    return result
}

private fun measureVocals(audio: RandomAccessFile, env: OrtEnvironment, session: OrtSession,
                          begin: Int, end: Int, text: List<String>, starts: List<Int>): List<VocalCue?> {
    val data = ByteArray((end - begin) * 64)
    audio.seek(begin * 64L)
    audio.readFully(data)
    val samples = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    var sum = 0.0
    var squares = 0.0
    for (n in 0 until samples.limit()) {
        val value = samples[n].toDouble()
        sum += value
        squares += value * value
    }
    val mean = sum / samples.limit()
    val deviation = sqrt((squares / samples.limit() - mean * mean).coerceAtLeast(1e-10))
    for (n in 0 until samples.limit()) samples.put(n, ((samples[n] - mean) / deviation).toFloat())
    OnnxTensor.createTensor(env, samples, longArrayOf(1, samples.limit().toLong())).use { tensor ->
        session.run(mapOf("input_values" to tensor)).use { output ->
            @Suppress("UNCHECKED_CAST")
            val frames = (output[0].value as Array<Array<FloatArray>>)[0]
            return vocalOnsets(text, starts, begin, frames)
        }
    }
}

internal data class VocalCue(val time: Int, val strong: Boolean)

/** The passage identifies the occurrence. A second fit isolates its opening word from adjacent lines. */
internal fun refineVocalOnset(prior: Int, passage: VocalCue, isolated: VocalCue?): Int? {
    if (isolated == null) return null
    val difference = abs(passage.time - isolated.time)
    return when {
        difference <= 120 -> (passage.time + isolated.time) / 2
        difference <= 500 && isolated.strong && (passage.time > prior) == (isolated.time > prior) -> isolated.time
        else -> null
    }
}

/** Ordered blank/letter CTC states prevent a repeated chorus from borrowing another occurrence. */
internal fun vocalOnsets(text: List<String>, starts: List<Int>, begin: Int, frames: Array<FloatArray>): List<VocalCue?> {
    val tokens = mutableListOf(0)
    val first = IntArray(text.size)
    val last = IntArray(text.size)
    for ((i, phrase) in text.withIndex()) {
        if (i > 0) tokens.addAll(listOf(4, 0))
        first[i] = tokens.size
        for (c in phrase) tokens.addAll(listOf(vocabulary.indexOf(c), 0))
        last[i] = tokens.size - 2
    }
    val count = tokens.size
    val paths = Array(frames.size) { ByteArray(count) }
    var prev = FloatArray(count) { Float.NEGATIVE_INFINITY }.also { it[0] = 0f }
    var next = FloatArray(count)
    for ((t, scores) in frames.withIndex()) {
        for (j in tokens.indices) {
            var step = 0
            if (j >= 1 && prev[j - 1] > prev[j]) step = 1
            if (j >= 2 && tokens[j] != 0 && tokens[j] != tokens[j - 2] && prev[j - 2] > prev[j - step]) step = 2
            paths[t][j] = step.toByte()
            next[j] = prev[j - step] + scores[tokens[j]]
        }
        // Keep the search local to each supplied cue, including repeated identical phrases.
        for (i in first.indices) if (abs(begin + t * 20 + 10 - starts[i]) > 1500) next[first[i]] = Float.NEGATIVE_INFINITY
        val tmp = prev
        prev = next
        next = tmp
    }
    var state = if (prev.last() > prev[count - 2]) count - 1 else count - 2
    if (!prev[state].isFinite()) return List(text.size) { null }
    val time = IntArray(count)
    val supported = BooleanArray(count)
    for (t in frames.indices.reversed()) {
        time[state] = begin + t * 20 + 10
        val token = tokens[state]
        if (token > 4 && frames[t][token] >= frames[t].max()) supported[state] = true
        state -= paths[t][state]
    }
    return text.indices.map { i ->
        val states = (first[i]..last[i] step 2).filter { tokens[it] > 4 }
        val opening = states.take(text[i].substringBefore('|').length)
        // Reject unsupported openings and paths pinned against the search-window edge.
        val hits = states.count { supported[it] }
        val onset = time[first[i]]
        if (states.size < 3 || hits < maxOf(2, (states.size + 6) / 7) || abs(onset - starts[i]) > 900) null
        else VocalCue(onset, opening.any { supported[it] } && hits >= maxOf(2, (states.size + 3) / 4))
    }
}
