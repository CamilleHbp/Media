package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.libraryJson
import ac.mdiq.podcini.storage.database.playableLocations
import ac.mdiq.podcini.storage.tags.tagFileIdentity
import io.github.xilinjia.krdb.MutableRealm
import io.github.xilinjia.krdb.types.RealmObject
import io.github.xilinjia.krdb.types.annotations.Index
import io.github.xilinjia.krdb.types.annotations.PrimaryKey
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RecordingLyrics : RealmObject {
    @PrimaryKey var episodeId: Long = 0
    var manual: String = ""
    @Index var manualKey: String? = null
    var cache: String = ""
    var downloaded: String? = null
    var localLyrics: String? = null
    var localLocation: String? = null
    var query: String = ""
    var searched: Long = 0
    var writtenHash: String = ""
    var folder: String = ""
    var timingId: String = ""
    var timingInput: String = ""
    var timingLocation: String = ""
    var timingProposal: String = ""
}

internal data class Song(val id: Long, val tags: Recording, val location: String, val music: Boolean) {
    constructor(item: Episode) : this(item.id, Recording(item.title.orEmpty(), item.artist.ifBlank { item.albumArtist },
        item.album, item.duration), item.playableLocations.firstOrNull(::isLocalRecording).orEmpty(), item.libraryKind == "music")

    val manualKey by lazy { manualLyricsKey(location, tags.title, tags.artist) }
}

internal fun isLocalRecording(location: String) =
    location.startsWith("/") || location.startsWith("file:") || location.startsWith("content:")

internal fun manualLyricsKey(location: String, title: String, artist: String): String? =
    location.takeIf(::isLocalRecording)?.let { path ->
        val identity = runCatching { tagFileIdentity(path) }.getOrDefault(path)
        libraryJson.encodeToString(listOf(identity, normalized(title), normalized(artist)))
    }

internal data class Lookup(val selected: Lyrics? = null, val options: List<Lyrics> = emptyList(),
    val files: Map<String, String>? = null, val folder: String = "", val override: Boolean = false, val failed: Boolean = false)

internal object LyricsRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val playbackResults = kotlinx.coroutines.flow.MutableSharedFlow<Pair<Song, Lookup>>(extraBufferCapacity = 4,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private val active = mutableMapOf<Int, Pair<Long, Job>>()
    private val locks = Array(32) { Mutex() }
    private fun lock(song: Song) = locks[Math.floorMod(song.id.hashCode(), locks.size)]
    private fun row(id: Long) = realm.query(RecordingLyrics::class, "episodeId == $0", id).first().find()

    fun playing(player: Int, media: Episode) = playing(player, media.id) { Song(media) }

    internal fun playing(player: Int, song: Song) = playing(player, song.id) { song }

    @Synchronized private fun playing(player: Int, mediaId: Long, recording: () -> Song) {
        val previous = active[player]
        if (previous?.first == mediaId && previous.second.isActive) return
        previous?.second?.cancel()
        active[player] = mediaId to scope.launch {
            try {
                // Even metadata/location resolution is optional background work, never playback setup.
                val song = recording()
                if (!song.music) return@launch
                val result = lookup(song, online = automatic, refreshFiles = false) { playbackResults.tryEmit(song to it) }
                playbackResults.tryEmit(song to result)
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("Lyrics", "Playback lookup failed", e) }
        }
    }

    val automatic get() = appPrefsFlow?.value?.disableAutomaticLyrics != true
    private suspend fun edit(id: Long, action: MutableRealm.(RecordingLyrics) -> Unit) = realm.write {
        val state = query(RecordingLyrics::class, "episodeId == $0", id).first().find()
            ?: copyToRealm(RecordingLyrics().apply { episodeId = id })
        action(state)
    }

    suspend fun lookup(song: Song, online: Boolean, query: Recording = song.tags, force: Boolean = false,
                       refreshFiles: Boolean = true,
                       progress: suspend (Lookup) -> Unit = {}): Lookup = withContext(Dispatchers.IO) {
        val legacyKey = libraryJson.encodeToString(query)
        val cacheKey = "4:" + legacyKey
        fun storedLocal(state: RecordingLyrics?): Lyrics? = state?.takeIf { it.localLocation == song.location }
            ?.localLyrics?.let { libraryJson.decodeFromString<Lyrics>(it).copy(track = song.tags) }
        fun stored(state: RecordingLyrics?, recording: Recording = query): Lookup {
            val candidates = cachedCandidates(state)
            val downloaded = state?.downloaded?.let { libraryJson.decodeFromString<Lyrics>(it) }
            val match = clearMatch(recording, candidates + listOfNotNull(downloaded))
            val options = if (recording == query && state?.query in listOf(cacheKey, "3:" + legacyKey, "2:" + legacyKey, legacyKey))
                candidates else listOfNotNull(match)
            return Lookup(match, (options + listOfNotNull(match)).distinct(), folder = state?.folder.orEmpty())
        }
        fun savedManual(state: RecordingLyrics?): Lyrics? {
            val manual = state?.manual?.takeIf(String::isNotBlank) ?: song.manualKey?.let { key ->
                realm.query(RecordingLyrics::class, "manualKey == $0 AND manual != ''", key).first().find()?.manual
            }
            return manual?.let { libraryJson.decodeFromString<Lyrics>(it) }
        }
        fun savedLookup(state: RecordingLyrics?, cached: Lookup, manual: Lyrics?) = cached.copy(
            selected = preferredLyrics(manual, storedLocal(state), cached.selected), override = manual != null)

        fun fresh(state: RecordingLyrics?) = state?.query == cacheKey && System.currentTimeMillis() - state.searched < 86400000
        fun Lookup.ready() = selected != null && (!online || override || selected.timed || selected.instrumental)

        // Display the app copy even while another lookup owns the lock or the file provider is slow.
        val persistedState = row(song.id)
        val persisted = savedLookup(persistedState, stored(persistedState), savedManual(persistedState))
        if (!force && !refreshFiles && (persisted.ready() || (persisted.selected != null && fresh(persistedState)))) return@withContext persisted
        if (persisted.selected != null) progress(persisted)
        lock(song).withLock {
            val state = row(song.id)
            val remoteCache = stored(state)
            val manual = savedManual(state)
            val saved = savedLookup(state, remoteCache, manual)
            if (!force && !refreshFiles && (saved.ready() || (saved.selected != null && fresh(state)))) return@withLock saved
            val cached = remoteCache.options
            val cachedMatch = remoteCache.selected
            val file = song.location.takeIf(String::isNotBlank)?.let { LyricFiles(it, state?.folder?.takeIf(String::isNotBlank)?.let(android.net.Uri::parse)) }
            val files = file?.let { runCatching { it.snapshot() }.getOrNull() }
            val local = mutableListOf<Lyrics>()
            fun result(remote: List<Lyrics>, match: Lyrics?, failed: Boolean = false): Lookup {
                val options = (local + remote + listOfNotNull(match)).distinct()
                return Lookup(preferredLyrics(manual, local.firstOrNull(), match), options, files, state?.folder.orEmpty(), manual != null, failed)
            }
            val byTiming = compareByDescending<Lyrics> { it.wordTimed }.thenByDescending { it.timed }
            files?.forEach { (ext, raw) ->
                if (raw.isNotBlank() && lyricHash(raw) != state?.writtenHash) {
                    val lines = parseLyrics(raw)
                    if (lines.isNotEmpty()) local.add(Lyrics("file." + ext, song.tags, lines))
                }
            }
            var embedded: String? = null
            if (manual == null || force) {
                local.sortWith(byTiming)
                if (local.isNotEmpty()) progress(result(cached, cachedMatch))
                embedded = file?.let { runCatching { it.embedded() }.getOrNull() }
                embedded?.takeIf(String::isNotBlank)?.let {
                    val lines = parseLyrics(it)
                    if (lines.isNotEmpty()) local.add(Lyrics("embedded", song.tags, lines))
                }
            }
            val previousLocal = storedLocal(state)
            val localUnavailable = if (previousLocal?.source == "embedded") embedded == null else files == null
            if (previousLocal != null && localUnavailable) local.add(previousLocal)
            local.sortWith(byTiming)
            val bestLocal = local.firstOrNull()
            if ((manual == null || force) && bestLocal != previousLocal) edit(song.id) {
                it.localLyrics = bestLocal?.let { value -> libraryJson.encodeToString(value) }
                it.localLocation = song.location.takeIf { bestLocal != null }
            }
            val initial = result(cached, cachedMatch)
            progress(initial)
            if (!online || query.title.isBlank() || (!force && (initial.ready() || fresh(state)))) return@withLock initial
            val (remote, failed) = OnlineLyrics.search(query) { partial ->
                progress(initial.copy(options = (local + ranked(query, partial + cached)).distinct()))
            }
            val merged = ranked(query, remote + if (failed) cached else emptyList())
            val match = clearMatch(query, merged)
            val download = match?.takeIf { query == song.tags } ?: stored(state, song.tags).selected
            edit(song.id) {
                it.cache = libraryJson.encodeToString(merged)
                it.query = cacheKey
                it.searched = if (failed && merged.isEmpty()) 0 else System.currentTimeMillis()
                if (download != null) it.downloaded = libraryJson.encodeToString(download)
            }
            result(merged, match ?: cachedMatch, failed)
        }
    }

    internal fun cachedCandidates(state: RecordingLyrics?): List<Lyrics> = state?.cache?.takeIf(String::isNotBlank)
        ?.let { libraryJson.decodeFromString<List<Lyrics>>(it) }.orEmpty()

    internal fun timingRow(id: Long) = row(id)
    internal fun timingChanges(id: Long) = realm.query(RecordingLyrics::class, "episodeId == $0", id).asFlow()
    internal fun lyricsChanges(song: Song) = song.manualKey?.let { key ->
        realm.query(RecordingLyrics::class, "episodeId == $0 OR manualKey == $1", song.id, key).asFlow()
    } ?: timingChanges(song.id)
    internal suspend fun timingEdit(id: Long, action: (RecordingLyrics) -> Unit) = edit(id) { action(it) }

    private fun MutableRealm.clearOtherManualCopies(song: Song) {
        song.manualKey?.let { key ->
            query(RecordingLyrics::class, "manualKey == $0 AND episodeId != $1 AND manual != ''", key, song.id)
                .find().forEach { it.manual = "" }
        }
    }

    suspend fun save(song: Song, lyrics: Lyrics) = withContext(Dispatchers.IO + NonCancellable) {
        edit(song.id) {
            clearOtherManualCopies(song)
            it.manual = libraryJson.encodeToString(lyrics)
            it.manualKey = song.manualKey
            it.timingProposal = ""
            it.timingId = ""
            it.timingInput = ""
            it.timingLocation = ""
        }
    }
    suspend fun saveSidecar(song: Song, folder: android.net.Uri?, ext: String, text: String,
                            baseline: Map<String,String>?, replace: Boolean) = withContext(Dispatchers.IO) {
        lock(song).withLock {
            val saved = LyricFiles(song.location, folder).write(ext, text, baseline, replace)
            if (saved) written(song, text)
            saved
        }
    }
    suspend fun written(song: Song, text: String) = edit(song.id) {
        it.writtenHash = lyricHash(text)
        it.localLyrics = null
        it.localLocation = null
    }
    suspend fun rememberFolder(song: Song, uri: String) = edit(song.id) { it.folder = uri }
    suspend fun reset(song: Song) = edit(song.id) {
        clearOtherManualCopies(song)
        it.manual = ""
    }
}

