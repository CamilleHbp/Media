package ac.mdiq.podcini.lyrics

import org.junit.Assert.*
import org.junit.Test

class TimingProposalTest {
    private val source = Lyrics("original", Recording("Song", "Artist"), List(8) { i ->
        val start = i * 3000 + 1000
        LyricLine("Line $i", start, words = listOf(LyricWord("Line $i", start + 50, start + 500)))
    })

    @Test fun constantOffsetPreservesWordTiming() {
        val shifted = source.lines.map { it.at(it.start!! + 850) }
        assertEquals(shifted, timingProposal(source, shifted, emptyList())?.lines)
        assertSame(source, timingProposal(source, source.lines, emptyList()))
    }

    @Test fun differingTimingsRequireACandidateSupportedAcrossTheSong() {
        val drift = source.lines.mapIndexed { i, line -> line.at(line.start!! + i * 500) }
        val alternate = source.copy(source = "alternate", lines = drift)
        assertSame(alternate, timingProposal(source, drift, listOf(alternate)))
        assertEquals(drift.take(4), timingProposal(source, drift, emptyList())!!.lines.take(4))
        val partial = timingProposal(source, drift.mapIndexed { i, line -> line.copy(needsReview = i >= 4) }, listOf(alternate))!!
        assertEquals(source.lines.drop(4), partial.lines.drop(4))
    }

    @Test fun localEvidenceMovesOnlyItsOwnOccurrenceAndKeepsWordOffsets() {
        val lines = source.lines.map { it.copy(text = "Repeated chorus") }
        val original = source.copy(lines = lines)
        val heard = lines.mapIndexed { i, line -> when (i) {
            1 -> line.at(line.start!! + 430)
            3 -> line.at(line.start!! + 620)
            5 -> line.at(line.start!! - 280)
            else -> line.copy(needsReview = true)
        } }
        val proposal = timingProposal(original, heard, emptyList())!!
        assertEquals(listOf(430, 620, -280), listOf(1, 3, 5).map { proposal.lines[it].start!! - lines[it].start!! })
        assertEquals(lines[2], proposal.lines[2])
        assertEquals(lines[3].words.single().start + 620, proposal.lines[3].words.single().start)
    }

    @Test fun anEstimatedOnsetCannotCrossAnInstrumentalBoundary() {
        val original = source.copy(lines = listOf(source.lines.first(), LyricLine("", 1300), source.lines[1]))
        val heard = listOf(original.lines[0].at(1500), original.lines[1], original.lines[2].copy(needsReview = true))
        assertNull(timingProposal(original, heard, emptyList()))
    }

    @Test fun acousticAlignmentRequiresAudibleLetters() {
        val frames = Array(80) { FloatArray(32) { -10f }.apply { this[0] = 4f } }
        assertNull(vocalOnsets(listOf("CAT"), listOf(500), 0, frames).single())
        for ((i, token) in listOf(19, 7, 6).withIndex()) frames[30 + i * 5][token] = 12f
        assertEquals(VocalCue(610, true), vocalOnsets(listOf("CAT"), listOf(500), 0, frames).single())
    }

    @Test fun resamplingPreservesOnsetTimeAndRejectsAliasedHighFrequencies() {
        val rate = 44100
        fun convert(signal: (Int) -> Float): List<Float> {
            val result = mutableListOf<Float>()
            val converter = AnalysisResampler(rate) { result += it }
            repeat(rate) { converter.push(signal(it)) }
            converter.finish()
            return result
        }
        val impulse = convert { if (it == rate / 2) 1f else 0f }
        assertEquals(16000, impulse.size)
        assertEquals(8000, impulse.indices.maxBy { impulse[it] })
        val high = convert { kotlin.math.sin(2 * Math.PI * 12000 * it / rate).toFloat() }
        assertTrue(high.subList(100, 15900).all { kotlin.math.abs(it) < 0.01 })
    }

    @Test fun confirmAWeakPassageOnsetAgainstTheIsolatedPhrase() {
        assertEquals(1200, refineVocalOnset(1000, VocalCue(1470, false), VocalCue(1200, true)))
        assertNull(refineVocalOnset(1000, VocalCue(1470, false), VocalCue(1200, false)))
        assertNull(refineVocalOnset(1000, VocalCue(1470, true), VocalCue(990, true)))
        assertNull(refineVocalOnset(1000, VocalCue(1600, true), null))
    }
}
