package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.R
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.LibraryFolder
import ac.mdiq.podcini.storage.model.LibraryLocation
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.utils.localizedString
import io.github.xilinjia.krdb.Realm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal suspend fun folderPlaylist(rootId: String, documentId: String = rootId): PlayQueue = realm.write {
    val root = query(LibraryFolder::class, "id == $0 AND connected == true", rootId).first().find()
    requireNotNull(root) { localizedString(R.string.folders_unavailable) }
    val existing = query(PlayQueue::class, "folderRootId == $0 AND folderDocumentId == $1", rootId, documentId).first().find()
    existing ?: run {
        val folderName = if (rootId == documentId) root.name else {
            val location = query(LibraryLocation::class,
                "folderId == $0 AND documentId == $1 AND directory == true AND available == true", rootId, documentId).first().find()
            requireNotNull(location) { localizedString(R.string.folders_unavailable) }
            location.name
        }
        copyToRealm(PlayQueue().apply {
            id = getEntityId()
            name = folderName.ifBlank { localizedString(R.string.folders_title) }
            smart = true
            folderRootId = rootId
            folderDocumentId = documentId
            sortOrder = EpisodeSortOrder.EPISODE_TITLE_ASC
        })
    }
}

internal fun folderEpisodeIds(database: Realm, rootId: String, documentId: String): Set<Long> {
    val locations = database.query(LibraryLocation::class, "folderId == $0 AND available == true", rootId).find()
    val children = locations.groupBy { it.parentId }
    val visited = mutableSetOf<String>()
    val ids = mutableSetOf<Long>()
    val pending = ArrayDeque<String>()
    pending.add(documentId)
    while (pending.isNotEmpty()) {
        val parent = pending.removeFirst()
        if (!visited.add(parent)) continue
        for (child in children[parent].orEmpty()) {
            if (child.directory) pending.add(child.documentId)
            else if (child.episodeId != 0L) ids.add(child.episodeId)
        }
    }
    return ids
}

// A scan commits availability and scannedAt together. Recompute once per scan, including after reconnects.
internal fun folderEpisodeIdsFlow(database: Realm, rootId: String, documentId: String) =
    database.query(LibraryFolder::class, "id == $0 AND connected == true", rootId).asFlow(listOf("scannedAt"))
        .map { change -> if (change.list.isEmpty()) emptySet() else folderEpisodeIds(database, rootId, documentId) }
        .distinctUntilChanged().flowOn(Dispatchers.Default)
