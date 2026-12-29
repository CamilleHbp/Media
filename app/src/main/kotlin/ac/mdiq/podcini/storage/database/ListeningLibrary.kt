package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.library.folderEpisodeIdsFlow
import kotlinx.coroutines.flow.first
import ac.mdiq.podcini.storage.library.orderedFlow
import ac.mdiq.podcini.storage.utils.toUF
import ac.mdiq.podcini.R
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder
import ac.mdiq.podcini.storage.specs.EnqueueLocation
import ac.mdiq.podcini.storage.specs.EpisodeSortOrder.Companion.reorderWith
import ac.mdiq.podcini.storage.specs.MediaType
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.utils.localizedString
import io.github.xilinjia.krdb.MutableRealm
import io.github.xilinjia.krdb.Realm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.withContext

// Retain table names and IDs for imports/backups. Only this row is ever a playback session.
const val LISTENING_QUEUE_ID = VIRTUAL_QUEUE_ID
const val FAVOURITE_TRACKS_ID = -12L
// Reuse the former all-media Favourites ID so saved references survive the split.
const val FAVOURITE_PODCASTS_ID = -11L

val Episode.libraryKind: String
    get() = contentKind.ifBlank { if (feed?.audioTypeSetting == Feed.AudioType.MUSIC) "music" else if (mediaType == MediaType.VIDEO) "video" else if (feed?.isLocal == true) "audio" else "podcast" }

val Episode.libraryTags: Set<String>
    get() = tags.toSet() + feed?.tags.orEmpty()

val Episode.playableLocations: List<String>
    get() = (listOfNotNull(fileUrl, downloadUrl) + additionalLocations).filter { it.isNotBlank() }.distinct()

private val browseRuleCache = java.util.concurrent.ConcurrentHashMap<String, LibraryFilter>()
private fun matchesBrowseRule(encoded: String, item: Episode, completion: Int): Boolean {
    if (encoded.isBlank()) return true
    val rule = browseRuleCache[encoded] ?: decodeLibraryFilter(encoded)?.also {
        if (browseRuleCache.size > 128) browseRuleCache.clear()
        browseRuleCache[encoded] = it
    } ?: return false
    return rule.matches(item.browseMedia(completion))
}

fun PlayQueue.matches(item: Episode, completionPercent: Int): Boolean =
    matchesBrowseRule(ruleBrowseFilter, item, completionPercent) &&
    (ruleKind == "all" || item.libraryKind == ruleKind) &&
        (!ruleUnfinished || !item.isPlaybackFinished(completionPercent)) &&
        (!ruleFavourite || item.rating >= Rating.GOOD.code) &&
        (!ruleDownloaded || !item.fileUrl.isNullOrBlank()) &&
        (ruleFeedIds.isEmpty() || item.feedId in ruleFeedIds) &&
        (ruleTag.isBlank() || item.libraryTags.any { tagMatches(it, ruleTag, ruleTagDescendants) }) &&
        (ruleArtist.isBlank() || item.artist == ruleArtist) &&
        (ruleText.isBlank() || listOf(item.title.orEmpty(), item.artist, item.album).any { it.contains(ruleText, true) })

@OptIn(ExperimentalCoroutinesApi::class)
private fun PlayQueue.folderItems(database: Realm) = folderEpisodeIdsFlow(database, folderRootId, folderDocumentId)
    .flatMapLatest { ids -> database.query(Episode::class, "id IN $0", ids.toList()).orderedFlow(sortOrder, database = database) }

suspend fun playlistItems(playlist: PlayQueue): List<Episode> = kotlinx.coroutines.withContext(Dispatchers.Default) {
    if (playlist.folderRootId.isNotBlank()) playlist.folderItems(realm).first()
    else if (playlist.smart) ac.mdiq.podcini.storage.library.orderedEpisodes(realm.query(Episode::class).find(),
        playlist.sortOrder, decodeLibraryFilter(playlist.ruleBrowseFilter)?.scopeAlbum?.isNotBlank() == true) {
        playlist.matches(it, appPrefsFlow?.value?.completionPercent ?: 97)
    } else {
        val ids = realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", playlist.id).find().map { it.episodeId }
        val source = realm.query(Episode::class, "id IN $0", ids).find()
        val existing = source.map { it.id }.toSet()
        ac.mdiq.podcini.storage.library.OrderedEpisodes(source, ids.filter { it in existing }.toLongArray())
    }
}

internal fun PlayQueue.matchesLibraryMedia(item: LibraryMedia, browseRule: LibraryFilter?): Boolean =
    (browseRule?.matches(item) != false) &&
        (ruleKind == "all" || item.kind == ruleKind) &&
        (!ruleUnfinished || item.unfinished) && (!ruleFavourite || item.favourite) &&
        (!ruleDownloaded || item.downloaded) && (ruleFeedIds.isEmpty() || item.feedId in ruleFeedIds) &&
        (ruleTag.isBlank() || item.tags.any { tagMatches(it, ruleTag, ruleTagDescendants) }) &&
        (ruleArtist.isBlank() || item.artist == ruleArtist) &&
        (ruleText.isBlank() || listOf(item.title, item.artist, item.albumTitle).any { it.contains(ruleText, true) })

@OptIn(ExperimentalCoroutinesApi::class)
fun playlistItemsFlow(id: Long, database: Realm = realm, catalogue: kotlinx.coroutines.flow.Flow<LibraryCatalogue>? = null) = database.query(PlayQueue::class, "id == $0", id).asFlow().flatMapLatest { lists ->
    val playlist = lists.list.firstOrNull()
    val browseRule = playlist?.let { decodeLibraryFilter(it.ruleBrowseFilter) }
    var membership = kotlinx.collections.immutable.persistentSetOf<Long>()
    var membershipReady = false
    when {
        playlist == null -> flowOf(emptyList())
        playlist.folderRootId.isNotBlank() -> playlist.folderItems(database)
        playlist.smart -> (catalogue ?: libraryCatalogueFlow()).filter { it.loaded && !it.failed }.map { catalogue ->
            val candidates = if (membershipReady && !catalogue.reset) catalogue.changedIds else catalogue.facets.keys + membership
            for (id in candidates) {
                val item = catalogue.facets[id]
                val matches = item != null && playlist.matchesLibraryMedia(item, browseRule)
                membership = if (matches) membership.add(id) else membership.remove(id)
            }
            membershipReady = true
            membership
        }.distinctUntilChanged().flatMapLatest { ids ->
            database.query(Episode::class, "id IN $0", ids.toList()).orderedFlow(playlist.sortOrder,
                decodeLibraryFilter(playlist.ruleBrowseFilter)?.scopeAlbum?.isNotBlank() == true)
        }
        else -> database.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", id).asFlow()
            .map { entries -> entries.list.map { it.episodeId } }.distinctUntilChanged().flatMapLatest { ids ->
                if (ids.isEmpty()) flowOf(emptyList())
                else database.query(Episode::class, "id IN $0", ids).asFlow(ac.mdiq.podcini.storage.library.episodeObservationKeys(playlist.sortOrder)).map { media ->
                    val existing = media.list.map { it.id }.toSet()
                    ac.mdiq.podcini.storage.library.OrderedEpisodes(media.list, ids.filter { it in existing }.toLongArray())
                }
            }
    }
}.flowOn(Dispatchers.Default)

/** One atomic, repeatable migration. No files, media records, notes, or old connections are deleted. */
fun migrateListeningLibrary(database: Realm = realm) {
    database.writeBlocking {
        delete(query(QueueEntry::class, "queueId < $0", STAGED_QUEUE_BOUNDARY).find())
        val existingSession = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()
        if (query(PlayQueue::class, "id == $0", FAVOURITE_TRACKS_ID).first().find() == null) {
            copyToRealm(PlayQueue().apply {
                id = FAVOURITE_TRACKS_ID
                name = "Favourite tracks"
                smart = true
                ruleKind = "music"
                ruleFavourite = true
            })
        }
        val podcasts = query(PlayQueue::class, "id == $0", FAVOURITE_PODCASTS_ID).first().find()
            ?: copyToRealm(PlayQueue().apply { id = FAVOURITE_PODCASTS_ID })
        if (podcasts.libraryModelVersion == 0) {
            podcasts.apply {
                name = "Favourite podcasts"
                smart = true
                ruleKind = "podcast"
                ruleFavourite = true
                ruleDownloaded = false
                ruleUnfinished = false
                ruleText = ""
                ruleTag = ""
                ruleArtist = ""
                ruleFeedIds.clear()
                ruleBrowseFilter = ""
                libraryModelVersion = 1
            }
        }
        if (existingSession?.libraryModelVersion == 1) return@writeBlocking
        val queues = query(PlayQueue::class).find().toList()
        val currentId = query(CurrentState::class, "id == 0").first().find()?.curMediaId
        val originalEntries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().toList()
        originalEntries.forEach { it.originPlaylistId = -1L }
        val sourceQueue = queues.firstOrNull { q -> q.id != LISTENING_QUEUE_ID && query(QueueEntry::class, "queueId == $0 AND episodeId == $1", q.id, currentId ?: -1L).count().find() > 0 }
            ?: queues.firstOrNull { it.id == 0L }
        val session = existingSession ?: copyToRealm(PlayQueue().apply { id = LISTENING_QUEUE_ID })
        session.name = "Listening queue"
        session.libraryModelVersion = 1
        session.isLocked = false
        session.repeatQueue = false
        session.playInSequence = true
        session.autoSort = false
        if ((originalEntries.isEmpty() || (currentId != null && currentId > 0L && originalEntries.none { it.episodeId == currentId })) && sourceQueue != null) {
            val entries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", sourceQueue.id).find().map { it.episodeId }
            if (entries.isNotEmpty()) {
                delete(query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find())
                writeSessionEntries(entries, entries.map { sourceQueue.id })
                session.originName = sourceQueue.name
            }
        }
        queues.filter { it.id != LISTENING_QUEUE_ID }.forEach { q ->
            q.removeWhenFinished = true
            q.autoSort = false
            q.isLocked = false
            q.enqueueLocation = ac.mdiq.podcini.storage.specs.EnqueueLocation.BACK.code
            // Empty factory queues are scaffolding, not saved user content.
            if (q.id in 1L..4L && q.name == "Queue ${q.id}" && query(QueueEntry::class, "queueId == $0", q.id).count().find() == 0L &&
                query(Feed::class, "queueId == $0", q.id).count().find() == 0L) delete(q)
        }
        if (query(PlayQueue::class, "id == 0").first().find() == null) copyToRealm(PlayQueue().apply { id = 0; name = "Listen later"; removeWhenFinished = true })
        val volumes = query(Volume::class).find().associateBy { it.id }
        query(Feed::class).find().forEach { feed ->
            if (feed.queueId == LISTENING_QUEUE_ID) feed.queue = query(PlayQueue::class, "id == 0").first().find()
            val path = mutableListOf<String>()
            val visited = mutableSetOf<Long>()
            var volume = volumes[feed.volumeId]
            while (volume != null && volume.id >= 0 && visited.add(volume.id)) {
                if (volume.name.isNotBlank()) path.add(0, volume.name.replace('/', '-'))
                volume = volumes[volume.parentId]
            }
            if (path.isNotEmpty()) feed.tags.add(if (query(AppPrefs::class).first().find()?.tagPathsMigrated == true)
                TagPath(TagKind.CUSTOM, path).path else path.joinToString("/"))
            if (feed.id in 100L..1000L) {
                val playlist = copyToRealm(PlayQueue().apply {
                    id = getEntityId(); name = feed.title.orEmpty(); identity = "collection:${feed.id}"; tags.addAll(feed.tags)
                })
                val items = query(Episode::class, "feedId == $0", feed.id).find().toMutableList().apply { reorderWith(feed.episodeSortOrder) }
                items.forEachIndexed { i, item -> copyToRealm(QueueEntry().apply { id = getEntityId(); queueId = playlist.id; episodeId = item.id; position = (i + 1L) * QUEUE_POSITION_DELTA }) }
            }
        }
        query(AppPrefs::class).find().forEach { it.twoPlayers = false }
    }
}

internal fun MutableRealm.writeSessionEntries(ids: List<Long>, origins: List<Long> = emptyList()) {
    ids.forEachIndexed { index, itemId ->
        if (query(Episode::class, "id == $0", itemId).first().find() != null) copyToRealm(QueueEntry().apply {
            id = getEntityId(); queueId = LISTENING_QUEUE_ID; episodeId = itemId
            position = (index + 1L) * QUEUE_POSITION_DELTA; originPlaylistId = origins.getOrElse(index) { -1L }
        })
    }
}

/** Install visible order; a saved source playlist remains linked for subsequent edits. */
/** List rows use their displayed order. The listening queue already owns its order and duplicate entry IDs. */
internal suspend fun prepareListPlayback(
    items: List<Episode>,
    selected: Episode,
    origin: String? = null,
    playlist: PlayQueue? = null,
    appendWholeList: Boolean = false,
) {
    if (playlist?.id == LISTENING_QUEUE_ID) return
    val name = origin ?: playlist?.displayName ?: selected.feed?.title ?: localizedString(R.string.library_items)
    replaceListeningQueue(capturePlaybackSnapshot(items), selected.id, name, playlist?.id ?: -1L,
        appendWholeSnapshot = appendWholeList)
}

internal suspend fun prepareStandalonePlayback(item: Episode, single: Boolean = false) {
    if (single || !actQueueFlow.value.contains(item)) {
        replaceListeningQueue(capturePlaybackSnapshot(listOf(item)), item.id, item.title.orEmpty(), continuous = !single)
    }
}

suspend fun replaceListeningQueue(snapshot: PlaybackSnapshot, startId: Long, origin: String, playlistId: Long = -1L, continuous: Boolean = true,
    confirmSwitch: Boolean = true, appendWholeSnapshot: Boolean = false) {
    var replacing = false
    val beforeReplace: (suspend (PlayQueue) -> Boolean)? = if (!confirmSwitch) null else { session ->
        when (askBeforeQueueSwitch(session.originName)) {
            QueueSwitchChoice.REPLACE -> { replacing = true; true }
            QueueSwitchChoice.ADD -> {
                val ids = if (appendWholeSnapshot) snapshot.ids else listOf(startId)
                val episodes = ids.chunked(250).flatMap { batch ->
                    val existing = realm.query(Episode::class, "id IN $0", batch).find().associateBy { it.id }
                    batch.mapNotNull(existing::get)
                }
                if (episodes.isNotEmpty()) {
                    addToQueue(episodes, session, EnqueueLocation.BACK, expectedGeneration = session.sessionGeneration)
                    queueAppendNotices.tryEmit(Unit)
                }
                false
            }
        }
    }
    val installed = installPlaybackSnapshot(realm, snapshot, startId, origin, playlistId, continuous,
        beforeReplace = beforeReplace) {
        // Player APIs require main; queue construction and persistence do not.
        withContext(Dispatchers.Main.immediate) {
            val player = theatres[0].mPlayerFlow.value
            (player?.curMediaFlow?.value?.id ?: -1L) to (player?.getPosition()?.coerceAtLeast(0) ?: 0)
        }
    }
    if (!installed) throw kotlinx.coroutines.CancellationException("Playback replacement did not run")
    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
        curIndexInActQueue = -1
        refreshListeningQueue()
        val queue = actQueueFlow.value
        if (replacing && queue.undoAvailable) queueSwitchNotices.tryEmit(queue.sessionGeneration)
    }
}


fun refreshListeningQueue() { realm.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()?.let { actQueueFlow.value = it } }

internal val queueAppendNotices = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
internal val queueSwitchNotices = kotlinx.coroutines.flow.MutableSharedFlow<Long>(extraBufferCapacity = 1)

suspend fun undoListeningQueue(expectedGeneration: Long? = null): Episode? = withContext(Dispatchers.IO) {
    val session = realm.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find() ?: return@withContext null
    if (!session.undoAvailable || (expectedGeneration != null && expectedGeneration != session.sessionGeneration)) return@withContext null
    val snapshot = PlaybackSnapshot.fromIds(session.previousIds)
    val first = snapshot.ids.firstOrNull() ?: return@withContext null
    val restoreId = session.previousCurrentId.takeIf { it in snapshot.ids } ?: first
    val restore = ListeningRestore(session.previousOrigins.toList(), session.previousName, session.previousCurrentId,
        session.previousPosition, session.previousRepeat, session.previousContinuous, session.updated, session.previousEntryIndex,
        session.previousLinkedPlaylistId, session.previousPlaylistSourceIds.toList(), session.previousPlaylistExcludedIds.toSet(),
        session.previousPlaylistOrderOverridden, session.previousUnshuffledIndices.toList())
    if (!installPlaybackSnapshot(realm, snapshot, first, restore.name, -1L, restore.continuous, restore)) return@withContext null
    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) { refreshListeningQueue() }
    episodeById(restoreId)
}

internal suspend fun saveListeningPlaylist(name: String, temporary: Boolean, expectedGeneration: Long): PlayQueue = realm.write {
    val session = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()
    check(session != null && session.sessionGeneration == expectedGeneration)
    val entries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().toList()
    check(entries.isNotEmpty())
    val playlist = copyToRealm(PlayQueue().apply {
        id = getEntityId()
        this.name = name
        removeWhenFinished = temporary
    })
    val link = session.linkedPlaylistId == -1L
    entries.forEach { source ->
        copyToRealm(QueueEntry().apply {
            id = getEntityId()
            queueId = playlist.id
            episodeId = source.episodeId
            position = source.position
            originPlaylistId = playlist.id
        })
        if (link) source.originPlaylistId = playlist.id
    }
    if (link) {
        session.linkedPlaylistId = playlist.id
        session.originName = name
        session.playlistSourceIds.clear()
        session.playlistSourceIds.addAll(entries.map { it.episodeId }.distinct())
        session.playlistExcludedIds.clear()
        session.playlistOrderOverridden = false
        session.update()
    }
    playlist
}

suspend fun createPlaylist(name: String, items: List<Episode> = emptyList(), rules: PlayQueue? = null): PlayQueue {
    val playlist = upsert(PlayQueue().apply {
        id = getEntityId(); this.name = name.trim()
        rules?.let { smart = true; ruleKind = it.ruleKind; ruleUnfinished = it.ruleUnfinished; ruleFavourite = it.ruleFavourite
            ruleDownloaded = it.ruleDownloaded; ruleTag = it.ruleTag; ruleTagDescendants = it.ruleTagDescendants
            ruleText = it.ruleText; ruleBrowseFilter = it.ruleBrowseFilter; ruleArtist = it.ruleArtist; ruleFeedIds.addAll(it.ruleFeedIds); sortOrder = it.sortOrder }
    }) {}
    if (!playlist.smart) addToQueue(items, playlist)
    return playlist
}

suspend fun completePlaylistItem(itemId: Long, originPlaylistId: Long, database: Realm = realm) {
    if (originPlaylistId == -1L || originPlaylistId == LISTENING_QUEUE_ID) return
    database.write {
        val playlist = query(PlayQueue::class, "id == $0", originPlaylistId).first().find() ?: return@write
        if (!playlist.smart && playlist.removeWhenFinished) {
            delete(query(QueueEntry::class, "queueId == $0 AND episodeId == $1", playlist.id, itemId).find())
            playlist.update()
        }
    }
}

suspend fun shuffleListeningQueue() {
    val current = theatres[0].mPlayerFlow.value?.currentQueueEntryId?.value
    realm.write {
        val session = query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find() ?: return@write
        val entries = query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find()
        val map = entries.associateBy { it.id }
        val ids = entries.map { it.id }
        val order = if (session.unshuffledEntryIds.isEmpty()) {
            session.unshuffledEntryIds.addAll(ids)
            val split = (ids.indexOf(current) + 1).coerceAtLeast(0)
            val tracks = ids.map { map.getValue(it).episodeId }
            val previous = session.lastShuffleEpisodeIds.toList().ifEmpty { tracks }
            val prefix = tracks.take(split)
            val forbiddenTail = if (previous.size == tracks.size && previous.take(split) == prefix) previous.drop(split) else emptyList()
            val tail = shuffledUpcoming(ids.drop(split), forbiddenTail) { map.getValue(it).episodeId }
            session.lastShuffleEpisodeIds.clear()
            session.lastShuffleEpisodeIds.addAll(prefix + tail.map { map.getValue(it).episodeId })
            ids.take(split) + tail
        } else {
            val saved = session.unshuffledEntryIds.toList(); session.unshuffledEntryIds.clear()
            val prefix = ids.take((ids.indexOf(current) + 1).coerceAtLeast(0))
            val past = prefix.toSet()
            prefix + saved.filter { it in ids && it !in past } + ids.filter { it !in saved && it !in past }
        }
        order.forEachIndexed { i, id -> map[id]?.position = (i + 1L) * QUEUE_POSITION_DELTA }
        map[session.currentEntryId]?.let { session.currentEntryPosition = it.position }
        session.update()
    }
    refreshListeningQueue()
}

/** File permissions can be revoked and downloaded files can be removed outside the app. */
val Episode.availableLocalLocation: String?
    get() = playableLocations.firstOrNull { !it.startsWith("http://") && !it.startsWith("https://") && runCatching {
        val uri = android.net.Uri.parse(it)
        if (uri.scheme == "content") ac.mdiq.podcini.PodciniApp.getAppContext().contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        else java.io.File(if (uri.scheme == "file") uri.path.orEmpty() else it).isFile
    }.getOrDefault(false) }

val Episode.availableRemoteLocation: String?
    get() = playableLocations.firstOrNull { it.startsWith("https://") || it.startsWith("http://") }
