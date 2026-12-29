package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.*
import io.github.xilinjia.krdb.notifications.UpdatedResults
import io.github.xilinjia.krdb.query.RealmQuery
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Row-content edits reuse the ordered ID index; obsolete index builds are cancelled. */
@OptIn(ExperimentalCoroutinesApi::class)
fun RealmQuery<Episode>.orderedFlow(order: EpisodeSortOrder, albumOrder: Boolean = false,
    database: io.github.xilinjia.krdb.Realm = ac.mdiq.podcini.storage.database.realm,
    observePosition: Boolean = false, music: Boolean = false, predicate: ((Episode) -> Boolean)? = null): Flow<List<Episode>> = flow {
    val keys = episodeObservationKeys(order) + if (observePosition) listOf("position") else emptyList()
    if (predicate == null && !albumOrder && order in databaseSorts) {
        val sort = EpisodeSortOrder.sortPairOf(order)
        emitAll(this@orderedFlow.sort(sort, "id" to io.github.xilinjia.krdb.query.Sort.ASCENDING).asFlow(keys)
            .map { NativeEpisodeSnapshot(it.list, sort.first, sort.second) })
        return@flow
    }
    if (order.name.startsWith("FEED_")) {
        emitAll(combine(asFlow(keys), database.query(ac.mdiq.podcini.storage.model.Feed::class)
            .asFlow(listOf("eigenTitle", "customTitle", "score", "scoreCount"))) { episodes, feeds -> episodes.list to feeds.list }
            .mapLatest { (episodes, feeds) -> orderedEpisodes(episodes, order, albumOrder, sources = feeds.associateBy { it.id }, music = music, predicate = predicate ?: { true }) })
        return@flow
    }
    var previous: OrderedEpisodes? = null
    emitAll(asFlow(keys).mapLatest { change ->
        val old = previous
        // If this build is cancelled, the next change must rebuild from its complete frozen snapshot.
        previous = null
        val sameOrder = old != null && change is UpdatedResults && change.insertions.isEmpty() && change.deletions.isEmpty() &&
            change.changes.all { i -> (predicate == null || predicate(old.source[i]) == predicate(change.list[i])) && old.source[i].id == change.list[i].id && orderKey(old.source[i], order, albumOrder) == orderKey(change.list[i], order, albumOrder) }
        val result = if (sameOrder) old!!.withSource(change.list) else orderedEpisodes(change.list, order, albumOrder, music = music, predicate = predicate ?: { true })
        previous = result
        result
    })
}.flowOn(Dispatchers.Default)

private fun orderKey(e: Episode, order: EpisodeSortOrder, album: Boolean): Any? = when {
    album && order == TRACK_NUMBER_ASC -> Triple(e.discNumber, e.trackNumber, e.title)
    else -> when (order) {
        EPISODE_TITLE_ASC, EPISODE_TITLE_DESC -> e.title
        EPISODE_FILENAME_ASC, EPISODE_FILENAME_DESC -> e.link
        DURATION_ASC, DURATION_DESC -> e.duration
        VIEWS_ASC, VIEWS_DESC -> e.viewCount
        LIKES_ASC, LIKES_DESC -> e.likeCount
        VIEWS_SPEED_ASC, VIEWS_SPEED_DESC -> e.pubDate to e.viewCount
        PLAYED_DATE_ASC, PLAYED_DATE_DESC -> e.lastPlayedTime
        COMPLETED_DATE_ASC, COMPLETED_DATE_DESC -> e.playbackCompletionTime
        DOWNLOAD_DATE_ASC, DOWNLOAD_DATE_DESC -> e.downloadTime
        COMMENT_DATE_ASC, COMMENT_DATE_DESC -> e.commentTime
        SIZE_ASC, SIZE_DESC -> e.size
        TRACK_NUMBER_ASC, TRACK_NUMBER_DESC -> e.trackNumber
        FEED_TITLE_ASC, FEED_TITLE_DESC -> e.feedId to e.feed?.title
        FEED_SCORE_ASC, FEED_SCORE_DESC -> e.feedId to e.feed?.score
        FEED_SCORE_COUNT_ASC, FEED_SCORE_COUNT_DESC -> e.feedId to e.feed?.scoreCount
        RANDOM, RANDOM1 -> e.id
        SMART_SHUFFLE_ASC, SMART_SHUFFLE_DESC -> e.feedId to e.pubDate
        else -> e.pubDate
    }
}
