package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.Episode
import io.github.xilinjia.krdb.ext.isManaged
import kotlinx.coroutines.*

/** Bounded mutations; file operations and synchronization belong in afterBatch, outside the writer. */
suspend fun updateEpisodeBatches(items: List<Episode>, mutate: (Episode) -> Unit,
    afterBatch: suspend (List<Episode>) -> Unit = {}) = withContext(Dispatchers.IO) {
    for (offset in items.indices step 250) {
        ensureActive()
        val batch = items.subList(offset, minOf(items.size, offset + 250))
        val updatedIds = realm.write {
            val existing = query(Episode::class, "id IN $0", batch.map { it.id }).find().associateBy { it.id }
            batch.mapNotNull { original ->
                val item = existing[original.id] ?: if (!original.isManaged()) copyToRealm(original) else null
                item?.also(mutate)?.id
            }
        }
        ensureActive()
        val updated = realm.query(Episode::class, "id IN $0", updatedIds).find().associateBy { it.id }
        afterBatch(updatedIds.mapNotNull(updated::get))
    }
}
