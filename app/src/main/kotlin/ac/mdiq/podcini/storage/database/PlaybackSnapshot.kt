package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.library.episodeIdAt
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.*
import io.github.xilinjia.krdb.Realm
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** An immutable visible order. It contains no Realm objects or live query references. */
class PlaybackSnapshot private constructor(val ids: PersistentList<Long>) {
    companion object {
        suspend fun fromIds(ids: Iterable<Long>): PlaybackSnapshot = withContext(Dispatchers.Default) {
            val ordered = ArrayList<Long>()
            ids.forEachIndexed { i, id -> if (i % 250 == 0) currentCoroutineContext().ensureActive(); ordered.add(id) }
            PlaybackSnapshot(ordered.toPersistentList())
        }
    }
}

/** Compatibility at screen boundaries; only remote preview records need importing. */
suspend fun capturePlaybackSnapshot(items: List<Episode>, database: Realm = realm): PlaybackSnapshot = withContext(Dispatchers.Default) {
    if (items is ac.mdiq.podcini.storage.library.OrderedEpisodes || items is ac.mdiq.podcini.storage.library.NativeEpisodeSnapshot) {
        return@withContext PlaybackSnapshot.fromIds(object : Iterable<Long> {
            override fun iterator() = items.indices.asSequence().map { items.episodeIdAt(it) }.iterator()
        })
    }
    val ids = ArrayList<Long>(items.size)
    for (start in items.indices step 250) {
        currentCoroutineContext().ensureActive()
        val batch = items.subList(start, minOf(items.size, start + 250))
        val batchIds = batch.map { it.id }
        ids.addAll(batchIds)
        val existing = database.query(Episode::class, "id IN $0", batchIds).find().map { it.id }.toSet()
        if (batchIds.any { it !in existing }) database.write {
            batch.forEach { item ->
                if (item.id !in existing && query(Episode::class, "id == $0", item.id).first().find() == null) copyToRealm(item)
            }
        }
    }
    PlaybackSnapshot.fromIds(ids)
}

internal data class ListeningRestore(val origins: List<Long>, val name: String, val currentId: Long, val position: Int,
    val repeat: Boolean, val continuous: Boolean, val expectedUpdated: Long, val entryIndex: Int = -1,
    val linkedPlaylistId: Long = -1L, val sourceIds: List<Long> = emptyList(), val excludedIds: Set<Long> = emptySet(),
    val orderOverridden: Boolean = false, val unshuffledIndices: List<Int> = emptyList())

internal val listeningSessionMutex = Mutex()
internal const val STAGED_QUEUE_BOUNDARY = -4_000_000_000_000_000_000L

/** Staging is invisible to playback. The last transaction swaps entries and undo metadata together. */
internal suspend fun installPlaybackSnapshot(database: Realm, snapshot: PlaybackSnapshot, startId: Long,
    origin: String, playlistId: Long, continuous: Boolean,
    restore: ListeningRestore? = null,
    chooseSave: (suspend (String) -> QueueSaveChoice)? = null,
    currentPlayback: suspend () -> Pair<Long, Int> = { -1L to 0 },
): Boolean = withContext(Dispatchers.IO) {
    listeningSessionMutex.withLock {
        val start = snapshot.ids.indexOf(startId)
        if (start < 0) return@withLock false
        // Also protect private/restored databases that were opened outside the application initializer.
        getEntityId(database.query(QueueEntry::class).max("id", Long::class).find() ?: 0L)
        val oldSession = database.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()
        val oldOrder = database.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find()
        val linked = oldSession?.linkedPlaylistId ?: -1L
        val hasUnsavedOrder = linked == -1L || oldSession?.playlistOrderOverridden == true ||
            oldSession?.playlistExcludedIds?.isNotEmpty() == true || oldOrder.any { it.originPlaylistId != linked } ||
            database.query(PlayQueue::class, "id == $0", linked).first().find() == null
        val needsChoice = chooseSave != null && oldOrder.isNotEmpty() && hasUnsavedOrder &&
            (playlistId != linked || oldOrder.map { it.episodeId } != snapshot.ids)
        val choice = if (needsChoice) chooseSave.invoke(oldSession?.originName.orEmpty()) else null
        val stagingId = Long.MIN_VALUE + getEntityId()
        try {
            for (offset in snapshot.ids.indices step 250) {
                currentCoroutineContext().ensureActive()
                val batch = snapshot.ids.subList(offset, minOf(snapshot.ids.size, offset + 250))
                database.write {
                    val existing = query(Episode::class, "id IN $0", batch).find().map { it.id }.toSet()
                    batch.forEachIndexed { i, id -> if (id in existing) copyToRealm(QueueEntry().apply {
                        this.id = getEntityId(); queueId = stagingId; episodeId = id
                        position = (offset + i + 1L) * QUEUE_POSITION_DELTA
                        originPlaylistId = restore?.origins?.getOrNull(offset + i) ?: playlistId
                    }) }
                }
            }
            val (currentId, currentPosition) = currentPlayback()
            currentCoroutineContext().ensureActive()
            // Cancellation before this boundary retains the old queue. Once committing, finish atomically.
            withContext(NonCancellable) {
                database.write {
                    val session = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()
                        ?: error("Listening session is not initialized")
                    if (restore != null && (!session.undoAvailable || session.updated != restore.expectedUpdated)) return@write false
                    var cursor = -1L
                    while (true) {
                        val batch = query(QueueEntry::class, "queueId == $0 AND position > $1 SORT(position ASC)", stagingId, cursor).limit(250).find().toList()
                        if (batch.isEmpty()) break
                        cursor = batch.last().position
                        val existing = query(Episode::class, "id IN $0", batch.map { it.episodeId }).find().map { it.id }.toSet()
                        batch.filter { it.episodeId !in existing }.forEach { delete(it) }
                        if (existing.isNotEmpty()) break
                    }
                    if (query(Episode::class, "id == $0", startId).first().find() == null || query(QueueEntry::class, "queueId == $0 AND episodeId == $1", stagingId, startId).first().find() == null) return@write false
                    val entries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find()
                    session.previousEntryIndex = entries.indexOfFirst { it.id == session.currentEntryId }
                    session.previousIds.clear(); session.previousIds.addAll(entries.map { it.episodeId })
                    session.previousOrigins.clear(); session.previousOrigins.addAll(entries.map { it.originPlaylistId })
                    session.previousName = session.originName; session.previousCurrentId = currentId; session.previousPosition = currentPosition
                    session.previousRepeat = session.repeatQueue; session.previousContinuous = session.playInSequence
                    session.previousLinkedPlaylistId = session.linkedPlaylistId
                    session.previousPlaylistSourceIds.clear(); session.previousPlaylistSourceIds.addAll(session.playlistSourceIds)
                    session.previousPlaylistExcludedIds.clear(); session.previousPlaylistExcludedIds.addAll(session.playlistExcludedIds)
                    session.previousPlaylistOrderOverridden = session.playlistOrderOverridden
                    val oldIndices = entries.mapIndexed { index, entry -> entry.id to index }.toMap()
                    session.previousUnshuffledIndices.clear()
                    session.previousUnshuffledIndices.addAll(session.unshuffledEntryIds.mapNotNull { oldIndices[it] })
                    session.undoAvailable = entries.isNotEmpty()
                    if (choice?.name != null) {
                        val saved = copyToRealm(PlayQueue().apply {
                            id = getEntityId()
                            name = choice.name
                            removeWhenFinished = choice.temporary
                        })
                        entries.toList().forEach { entry ->
                            entry.queueId = saved.id
                            entry.originPlaylistId = saved.id
                        }
                    } else delete(entries)
                    // Items deleted during staging cannot become dangling queue entries.
                    while (true) {
                        val batch = query(QueueEntry::class, "queueId == $0", stagingId).limit(250).find().toList()
                        if (batch.isEmpty()) break
                        val existing = query(Episode::class, "id IN $0", batch.map { it.episodeId }).find().map { it.id }.toSet()
                        batch.forEach { if (it.episodeId in existing) it.queueId = LISTENING_QUEUE_ID else delete(it) }
                    }
                    val installed = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find()
                    val selected = restore?.let { state ->
                        installed.firstOrNull { it.position == (state.entryIndex + 1L) * QUEUE_POSITION_DELTA && it.episodeId == state.currentId }
                            ?: installed.firstOrNull { it.episodeId == state.currentId }
                    } ?: installed.firstOrNull { it.episodeId == startId } ?: installed.firstOrNull()
                    session.currentEntryId = selected?.id ?: 0L
                    session.currentEntryPosition = selected?.position ?: 0L
                    session.originName = restore?.name ?: origin; session.identity = "session"
                    session.playInSequence = restore?.continuous ?: continuous
                    session.repeatQueue = restore?.repeat ?: false
                    if (restore != null) {
                        query(Episode::class, "id == $0", restore.currentId).first().find()?.position = restore.position
                        session.undoAvailable = false
                    }
                    session.linkedPlaylistId = restore?.linkedPlaylistId ?: playlistId.takeIf {
                        it != LISTENING_QUEUE_ID && query(PlayQueue::class, "id == $0", it).first().find() != null
                    } ?: -1L
                    session.playlistSourceIds.clear()
                    session.playlistSourceIds.addAll(restore?.sourceIds ?: snapshot.ids.distinct())
                    session.playlistExcludedIds.clear()
                    session.playlistExcludedIds.addAll(restore?.excludedIds.orEmpty())
                    session.playlistOrderOverridden = restore?.orderOverridden ?: false
                    session.sessionGeneration = getEntityId()
                    session.unshuffledIds.clear(); session.unshuffledEntryIds.clear()
                    restore?.unshuffledIndices?.mapNotNull { installed.getOrNull(it)?.id }?.let { session.unshuffledEntryIds.addAll(it) }
                    session.update()
                    true
                }
            }
        } finally {
            withContext(NonCancellable) { database.write { delete(query(QueueEntry::class, "queueId == $0", stagingId).find()) } }
        }
    }
}
