package ac.mdiq.podcini.storage.database

import kotlin.random.Random

internal fun shuffledUpcoming(
    entries: List<Long>,
    previousTracks: List<Long>,
    random: Random = Random.Default,
    trackId: (Long) -> Long
): List<Long> {
    if (entries.size < 2) return entries
    val firstTrack = trackId(entries.first())
    if (entries.all { trackId(it) == firstTrack }) return entries

    val result = entries.toMutableList()
    do {
        result.shuffle(random)
    } while (result.size == previousTracks.size && result.indices.all { trackId(result[it]) == previousTracks[it] })
    return result
}
