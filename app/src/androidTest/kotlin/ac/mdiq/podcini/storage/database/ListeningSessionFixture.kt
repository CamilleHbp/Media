package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*
import io.github.xilinjia.krdb.MutableRealm

/** Small synchronous setup helper for existing persistence/UI fixtures. */
internal fun MutableRealm.snapshotListeningSession(chosenIds: List<Long>, origin: String, playlistId: Long, continuous: Boolean, currentId: Long, currentPosition: Int) {
        val session = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find() ?: return
        val entries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find()
        session.previousIds.clear(); session.previousIds.addAll(entries.map { it.episodeId })
        session.previousOrigins.clear(); session.previousOrigins.addAll(entries.map { it.originPlaylistId })
        session.previousName = session.originName
        session.previousCurrentId = currentId
        session.previousPosition = currentPosition
        session.previousRepeat = session.repeatQueue; session.previousContinuous = session.playInSequence
        session.undoAvailable = entries.isNotEmpty()
        delete(entries)
        writeSessionEntries(chosenIds, chosenIds.map { playlistId })
        session.originName = origin; session.identity = "session"; session.playInSequence = continuous
        session.repeatQueue = false; session.unshuffledIds.clear(); session.update()
    }
