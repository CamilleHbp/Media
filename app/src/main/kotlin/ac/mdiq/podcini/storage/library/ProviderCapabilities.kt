package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.storage.model.Episode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Provider discovery is shared across row lifetimes and invalidated when the installed clients change. */
object ProviderCapabilities {
    private val cache = object : LinkedHashMap<String, Boolean>(512, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 512
    }
    suspend fun downloadable(row: EpisodeRow, resolve: () -> Episode): Boolean = withContext(Dispatchers.IO) {
        val key = "${ac.mdiq.podcini.sourcing.sourceClients.hashCode()}:${row.providerType}:${row.downloadUrl}"
        synchronized(cache) { cache[key] } ?: ac.mdiq.podcini.storage.database.isMediaDownloadable(resolve()).also {
            synchronized(cache) { cache[key] = it }
        }
    }
}
