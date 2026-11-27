package ac.mdiq.podcini.storage.model

/** Detached values only: reconciliation never touches a player or a database. */
internal data class PlaylistQueueItem(val id: Long, val episodeId: Long, val origin: Long, val position: Long)
internal data class PlaylistQueueChange(
    val items: List<PlaylistQueueItem>,
    val unshuffled: List<PlaylistQueueItem>,
    val excluded: Set<Long>,
)

internal fun reconcilePlaylistQueue(
    entries: List<PlaylistQueueItem>, playlistId: Long, previousSource: List<Long>, source: List<Long>,
    excluded: Set<Long>, currentEntryId: Long, currentPosition: Long,
    orderOverridden: Boolean, unshuffledIds: List<Long>,
): PlaylistQueueChange {
    val currentIndex = entries.indexOfFirst { it.id == currentEntryId }
    val prefix = if (currentIndex >= 0) entries.take(currentIndex + 1) else entries.takeWhile { it.position <= currentPosition }
    val protectedIds = prefix.map { it.id }.toSet()
    val exclusions = excluded + prefix.filter { it.origin == playlistId }.map { it.episodeId }
    val desired = source.toSet()
    val previous = previousSource.toSet()
    val survivors = entries.filter { it.origin != playlistId || it.episodeId in desired || it.id == currentEntryId }
    val represented = survivors.filter { it.origin == playlistId }.map { it.episodeId }.toSet()
    val additions = source.distinct().filter { it !in previous && it !in exclusions && it !in represented }
        .map { PlaylistQueueItem(0, it, playlistId, 0) }

    fun arrange(base: List<PlaylistQueueItem>): List<PlaylistQueueItem> {
        val fixed = survivors.filter { it.id in protectedIds }
        val upcoming = base.filter { it.id !in protectedIds } + additions
        if (orderOverridden) return fixed + upcoming
        val ranks = source.withIndex().associate { it.value to it.index }
        val sourceItems = upcoming.filter { it.origin == playlistId }.sortedBy { ranks[it.episodeId] ?: Int.MAX_VALUE }.iterator()
        // Queue-only items retain their slots; only source entries are sorted.
        return fixed + upcoming.map { if (it.origin == playlistId) sourceItems.next() else it }
    }

    if (unshuffledIds.isEmpty()) return PlaylistQueueChange(arrange(survivors), emptyList(), exclusions)
    val byId = survivors.associateBy { it.id }
    val saved = unshuffledIds.toSet()
    val underlying = unshuffledIds.mapNotNull { byId[it] } + survivors.filter { it.id !in saved }
    return PlaylistQueueChange(survivors + additions, arrange(underlying), exclusions)
}
