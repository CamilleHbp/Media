package ac.mdiq.podcini.storage.database

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class QueueShuffleTest {
    @Test fun consecutiveShufflesFromRestoredQueueDifferEvenWithDuplicateTracks() {
        val entries = listOf(10L, 11L, 12L, 13L)
        val track: (Long) -> Long = { if (it == 11L) 10L else it }
        val random = Random(42)
        var previous = entries.map(track)
        val observed = mutableSetOf<List<Long>>()
        repeat(10_000) {
            val result = shuffledUpcoming(entries, previous, random, track)
            assertEquals(entries, result.sorted())
            val tracks = result.map(track)
            assertNotEquals(previous, tracks)
            observed.add(tracks)
            previous = tracks
        }
        assertEquals(12, observed.size)
    }

    @Test fun twoTracksAlternateAndIndistinguishableQueuesArePreserved() {
        val two = listOf(1L, 2L)
        assertEquals(two.reversed(), shuffledUpcoming(two, two) { it })
        assertEquals(two, shuffledUpcoming(two, two.reversed()) { it })
        for (size in 0..3) {
            val entries = (1L..size.toLong()).toList()
            assertEquals(entries, shuffledUpcoming(entries, List(size) { 1L }) { 1L })
        }
    }
}
