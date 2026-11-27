package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.*
import io.github.xilinjia.krdb.Realm

/** Bulk inserts can advance the in-memory sequence beyond wall time. Resume above persisted IDs. */
internal fun seedEntityIds(database: Realm) {
    val highest = maxOf(
        database.query(Episode::class).max("id", Long::class).find() ?: 0L,
        database.query(Feed::class).max("id", Long::class).find() ?: 0L,
        database.query(PlayQueue::class).max("id", Long::class).find() ?: 0L,
        database.query(QueueEntry::class).max("id", Long::class).find() ?: 0L,
        database.query(Volume::class).max("id", Long::class).find() ?: 0L,
    )
    getEntityId(highest)
}
