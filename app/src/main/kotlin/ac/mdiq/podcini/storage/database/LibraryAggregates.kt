package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*
import io.github.xilinjia.krdb.Realm
import io.github.xilinjia.krdb.notifications.ResultsChange
import io.github.xilinjia.krdb.notifications.UpdatedResults
import kotlinx.collections.immutable.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*

/** Per-collector metadata index. Persistent maps let emitted snapshots share unchanged branches. */
internal class LibraryAggregateIndex(private val checkpointRoot: java.io.File? = null, private val databaseIdentity: String = "") {
    private val changedIds = linkedSetOf<Long>()
    private var creatorsDirty = true
    private var albumsDirty = true
    private var creatorRows = emptyList<LibraryCreator>()
    private var albumRows = emptyList<LibraryAlbum>()
    private var facets = persistentMapOf<Long, LibraryMedia>()
    private var tracks = persistentMapOf<Long, Track>()
    private val creators = mutableMapOf<String, Creator>()
    private var albums = persistentMapOf<String, LibraryAlbum>()
    private val albumTracks = mutableMapOf<String, PersistentMap<Long, Track>>()
    private val albumImages = mutableMapOf<String, PersistentMap<Long, String>>()
    private var counts = persistentMapOf<String, Int>()
    private val paths = mutableMapOf<String, Int>()
    private var lastFeeds: List<Feed>? = null
    private var sources = emptyMap<Long, Feed>()
    private var sourceKeys = emptyMap<Long, Source>()
    private var previous: List<Episode> = emptyList()
    private var missingFiles = emptyMap<Long, Set<String>>()
    private var completion = -1
    internal var mappedRows = 0L
        private set

    private data class Source(val author: String, val local: Boolean, val tags: Set<String>, val image: String?, val audio: Feed.AudioType)
    private data class Track(val key: String, val title: String, val artist: String, val image: String?)
    private data class Creator(var name: String, var music: Int = 0, var other: Int = 0, var podcasts: Int = 0)

    private fun countPath(path: String, delta: Int) {
        val n = (paths[path] ?: 0) + delta
        if (n == 0) paths.remove(path) else paths[path] = n
    }
    private fun creator(name: String, kind: String, delta: Int) {
        creatorsDirty = true
        val key = libraryKey(name)
        val c = creators.getOrPut(key) { Creator(name) }
        when (kind) { "publisher" -> c.podcasts += delta; "music" -> c.music += delta; else -> c.other += delta }
        if (c.music + c.other + c.podcasts == 0) creators.remove(key)
    }
    private fun contribute(item: LibraryMedia, delta: Int) {
        item.creators.distinctBy(::libraryKey).forEach { creator(it, item.kind, delta) }
        item.tags.forEach { countPath(it, delta) }
        item.tags.flatMap(::tagParents).map(::libraryKey).toSet().forEach { key ->
            val n = (counts[key] ?: 0) + delta
            counts = if (n == 0) counts.remove(key) else counts.put(key, n)
        }
    }
    private fun removeAlbum(id: Long, track: Track?) {
        if (track == null || track.key.isBlank()) return
        albumsDirty = true
        val remaining = albumTracks.getValue(track.key).remove(id)
        albumImages[track.key] = (albumImages[track.key] ?: persistentMapOf()).remove(id)
        if (remaining.isEmpty()) { albumTracks.remove(track.key); albumImages.remove(track.key); albums = albums.remove(track.key) }
        else { albumTracks[track.key] = remaining; updateAlbum(track.key, remaining, albums.getValue(track.key).itemIds.toPersistentSet().remove(id)) }
    }
    private fun updateAlbum(key: String, members: PersistentMap<Long, Track>, ids: PersistentSet<Long>) {
        albumsDirty = true
        val first = members.values.first()
        albums = albums.put(key, LibraryAlbum(key, first.title, first.artist, albumImages[key]?.values?.firstOrNull(), ids))
    }
    private fun remove(id: Long) {
        changedIds.add(id)
        facets[id]?.let { contribute(it, -1) }
        facets = facets.remove(id)
        removeAlbum(id, tracks[id]); tracks = tracks.remove(id)
    }
    private fun missing(item: Episode): Boolean {
        val documents = missingFiles[item.id] ?: return false
        return sources[item.feedId]?.isLocal == true && item.additionalLocations.isEmpty() &&
            ac.mdiq.podcini.storage.tags.tagFileIdentity(item.fileUrl.orEmpty()) in documents
    }

    private fun put(item: Episode, includeMissing: Boolean = false): Boolean {
        if (!includeMissing && missing(item)) {
            if (item.id !in facets) return false
            remove(item.id)
            return true
        }
        mappedRows++
        val source = sources[item.feedId]
        val facet = item.browseMedia(completion, source)
        val track = Track(facet.albumKey, item.album, item.albumArtist.ifBlank { item.artist },
            item.images.firstOrNull()?.href ?: source?.images?.firstOrNull()?.href)
        return putProjection(item.id, facet, track)
    }
    private fun putProjection(id: Long, facet: LibraryMedia, track: Track): Boolean {
        if (facets[id] == facet && tracks[id] == track) return false
        changedIds.add(id)
        val old = facets[id]
        if (old?.creators != facet.creators || old?.kind != facet.kind) {
            old?.creators?.distinctBy(::libraryKey)?.forEach { creator(it, old.kind, -1) }
            facet.creators.distinctBy(::libraryKey).forEach { creator(it, facet.kind, 1) }
        }
        if (old?.tags != facet.tags) {
            old?.tags?.forEach { countPath(it, -1) }
            facet.tags.forEach { countPath(it, 1) }
            val before = old?.tags.orEmpty().flatMap(::tagParents).map(::libraryKey).toSet()
            val after = facet.tags.flatMap(::tagParents).map(::libraryKey).toSet()
            for (key in before - after) { val n = counts.getValue(key) - 1; counts = if (n == 0) counts.remove(key) else counts.put(key, n) }
            for (key in after - before) counts = counts.put(key, (counts[key] ?: 0) + 1)
        }
        facets = facets.put(id, facet)
        if (tracks[id] != track) {
            removeAlbum(id, tracks[id]); tracks = tracks.put(id, track)
            if (track.key.isNotBlank()) {
                val members = (albumTracks[track.key] ?: persistentMapOf()).put(id, track)
                albumTracks[track.key] = members
                track.image?.let { albumImages[track.key] = (albumImages[track.key] ?: persistentMapOf()).put(id, it) }
                updateAlbum(track.key, members, (albums[track.key]?.itemIds?.toPersistentSet() ?: persistentSetOf()).add(id))
            }
        }
        return true
    }

    suspend fun update(change: ResultsChange<Episode>, feeds: List<Feed>, threshold: Int, episodeEvent: Boolean,
                       unavailable: Map<Long, Set<String>> = emptyMap()): Boolean {
        changedIds.clear()
        val availabilityChanges = if (missingFiles === unavailable) emptySet() else
            (missingFiles.keys + unavailable.keys).filterTo(mutableSetOf()) { missingFiles[it] != unavailable[it] }
        missingFiles = unavailable
        val keys = if (feeds === lastFeeds) sourceKeys else feeds.associate {
            it.id to Source(it.author.orEmpty(), it.isLocal, it.tags.toSet(), it.images.firstOrNull()?.href, it.audioTypeSetting) }
        val changedFeeds = if (keys === sourceKeys) emptySet() else (sourceKeys.keys + keys.keys).filter { sourceKeys[it] != keys[it] }.toSet()
        changedFeeds.forEach { id ->
            sourceKeys[id]?.let { if (!it.local && it.author.isNotBlank()) creator(it.author, "publisher", -1) }
            keys[id]?.let { if (!it.local && it.author.isNotBlank()) creator(it.author, "publisher", 1) }
        }
        if (feeds !== lastFeeds) sources = feeds.associateBy { it.id }
        lastFeeds = feeds; sourceKeys = keys
        var changed = changedFeeds.isNotEmpty()
        val full = completion != threshold || previous.isEmpty()
        completion = threshold
        if (full) {
            // Bootstrap and completion-policy changes are cancellable; ordinary writes only visit changed rows.
            val checkpoint = checkpointRoot?.let { root ->
                AggregateCheckpoint(root, "2:$databaseIdentity:${change.list.version().version}:$threshold:$keys")
            }
            for (offset in change.list.indices step 250) {
                currentCoroutineContext().ensureActive()
                val end = minOf(offset + 250, change.list.size)
                val saved = checkpoint?.read(offset)?.takeIf { it.size == end - offset && it.indices.all { i -> it[i].media.id == change.list[offset + i].id } }
                if (saved != null) for (record in saved) {
                    changed = putProjection(record.media.id, record.media,
                        Track(record.media.albumKey, record.media.albumTitle, record.albumArtist, record.image)) || changed
                } else {
                    val records = ArrayList<AggregateRecord>(end - offset)
                    for (i in offset until end) {
                        val episode = change.list[i]
                        changed = put(episode, includeMissing = true) || changed
                        val track = tracks.getValue(episode.id)
                        records.add(AggregateRecord(facets.getValue(episode.id), track.image, track.artist))
                    }
                    // A cache write failure must not make the library unreadable.
                    runCatching { checkpoint?.write(offset, records) }
                }
            }
            if (missingFiles.isNotEmpty()) {
                change.list.query("id IN $0", missingFiles.keys.toList()).find().filter(::missing).forEach { remove(it.id) }
            }
        } else {
            if (availabilityChanges.isNotEmpty()) {
                change.list.query("id IN $0", availabilityChanges.toList()).find().forEach { changed = put(it) || changed }
            }
            if (episodeEvent && change is UpdatedResults) {
                change.deletions.forEach { remove(previous[it].id); changed = true }
                (change.insertions.asSequence() + change.changes.asSequence()).distinct().forEach { changed = put(change.list[it]) || changed }
            }
            if (changedFeeds.isNotEmpty()) {
                // Feed inheritance changes are rare; only affected source rows are remapped.
                change.list.query("feedId IN $0", changedFeeds.toList()).find().forEachIndexed { i, episode ->
                    if (i % 250 == 0) currentCoroutineContext().ensureActive()
                    changed = put(episode) || changed
                }
            }
        }
        ac.mdiq.podcini.utils.performanceCounter("aggregates.mapped", mappedRows)
        ac.mdiq.podcini.utils.performanceCounter("aggregates.changed", changedIds.size.toLong())
        previous = change.list
        return changed
    }

    fun snapshot(feeds: List<Feed>, playlists: List<PlayQueue>, emptyTags: List<String>, reset: Boolean = false): LibraryCatalogue {
        if (creatorsDirty) creatorRows = creators.values.map { c -> LibraryCreator(c.name, buildSet {
            if (c.podcasts > 0) add("publisher")
            if (c.music > 0) add("artist")
            if (c.other > 0 && c.podcasts == 0) add("author")
        }, c.music + c.other, c.podcasts) }.sortedBy { libraryKey(it.name) }
        creatorsDirty = false
        if (albumsDirty) albumRows = albums.values.sortedBy { libraryKey(it.title) }
        albumsDirty = false
        val tags = visibleTags((paths.keys + feeds.flatMap { it.tags } + playlists.flatMap { it.tags } + emptyTags + TagKind.MOOD.root).flatMap(::tagParents))
        return LibraryCatalogue(feeds, playlists, facets, creatorRows, albumRows, tags, true, reset = reset, tagCounts = counts, changedIds = changedIds.toSet())
    }
}

private sealed interface AggregateEvent {
    data class Availability(val missing: Map<Long, Set<String>>) : AggregateEvent
    data class Media(val change: ResultsChange<Episode>) : AggregateEvent
    data class Feeds(val items: List<Feed>) : AggregateEvent
    data class Lists(val items: List<PlayQueue>) : AggregateEvent
    data class Preferences(val completion: Int, val tags: List<String>) : AggregateEvent
}

/** Consume every change set in order: conflating notifications before applying their indices loses edits. */
internal fun incrementalLibraryCatalogue(database: Realm, preferences: Flow<Pair<Int, List<String>>>): Flow<LibraryCatalogue> = flow {
    val file = java.io.File(database.configuration.path)
    val identity = "${file.canonicalPath}:${file.lastModified()}:${file.length()}"
    val cacheRoot = java.io.File(ac.mdiq.podcini.PodciniApp.getAppContext().cacheDir, "library-aggregates")
    val index = LibraryAggregateIndex(cacheRoot, identity)
    var media: ResultsChange<Episode>? = null
    var feeds: List<Feed>? = null
    var lists: List<PlayQueue>? = null
    var prefs: AggregateEvent.Preferences? = null
    var missing: Map<Long, Set<String>>? = null
    var ready = false
    merge(
        database.query(LibraryLocation::class, "directory == false AND appOwned == false AND episodeId > 0")
            .asFlow(listOf("available", "episodeId", "documentId")).map { change ->
                val absent = change.list.query("available == false").find()
                if (absent.isEmpty()) emptyMap() else {
                    val ids = absent.mapTo(mutableSetOf()) { it.episodeId }
                    val present = change.list.query("available == true AND episodeId IN $0", ids.toList()).find()
                        .mapTo(mutableSetOf()) { it.episodeId }
                    absent.filterNot { it.episodeId in present }.groupBy({ it.episodeId }, { it.documentId })
                        .mapValues { it.value.toSet() }
                }
            }.distinctUntilChanged().map { AggregateEvent.Availability(it) },
        database.query(Episode::class).asFlow().map { AggregateEvent.Media(it) },
        database.query(Feed::class, "id > 1000").asFlow().map { AggregateEvent.Feeds(it.list.toList()) },
        database.query(PlayQueue::class, "id != $0", LISTENING_QUEUE_ID).asFlow().map { AggregateEvent.Lists(it.list.toList()) },
        preferences.distinctUntilChanged().map { AggregateEvent.Preferences(it.first, it.second) }
    ).collect { event ->
        when (event) {
            is AggregateEvent.Availability -> missing = event.missing
            is AggregateEvent.Media -> media = event.change
            is AggregateEvent.Feeds -> feeds = event.items
            is AggregateEvent.Lists -> lists = event.items
            is AggregateEvent.Preferences -> prefs = event
        }
        val m = media; val f = feeds; val l = lists; val p = prefs
        val unavailable = missing
        if (m != null && f != null && l != null && p != null && unavailable != null) {
            val changed = index.update(m, f, p.completion, event is AggregateEvent.Media, unavailable)
            if (!ready || changed || event is AggregateEvent.Lists || event is AggregateEvent.Preferences || event is AggregateEvent.Feeds)
                emit(index.snapshot(f, l, p.tags, reset = !ready))
            ready = true
        }
    }
}.flowOn(Dispatchers.Default)
