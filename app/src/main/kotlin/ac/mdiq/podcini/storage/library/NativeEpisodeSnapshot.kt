package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.storage.model.Episode
import io.github.xilinjia.krdb.query.RealmResults
import io.github.xilinjia.krdb.query.Sort

/** A new frozen result is a new UI generation. Comparing records here reads every Realm field. */
abstract class FrozenEpisodeSnapshot : AbstractList<Episode>() {
    final override fun equals(other: Any?) = this === other
    final override fun hashCode() = System.identityHashCode(this)
}

/** A frozen database order. Pages seek by (sort value, ID), never by a copied result list. */
class NativeEpisodeSnapshot(val results: RealmResults<Episode>, private val field: String, private val direction: Sort) : FrozenEpisodeSnapshot() {
    override val size get() = results.size
    override fun get(index: Int) = results[index]
    fun page(start: Int, count: Int): List<Episode> {
        if (count == 0) return emptyList()
        val query = if (start == 0) results.query("TRUEPREDICATE") else {
            val anchor = results[start - 1]
            val value: Any = when (field) {
                "duration" -> anchor.duration
                "lastPlayedTime" -> anchor.lastPlayedTime
                "playbackCompletionTime" -> anchor.playbackCompletionTime
                "downloadTime" -> anchor.downloadTime
                "commentTime" -> anchor.commentTime
                "size" -> anchor.size
                "viewCount" -> anchor.viewCount
                "likeCount" -> anchor.likeCount
                "trackNumber" -> anchor.trackNumber
                "id" -> anchor.id
                else -> anchor.pubDate
            }
            val comparison = if (direction == Sort.ASCENDING) ">" else "<"
            results.query("($field $comparison $0) OR ($field == $0 AND id > $1)", value, anchor.id)
        }
        return query.sort(field to direction, "id" to Sort.ASCENDING).limit(count).find()
    }
}

data class EpisodeCursor(val offset: Int, val precedingId: Long?)
