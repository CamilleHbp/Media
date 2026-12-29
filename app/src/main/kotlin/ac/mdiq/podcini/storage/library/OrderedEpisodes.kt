package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.*
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.compareToNatural
import io.github.xilinjia.krdb.query.RealmResults
import kotlinx.coroutines.*

/** Frozen query membership/order, with at most 300 resolved entities for legacy action adapters. */
class OrderedEpisodes internal constructor(internal val source: RealmResults<Episode>, private val order: LongArray) : FrozenEpisodeSnapshot() {
    private val cache = object : LinkedHashMap<Long, Episode>(300, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Episode>?) = size > 300
    }
    override val size get() = order.size
    fun idAt(index: Int): Long = order[index]
    internal fun withSource(source: RealmResults<Episode>) = OrderedEpisodes(source, order)
    internal val orderingIdentity: Any get() = order
    val retainedEntities: Int get() = synchronized(cache) { cache.size }
    override fun get(index: Int): Episode = synchronized(cache) {
        cache[order[index]] ?: run {
            val start = index / 50 * 50
            val ids = (start until minOf(start + 50, size)).map { order[it] }
            source.query("id IN $0", ids).find().forEach { cache[it.id] = it }
            checkNotNull(cache[order[index]]) { "Frozen episode snapshot lost an ID" }
        }
    }
}
fun List<Episode>.episodeIdAt(index: Int): Long = if (this is OrderedEpisodes) idAt(index) else this[index].id

private data class SortEntry(val id: Long, val feedId: Long?, val text: String = "", val number: Long = 0, val speed: Double = 0.0,
    val disc: Int = 0, val track: Int = 0)

private val accentMarks = Regex("\\p{M}+")

internal fun musicTitleKey(title: String): String =
    java.text.Normalizer.normalize(libraryKey(title), java.text.Normalizer.Form.NFD)
        .replace(accentMarks, "")
        .replace('ø', 'o').replace('ł', 'l').replace("œ", "oe").replace("æ", "ae")

/** Build only scalar sort keys; descriptions, transcripts and other entities never enter the index. */
suspend fun orderedEpisodes(source: RealmResults<Episode>, order: EpisodeSortOrder,
    albumOrder: Boolean = false, sources: Map<Long, Feed>? = null, music: Boolean = false, predicate: (Episode) -> Boolean = { true }): OrderedEpisodes = withContext(Dispatchers.Default) {
    val feeds = HashMap<Long, Feed?>()
    val now = System.currentTimeMillis()
    val entries = ArrayList<SortEntry>()
    android.os.Trace.beginSection("Podcini.orderIndex")
    try {
    source.forEachIndexed { i, e ->
        if (i % 250 == 0) ensureActive()
        if (predicate(e)) {
            val feed = if (order in setOf(FEED_TITLE_ASC, FEED_TITLE_DESC, FEED_SCORE_ASC, FEED_SCORE_DESC, FEED_SCORE_COUNT_ASC, FEED_SCORE_COUNT_DESC))
                e.feedId?.let { feeds.getOrPut(it) { sources?.get(it) ?: e.feed } } else null
            val text = when (order) {
                EPISODE_TITLE_ASC, EPISODE_TITLE_DESC -> if (music) musicTitleKey(e.title.orEmpty()) else e.title.orEmpty().lowercase()
                EPISODE_FILENAME_ASC, EPISODE_FILENAME_DESC -> e.link.orEmpty().lowercase()
                FEED_TITLE_ASC, FEED_TITLE_DESC -> feed?.title.orEmpty().lowercase()
                ARTIST_ASC, ARTIST_DESC -> e.artist.trim().lowercase()
                ALBUM_ASC, ALBUM_DESC -> e.album.trim().lowercase()
                else -> if (albumOrder) e.title.orEmpty() else ""
            }
            val number: Long = when (order) {
                DURATION_ASC, DURATION_DESC -> e.duration.toLong()
                VIEWS_ASC, VIEWS_DESC -> e.viewCount.toLong()
                LIKES_ASC, LIKES_DESC -> e.likeCount.toLong()
                PLAYED_DATE_ASC, PLAYED_DATE_DESC -> e.lastPlayedTime.toLong()
                COMPLETED_DATE_ASC, COMPLETED_DATE_DESC -> e.playbackCompletionTime.toLong()
                DOWNLOAD_DATE_ASC, DOWNLOAD_DATE_DESC -> e.downloadTime.toLong()
                COMMENT_DATE_ASC, COMMENT_DATE_DESC -> e.commentTime.toLong()
                SIZE_ASC, SIZE_DESC -> e.size.toLong()
                TRACK_NUMBER_ASC, TRACK_NUMBER_DESC -> e.trackNumber.toLong()
                FEED_SCORE_ASC, FEED_SCORE_DESC -> (feed?.score ?: -1000).toLong()
                FEED_SCORE_COUNT_ASC, FEED_SCORE_COUNT_DESC -> (feed?.scoreCount ?: 0).toLong()
                else -> e.pubDate.toLong()
            }
            entries.add(SortEntry(e.id, e.feedId, text, number, if (order == VIEWS_SPEED_ASC || order == VIEWS_SPEED_DESC) 60000.0 * e.viewCount / (now - e.pubDate) else 0.0, if (albumOrder) e.discNumber else 0, if (albumOrder) e.trackNumber else 0))
        }
    }
    when (order) {
        RANDOM, RANDOM1 -> entries.shuffle()
        SMART_SHUFFLE_ASC, SMART_SHUFFLE_DESC -> {
            val groups = entries.groupBy { it.feedId }.values.map { group -> group.sortedWith(
                if (order == SMART_SHUFFLE_ASC) compareBy<SortEntry> { it.number }.thenBy { it.id }
                else compareByDescending<SortEntry> { it.number }.thenBy { it.id }) }.sortedByDescending { it.size }
            val slots = java.util.LinkedList((entries.indices).toList())
            for (group in groups) {
                ensureActive()
                val spread = slots.size.toDouble() / (group.size + 1)
                val iterator = slots.iterator(); var skipped = 0; var placed = 0
                while (iterator.hasNext()) {
                    val slot = iterator.next(); skipped++
                    if (skipped >= spread * (placed + 1)) { entries[slot] = group[placed++]; iterator.remove(); if (placed == group.size) break }
                }
            }
        }
        else -> {
            val descending = order.name.endsWith("DESC")
            val natural = order in setOf(EPISODE_TITLE_ASC, EPISODE_TITLE_DESC, EPISODE_FILENAME_ASC, EPISODE_FILENAME_DESC, FEED_TITLE_ASC, FEED_TITLE_DESC, ARTIST_ASC, ARTIST_DESC, ALBUM_ASC, ALBUM_DESC)
            var comparisons = 0
            entries.sortWith { a, b ->
                if (++comparisons % 1024 == 0) coroutineContext.ensureActive()
                val result = if (albumOrder && (order == TRACK_NUMBER_ASC || order == TRACK_NUMBER_DESC))
                    compareValues(a.disc, b.disc).takeIf { it != 0 } ?: compareValues(a.track, b.track).takeIf { it != 0 } ?: a.text.compareTo(b.text)
                else if (natural) a.text.compareToNatural(b.text) else if (order == VIEWS_SPEED_ASC || order == VIEWS_SPEED_DESC) a.speed.compareTo(b.speed) else a.number.compareTo(b.number)
                (if (descending) -result else result).takeIf { it != 0 } ?: a.id.compareTo(b.id)
            }
        }
    }
    ac.mdiq.podcini.utils.performanceCounter("orderIndex.ids", entries.size.toLong())
    val ids = entries.map { it.id }.toLongArray()
    OrderedEpisodes(source, ids)
    } finally { android.os.Trace.endSection() }
}

/** Row-content observation does not include playback position; only the active order's history key is watched. */
fun episodeObservationKeys(order: EpisodeSortOrder) = listOf(
    EpisodeSortOrder.sortPairOf(order).first, "title", "fileUrl", "images.href", "playState", "rating",
    "trackNumber", "discNumber", "viewCount", "likeCount", "link", "feedId", "artist", "album", "albumArtist", "tags", "comment", "marks", "clips", "duration", "downloadUrl", "hasEmbeddedPicture", "contentKind", "mimeType", "feedType")
