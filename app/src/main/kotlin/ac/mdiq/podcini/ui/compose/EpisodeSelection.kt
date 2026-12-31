package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.library.episodeIdAt
import androidx.compose.runtime.*
import kotlinx.coroutines.ensureActive

/** Selection owns a frozen query range plus ID exceptions, never a copied episode collection. */
internal class EpisodeSelection : AbstractList<Episode>() {
    var revision by mutableIntStateOf(0)
        private set
    private var snapshot: List<Episode> = emptyList()
    private var range = IntRange.EMPTY
    private val included = linkedMapOf<Long, Pair<List<Episode>, Int>>()
    private val excluded = hashSetOf<Long>()
    private var rangeIds: Set<Long>? = null
    private val rangeSize get() = if (range.isEmpty()) 0 else range.last - range.first + 1
    override val size: Int get() { revision; return rangeSize - excluded.size + included.size }
    suspend fun selectRange(items: List<Episode>, start: Int, end: Int) {
        val newRange = start.coerceAtLeast(0) until end.coerceAtMost(items.size)
        val ids = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            newRange.mapTo(linkedSetOf()) { index ->
                if (index % 250 == 0) kotlinx.coroutines.currentCoroutineContext().ensureActive()
                items.episodeIdAt(index)
            }
        }
        snapshot = items; range = newRange
        included.clear(); excluded.clear(); rangeIds = ids; revision++
    }
    fun frozen(): EpisodeSelection = EpisodeSelection().also {
        it.snapshot = snapshot; it.range = range; it.rangeIds = rangeIds
        it.included.putAll(included); it.excluded.addAll(excluded)
    }
    fun ids(): Sequence<Long> = sequence { for (id in rangeIds.orEmpty()) if (id !in excluded) yield(id); yieldAll(included.keys) }
    fun clear() { snapshot = emptyList(); range = IntRange.EMPTY; included.clear(); excluded.clear(); rangeIds = null; revision++ }
    fun containsId(id: Long): Boolean {
        revision
        if (id in excluded) return false
        if (id in included) return true
        // Built once on the background selection action for range membership.
        return rangeIds?.contains(id) ?: range.any { snapshot.episodeIdAt(it) == id }
    }
    fun add(item: Episode, source: List<Episode>, index: Int) { if (excluded.remove(item.id)) revision++ else if (!containsId(item.id)) { included[item.id] = source to index; revision++ } }
    fun deselect(id: Long) { if (included.remove(id) == null) excluded.add(id); revision++ }
    override fun iterator(): Iterator<Episode> = sequence {
        for (i in range) if (snapshot.episodeIdAt(i) !in excluded) yield(snapshot[i])
        for ((source, index) in included.values) yield(source[index])
    }.iterator()
    override fun get(index: Int): Episode {
        if (excluded.isEmpty() && index < rangeSize) return snapshot[range.first + index]
        return iterator().asSequence().drop(index).first()
    }
}
