package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*
import kotlinx.collections.immutable.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*

internal data class ScopedLibraryCatalogue(val catalogue: LibraryCatalogue, val ids: PersistentSet<Long>,
    val feedIds: Set<Long>, val albumKeys: Set<String>, val creatorKeys: Set<String>, val tagCounts: Map<String, Int>)

/** Membership and counts change only for the aggregate delta, not for every item in the library. */
internal fun scopedLibraryCatalogue(filter: LibraryFilter, source: Flow<LibraryCatalogue> = libraryCatalogueFlow()): Flow<ScopedLibraryCatalogue> = flow {
    var initial = true
    var selected = persistentMapOf<Long, LibraryMedia>()
    var ids = persistentSetOf<Long>()
    var feeds = persistentMapOf<Long, Int>()
    var albums = persistentMapOf<String, Int>()
    var creators = persistentMapOf<String, Int>()
    var tags = persistentMapOf<String, Int>()
    fun <K> PersistentMap<K, Int>.adjust(key: K, delta: Int): PersistentMap<K, Int> {
        val value = (this[key] ?: 0) + delta
        return if (value == 0) remove(key) else put(key, value)
    }
    fun contribute(item: LibraryMedia, delta: Int) {
        feeds = feeds.adjust(item.feedId, delta)
        if (item.albumKey.isNotBlank()) albums = albums.adjust(item.albumKey, delta)
        item.creators.map(::libraryKey).toSet().forEach { creators = creators.adjust(it, delta) }
        (if (filter.descendants) item.tags.flatMap(::tagParents) else item.tags).map(::libraryKey).toSet().forEach { tags = tags.adjust(it, delta) }
    }
    source.collect { catalogue ->
        if (!catalogue.loaded || catalogue.failed) return@collect
        (if (initial || catalogue.reset) catalogue.facets.keys + ids else catalogue.changedIds).forEachIndexed { i, id ->
            if (i % 250 == 0) currentCoroutineContext().ensureActive()
            val old = selected[id]
            val next = catalogue.facets[id]?.takeIf(filter::matches)
            if (old != next) {
                if (old != null) contribute(old, -1)
                if (next != null) { contribute(next, 1); selected = selected.put(id, next); ids = ids.add(id) }
                else { selected = selected.remove(id); ids = ids.remove(id) }
            }
        }
        initial = false
        emit(ScopedLibraryCatalogue(catalogue, ids, feeds.keys, albums.keys, creators.keys, tags))
    }
}.flowOn(kotlinx.coroutines.Dispatchers.Default)
