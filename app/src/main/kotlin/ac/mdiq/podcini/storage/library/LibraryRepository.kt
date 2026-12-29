package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.storage.database.LibraryCatalogue
import ac.mdiq.podcini.storage.database.LISTENING_QUEUE_ID
import ac.mdiq.podcini.storage.database.libraryCatalogueFlow
import ac.mdiq.podcini.storage.database.matchesLibraryMedia
import ac.mdiq.podcini.storage.model.LibraryFilter
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.model.decodeLibraryFilter
import kotlinx.coroutines.flow.filter
import ac.mdiq.podcini.storage.database.browseMedia
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.reorderWith
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.model.PlayQueue
import ac.mdiq.podcini.storage.model.displayName
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import io.github.xilinjia.krdb.Realm
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** Database predicates are internal; user search text must always be supplied as arguments. */
data class BrowseQuery(val predicate: String = "TRUEPREDICATE", val arguments: List<Any?> = emptyList())

@androidx.compose.runtime.Immutable
data class PodcastRow(val id: Long, val title: String, val author: String, val image: String?)

fun Feed.podcastRow() = PodcastRow(id, title.orEmpty(), author.orEmpty(), images.firstOrNull()?.href)

@androidx.compose.runtime.Immutable
data class PlaylistRow(val id: Long, val displayName: String, val smart: Boolean,
    val tags: kotlinx.collections.immutable.PersistentList<String>, val removeWhenFinished: Boolean)

private fun PlayQueue.browseRow() = PlaylistRow(id, displayName, smart, tags.toPersistentList(), removeWhenFinished)

internal fun PlayQueue.visibleIn(scope: LibraryFilter, members: List<Long>, catalogue: LibraryCatalogue): Boolean {
    val rule = decodeLibraryFilter(ruleBrowseFilter)
    val media = if (smart && folderRootId.isBlank()) catalogue.facets.values.asSequence().filter { matchesLibraryMedia(it, rule) }
        else members.asSequence().mapNotNull(catalogue.facets::get)
    var empty = true
    for (item in media) {
        empty = false
        if (scope.matches(item)) return true
    }
    // Empty lists created in a tab stay reachable there until their membership determines their scope.
    val defaultKind = ruleKind.takeUnless { it == "all" } ?: rule?.kind
    return empty && defaultKind == scope.kind
}

/** Rendering data deliberately excludes descriptions, transcripts and entity relationships. */
@androidx.compose.runtime.Immutable
data class EpisodeRow(
    val id: Long,
    val feedId: Long?,
    val title: String,
    val source: String,
    val image: String?,
    val duration: Int,
    val position: Int,
    val playedPosition: Int,
    val downloaded: Boolean,
    val lastPlayedTime: Long,
    val downloadUrl: String? = null, val fileUrl: String? = null, val local: Boolean = false,
    val providerType: String? = null, val playState: Int = 0, val rating: Int = 0,
    val comment: String = "", val hasMarks: Boolean = false, val hasClips: Boolean = false,
    val tags: kotlinx.collections.immutable.PersistentList<String> = kotlinx.collections.immutable.persistentListOf(),
    val music: Boolean = false,
) {
    fun finished(threshold: Int) = playState == ac.mdiq.podcini.storage.specs.EpisodeState.PLAYED.code ||
        ac.mdiq.podcini.storage.model.completionReached(position, duration, threshold)
    val playedPercentage: Int? get() = if (duration > 0) (maxOf(playedPosition, position).toLong() * 100 / duration).coerceIn(0, 100).toInt() else null
}

fun Episode.displayRow(source: Feed? = feed): EpisodeRow = EpisodeRow(id, feedId, title.orEmpty(),
    listOf(artist, album).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { source?.title ?: parentTitle.orEmpty() },
    when {
        images.firstOrNull()?.purpose == "music-thumbnail" -> images.first().href
        source?.useFeedImage() == true -> source.images.firstOrNull()?.href
        images.isNotEmpty() -> images.first().href
        source != null -> source.images.firstOrNull()?.href
        hasEmbeddedPicture == true -> fileUrl
        else -> null
    }, duration, position, playedPosition, downloaded, lastPlayedTime, downloadUrl, fileUrl, source?.isLocal == true,
    feedType?.takeIf { it.isNotBlank() } ?: source?.type?.takeIf { it.isNotBlank() }, playState, rating,
    comment.take(500), marks.isNotEmpty(), clips.isNotEmpty(), tags.toPersistentList(), contentKind == "music" || (contentKind.isBlank() && source?.audioTypeSetting == Feed.AudioType.MUSIC))


interface LibraryRepository {
    fun podcasts(): Flow<List<PodcastRow>>
    fun playlists(kind: String? = null): Flow<List<PlaylistRow>>
    fun rows(query: BrowseQuery): Flow<PagingData<EpisodeRow>>
    suspend fun orderedIds(query: BrowseQuery): List<Long>
    suspend fun episode(id: Long): Episode?
}

/** Each PagingSource owns one immutable Realm snapshot, so insertion cannot shift its pages. */
class RealmLibraryRepository(private val database: Realm) : LibraryRepository {
    /** Subscription browsing is available before any episode aggregate backfill finishes. */
    override fun podcasts(): Flow<List<PodcastRow>> = database.query(Feed::class, "isLocal == false AND audioType != $0", Feed.AudioType.MUSIC.code)
        .asFlow(listOf("eigenTitle", "customTitle", "author", "images.href", "isLocal"))
        .map { change -> change.list.map { it.podcastRow() }.sortedWith(
            compareBy<PodcastRow> { ac.mdiq.podcini.storage.model.libraryKey(it.title) }.thenBy { it.id }) }
        .distinctUntilChanged().flowOn(Dispatchers.Default)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun playlists(kind: String?): Flow<List<PlaylistRow>> {
        val lists = database.query(PlayQueue::class, "id != $0", LISTENING_QUEUE_ID)
        if (kind == null) return lists.asFlow(listOf("name", "smart", "tags", "removeWhenFinished"))
            .map { change -> change.list.map { it.browseRow() } }.distinctUntilChanged().flowOn(Dispatchers.Default)

        val entries = database.query(QueueEntry::class, "queueId >= 0 AND queueId != $0", LISTENING_QUEUE_ID)
            .asFlow(listOf("queueId", "episodeId"))
            .map { change -> change.list.groupBy({ it.queueId }, { it.episodeId }) }.distinctUntilChanged()
        val folders = lists.asFlow(listOf("folderRootId", "folderDocumentId")).map { change ->
            change.list.filter { it.folderRootId.isNotBlank() }.map { Triple(it.id, it.folderRootId, it.folderDocumentId) }
        }.distinctUntilChanged().flatMapLatest { sources ->
            if (sources.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyMap())
            else combine(sources.map { (id, root, document) ->
                folderEpisodeIdsFlow(database, root, document).map { id to it.toList() }
            }) { it.toMap() }
        }
        return combine(lists.asFlow(), entries, folders, libraryCatalogueFlow().filter { it.loaded }) { change, members, folderMembers, catalogue ->
            check(!catalogue.failed)
            val scope = LibraryFilter(kind = kind)
            change.list.mapNotNull { playlist ->
                if (playlist.visibleIn(scope, (folderMembers[playlist.id] ?: members[playlist.id]).orEmpty(), catalogue)) playlist.browseRow() else null
            }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun catalogueEpisodes(destination: ac.mdiq.podcini.storage.model.LibraryDestination): Flow<List<Episode>> =
        ac.mdiq.podcini.storage.database.scopedLibraryCatalogue(destination.query())
            .map { it.ids }.distinctUntilChanged().flatMapLatest { ids ->
                episodesForIds(destination, ids.toList())
            }

    /** Aggregate snapshots contain metadata only; entities are read only for the active item scope. */
    fun catalogueEpisodes(destination: ac.mdiq.podcini.storage.model.LibraryDestination,
        facets: Map<Long, ac.mdiq.podcini.storage.model.LibraryMedia>): Flow<List<Episode>> = kotlinx.coroutines.flow.flow {
        val ids = facets.values.asSequence().filter(destination.query()::matches).map { it.id }.toList()
        emitAll(episodesForIds(destination, ids))
    }.flowOn(Dispatchers.Default)

    private fun episodesForIds(destination: ac.mdiq.podcini.storage.model.LibraryDestination, ids: List<Long>): Flow<List<Episode>> = kotlinx.coroutines.flow.flow {
        val order = ac.mdiq.podcini.storage.specs.EpisodeSortOrder.fromCode(destination.sort)
        val sort = ac.mdiq.podcini.storage.specs.EpisodeSortOrder.sortPairOf(order)
        val query = database.query(Episode::class, "id IN $0", ids)
            .sort(sort, "id" to io.github.xilinjia.krdb.query.Sort.ASCENDING)
        // A progress write does not alter the order. Completion/membership comes from the facet index.
        val keys = episodeObservationKeys(order)
        if (order in databaseSorts && destination.album.isBlank())
            query.asFlow(keys).collect { emit(NativeEpisodeSnapshot(it.list, sort.first, sort.second)) }
        else emitAll(query.orderedFlow(order, destination.album.isNotBlank(), database, music = destination.browsesMusic))
    }.flowOn(Dispatchers.Default)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun rows(query: BrowseQuery): Flow<PagingData<EpisodeRow>> = database.query(
        Episode::class, query.predicate, *query.arguments.toTypedArray()
    ).sort("pubDate" to io.github.xilinjia.krdb.query.Sort.DESCENDING, "id" to io.github.xilinjia.krdb.query.Sort.ASCENDING).asFlow(episodeObservationKeys(ac.mdiq.podcini.storage.specs.EpisodeSortOrder.DATE_DESC)).flatMapLatest { change ->
        Pager(PagingConfig(pageSize = 50, initialLoadSize = 100, prefetchDistance = 25,
            maxSize = 300, enablePlaceholders = true)) {
            EpisodeSnapshotPagingSource(database, NativeEpisodeSnapshot(change.list, "pubDate", io.github.xilinjia.krdb.query.Sort.DESCENDING))
        }.flow
    }.flowOn(Dispatchers.Default)

    /** Scoped podcast reads do not depend on the global facet catalogue. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun podcastEpisodes(destination: ac.mdiq.podcini.storage.model.LibraryDestination, completion: Int): Flow<List<Episode>> {
        val order = ac.mdiq.podcini.storage.specs.EpisodeSortOrder.fromCode(destination.sort)
        val query = if (destination.podcastOnly) database.query(Episode::class, "feedId == $0 AND contentKind != $1", destination.feedId, "music")
            else database.query(Episode::class, "feedId == $0", destination.feedId)
        return database.query(Feed::class, "id == $0", destination.feedId)
            .asFlow(listOf("eigenTitle", "customTitle", "author", "tags", "audioType", "images.href", "useEpisodeImage"))
            .flatMapLatest { sourceChange ->
                val source = sourceChange.list.firstOrNull()
                query.orderedFlow(order, database = database, observePosition = destination.filter.unfinished,
                    predicate = if (!destination.filter.isActive) null else { item -> destination.query().matches(item.browseMedia(completion, source)) })
            }.flowOn(Dispatchers.Default)
    }

    override suspend fun orderedIds(query: BrowseQuery): List<Long> = withContext(Dispatchers.Default) {
        database.query(Episode::class, query.predicate, *query.arguments.toTypedArray()).find().map { it.id }
    }

    override suspend fun episode(id: Long): Episode? = withContext(Dispatchers.IO) {
        database.query(Episode::class, "id == $0", id).first().find()
    }
}

internal class EpisodeSnapshotPagingSource(
    private val database: Realm,
    private val snapshot: List<Episode>,
) : PagingSource<EpisodeCursor, EpisodeRow>() {
    override fun getRefreshKey(state: PagingState<EpisodeCursor, EpisodeRow>): EpisodeCursor? = state.anchorPosition?.coerceIn(0, snapshot.size)?.let(::cursor)
    private fun cursor(offset: Int) = EpisodeCursor(offset, if (offset > 0) snapshot.episodeIdAt(offset - 1) else null)

    override suspend fun load(params: LoadParams<EpisodeCursor>): LoadResult<EpisodeCursor, EpisodeRow> = withContext(Dispatchers.Default) {
        try {
            val boundary = (params.key?.offset ?: 0).coerceIn(0, snapshot.size)
            val start = if (params is LoadParams.Prepend) maxOf(0, boundary - params.loadSize) else boundary
            val end = if (params is LoadParams.Prepend) boundary
                else minOf(snapshot.size.toLong(), start.toLong() + params.loadSize).toInt()
            params.key?.let { require(it == cursor(boundary)) { "Page cursor belongs to a different snapshot" } }
            val window = if (snapshot is NativeEpisodeSnapshot) snapshot.page(start, end - start) else snapshot.subList(start, end)
            val sources = mutableMapOf<Long, Feed?>()
            val rows = ac.mdiq.podcini.utils.performanceTrace("rows.map") { window.map { item ->
                val source = item.feedId?.let { id -> sources.getOrPut(id) {
                    database.query(Feed::class, "id == $0", id).first().find()
                } }
                item.displayRow(source)
            } }
            ac.mdiq.podcini.utils.performanceCounter("rows.page", rows.size.toLong())
            LoadResult.Page(rows, if (start == 0) null else cursor(start),
                if (end == snapshot.size) null else cursor(end), itemsBefore = start, itemsAfter = snapshot.size - end)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LoadResult.Error(error)
        }
    }
}

internal val databaseSorts = ac.mdiq.podcini.storage.specs.EpisodeSortOrder.entries.filterTo(mutableSetOf()) {
    it !in setOf(ac.mdiq.podcini.storage.specs.EpisodeSortOrder.ARTIST_ASC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.ARTIST_DESC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.ALBUM_ASC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.ALBUM_DESC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.EPISODE_TITLE_ASC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.EPISODE_TITLE_DESC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.EPISODE_FILENAME_ASC,
        ac.mdiq.podcini.storage.specs.EpisodeSortOrder.EPISODE_FILENAME_DESC) &&
        !it.name.startsWith("FEED_") && !it.name.startsWith("RANDOM") && !it.name.startsWith("SMART_SHUFFLE") && !it.name.startsWith("VIEWS_SPEED")
}
