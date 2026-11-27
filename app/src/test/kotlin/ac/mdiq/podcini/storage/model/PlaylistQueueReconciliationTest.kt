package ac.mdiq.podcini.storage.model

import org.junit.Assert.*
import org.junit.Test

class PlaylistQueueReconciliationTest {
    private fun item(id: Long, episode: Long = id, origin: Long = 10) = PlaylistQueueItem(id, episode, origin, id * 10000)
    private fun reconcile(entries: List<PlaylistQueueItem>, source: List<Long>, previous: List<Long> = listOf(1, 2),
        excluded: Set<Long> = emptySet(), current: Long = 1, overridden: Boolean = false, saved: List<Long> = emptyList()) =
        reconcilePlaylistQueue(entries, 10, previous, source, excluded, current,
            entries.firstOrNull { it.id == current }?.position ?: 0, overridden, saved)

    @Test fun additionPreservesCurrentIdentityAndQueueOnlyDuplicate() {
        val entries = listOf(item(1), item(2), item(3, 2, -1))
        val result = reconcile(entries, listOf(1, 2, 4))
        assertEquals(listOf(1L, 2L, 2L, 4L), result.items.map { it.episodeId })
        assertEquals(listOf(1L, 2L, 3L, 0L), result.items.map { it.id })
    }

    @Test fun identicalEmissionDoesNotDuplicateNewItems() {
        val source = listOf(1L, 2L, 3L)
        val first = reconcile(listOf(item(1), item(2)), source)
        val installed = first.items.mapIndexed { i, it -> it.copy(id = i + 1L, position = (i + 1L) * 10000) }
        val again = reconcile(installed, source, source, first.excluded)
        assertEquals(installed, again.items)
    }

    @Test fun sourceRemovalPreservesTemporaryCopy() {
        val result = reconcile(listOf(item(1), item(2), item(3, 2, -1)), listOf(1))
        assertEquals(listOf(1L, 3L), result.items.map { it.id })
    }

    @Test fun currentRemovalWaitsForAdvanceAndDoesNotReappear() {
        val first = reconcile(listOf(item(1), item(2)), listOf(2))
        assertEquals(listOf(1L, 2L), first.items.map { it.id })
        val next = reconcile(first.items, listOf(2), listOf(2), first.excluded, current = 2)
        assertEquals(listOf(2L), next.items.map { it.id })
        assertEquals(listOf(2L), reconcile(next.items, listOf(1, 2), listOf(2), next.excluded, current = 2).items.map { it.id })
    }

    @Test fun sourceOrderChangesOnlyUpcomingSourceSlots() {
        val result = reconcile(listOf(item(1), item(2), item(3, 99, -1), item(4)), listOf(4, 1, 2), listOf(1, 2, 4))
        assertEquals(listOf(1L, 4L, 99L, 2L), result.items.map { it.episodeId })
    }

    @Test fun manualOrderWinsAndAdditionsAppend() {
        val result = reconcile(listOf(item(1), item(3, 99, -1), item(2)), listOf(2, 4, 1), overridden = true)
        assertEquals(listOf(1L, 99L, 2L, 4L), result.items.map { it.episodeId })
    }

    @Test fun excludedItemsAndSkippedStartNeverReturn() {
        val result = reconcile(listOf(item(2)), listOf(1, 2, 3, 4), previous = listOf(2), excluded = setOf(1, 3), current = 2)
        assertEquals(listOf(2L, 4L), result.items.map { it.episodeId })
    }

    @Test fun shufflePreservesActualOrderAndUpdatesUnderlyingOrder() {
        val entries = listOf(item(1), item(3).copy(position = 20000), item(2).copy(position = 30000))
        val result = reconcile(entries, listOf(1, 2, 3, 4), listOf(1, 2, 3), current = 3, saved = listOf(1, 2, 3))
        assertEquals(listOf(1L, 3L, 2L, 4L), result.items.map { it.episodeId })
        assertEquals(listOf(1L, 3L, 2L, 4L), result.unshuffled.map { it.episodeId })
        assertTrue(result.excluded.containsAll(listOf(1L, 3L)))
    }

    @Test fun stoppedCursorAllowsDeferredRemovalAndNewItemsWithoutReplay() {
        val result = reconcilePlaylistQueue(listOf(item(1)), 10, listOf(1), listOf(2), emptySet(), 0, 10000, false, emptyList())
        assertEquals(listOf(2L), result.items.map { it.episodeId })
        assertEquals(setOf(1L), result.excluded)
    }

    @Test fun retainedHistoryRemainsAvailableForExplicitRepeat() {
        val entries = listOf(item(1), item(2))
        val result = reconcile(entries, listOf(1, 2), current = 2)
        assertEquals(entries, result.items)
        assertEquals(setOf(1L, 2L), result.excluded)
    }
}
