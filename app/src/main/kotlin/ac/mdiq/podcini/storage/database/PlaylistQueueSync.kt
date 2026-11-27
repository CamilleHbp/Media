package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.library.episodeIdAt
import ac.mdiq.podcini.storage.model.*
import io.github.xilinjia.krdb.Realm
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock

private var playlistSyncJob: Job? = null

internal fun startPlaylistQueueSync() {
    if (playlistSyncJob?.isActive == true) return
    playlistSyncJob = runOnIOScope { observePlaylistQueueSync(realm) }
}

internal fun stopPlaylistQueueSync() { playlistSyncJob?.cancel(); playlistSyncJob = null }

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun observePlaylistQueueSync(
    database: Realm,
    sourceItems: (Long) -> Flow<List<Episode>> = { playlistItemsFlow(it, database) },
) {
    val sessions = database.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).asFlow()
    sessions.map { it.list.firstOrNull()?.let { q -> q.linkedPlaylistId to q.sessionGeneration } }
        .distinctUntilChanged().collectLatest { link ->
            if (link == null || link.first == -1L) return@collectLatest
            val source = sourceItems(link.first).map { items -> items.indices.map { items.episodeIdAt(it) } }.distinctUntilChanged()
            val cursor = sessions.map { changes -> changes.list.firstOrNull()?.let {
                listOf(it.currentEntryId, it.currentEntryPosition, if (it.unshuffledEntryIds.isEmpty()) 0L else 1L,
                    if (it.playlistOrderOverridden) 1L else 0L)
            } }.distinctUntilChanged()
            combine(source, cursor) { ids, _ -> ids }.collect { ids ->
                reconcileLinkedPlaylist(database, link.first, link.second, ids)
            }
        }
}

/** Read the latest cursor and generation inside the same transaction as the delta. */
internal suspend fun reconcileLinkedPlaylist(database: Realm, playlistId: Long, generation: Long, sourceIds: List<Long>) {
    listeningSessionMutex.withLock {
        database.write {
            val session = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find() ?: return@write
            if (session.linkedPlaylistId != playlistId || session.sessionGeneration != generation) return@write
            if (query(PlayQueue::class, "id == $0", playlistId).first().find() == null) {
                session.linkedPlaylistId = -1L
                session.playlistSourceIds.clear(); session.playlistExcludedIds.clear()
                session.update()
                return@write
            }
            val entries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().toList()
            val original = entries.map { PlaylistQueueItem(it.id, it.episodeId, it.originPlaylistId, it.position) }
            val result = reconcilePlaylistQueue(original, playlistId, session.playlistSourceIds.toList(), sourceIds,
                session.playlistExcludedIds.toSet(), session.currentEntryId, session.currentEntryPosition,
                session.playlistOrderOverridden, session.unshuffledEntryIds.toList())
            val remaining = result.items.map { it.id }.toSet()
            val removed = entries.filter { it.id !in remaining }
            val existing = entries.associateBy { it.id }
            val additions = result.items.filter { it.id == 0L }
            val playableIds = if (additions.isEmpty()) emptySet() else
                query(Episode::class, "id IN $0", additions.map { it.episodeId }).find().map { it.id }.toSet()
            val added = additions.filter { it.episodeId in playableIds }.associate { item -> item.episodeId to copyToRealm(QueueEntry().apply {
                id = getEntityId(); queueId = LISTENING_QUEUE_ID; episodeId = item.episodeId; originPlaylistId = playlistId
            }) }
            val ordered = result.items.mapNotNull { if (it.id == 0L) added[it.episodeId] else existing[it.id] }
            val underlying = result.unshuffled.mapNotNull { if (it.id == 0L) added[it.episodeId]?.id else existing[it.id]?.id }
            val beforeCursor = original.filter { it.position <= session.currentEntryPosition }.map { it.id }.toSet()
            var changed = removed.isNotEmpty() || added.isNotEmpty()
            removed.forEach { delete(it) }
            ordered.forEachIndexed { index, entry ->
                val position = (index + 1L) * QUEUE_POSITION_DELTA
                if (entry.position != position) { entry.position = position; changed = true }
            }
            val cursorPosition = ordered.firstOrNull { it.id == session.currentEntryId }?.position
                ?: ordered.lastOrNull { it.id in beforeCursor }?.position ?: 0L
            if (session.currentEntryPosition != cursorPosition) { session.currentEntryPosition = cursorPosition; changed = true }
            if (session.playlistSourceIds != sourceIds) {
                session.playlistSourceIds.clear(); session.playlistSourceIds.addAll(sourceIds); changed = true
            }
            if (session.playlistExcludedIds.toSet() != result.excluded) {
                session.playlistExcludedIds.clear(); session.playlistExcludedIds.addAll(result.excluded); changed = true
            }
            if (session.unshuffledEntryIds != underlying) {
                session.unshuffledEntryIds.clear(); session.unshuffledEntryIds.addAll(underlying); changed = true
            }
            if (changed) session.update()
        }
    }
}
