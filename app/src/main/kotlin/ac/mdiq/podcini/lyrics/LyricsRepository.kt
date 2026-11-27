package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.libraryKind
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.libraryJson
import ac.mdiq.podcini.storage.database.playableLocations
import io.github.xilinjia.krdb.types.RealmObject
import io.github.xilinjia.krdb.types.annotations.PrimaryKey
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RecordingLyrics : RealmObject {
    @PrimaryKey var episodeId: Long = 0
    var manual: String = ""
    var cache: String = ""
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
        item.album, item.duration), item.playableLocations.firstOrNull {
            it.startsWith("/") || it.startsWith("file:") || it.startsWith("content:")
        }.orEmpty(), item.libraryKind == "music")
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
                val result = lookup(song, online = automatic) { playbackResults.tryEmit(song to it) }
                playbackResults.tryEmit(song to result)
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("Lyrics", "Playback lookup failed", e) }
        }
    }

    val automatic get() = appPrefsFlow?.value?.disableAutomaticLyrics != true
    private suspend fun edit(id: Long, action: (RecordingLyrics) -> Unit) = realm.write {
        val state = query(RecordingLyrics::class, "episodeId == $0", id).first().find()
            ?: copyToRealm(RecordingLyrics().apply { episodeId = id })
        action(state)
    }

    suspend fun lookup(song: Song, online: Boolean, query: Recording = song.tags, force: Boolean = false,
                       progress: suspend (Lookup) -> Unit = {}): Lookup = withContext(Dispatchers.IO) {
        lock(song).withLock {
            val state = row(song.id)
            val manual = state?.manual?.takeIf(String::isNotBlank)?.let { libraryJson.decodeFromString<Lyrics>(it) }
            val file = song.location.takeIf(String::isNotBlank)?.let { LyricFiles(it, state?.folder?.takeIf(String::isNotBlank)?.let(android.net.Uri::parse)) }
            val files = file?.let { runCatching { it.snapshot() }.getOrNull() }
            val legacyKey = libraryJson.encodeToString(query)
            val cacheKey = "2:" + legacyKey
            val cached = state?.takeIf { (it.query == cacheKey || it.query == legacyKey) && it.cache.isNotBlank() }
                ?.let { libraryJson.decodeFromString<List<Lyrics>>(it.cache) }.orEmpty()
            val local = buildList {
                files?.forEach { (ext, raw) ->
                    if (raw.isNotBlank() && lyricHash(raw) != state?.writtenHash)
                        add(Lyrics("file." + ext, song.tags, parseLyrics(raw)))
                }
                if (manual == null || force) file?.let { runCatching { it.embedded() }.getOrNull() }?.takeIf(String::isNotBlank)
                    ?.let { add(Lyrics("embedded", song.tags, parseLyrics(it))) }
            }.sortedWith(compareByDescending<Lyrics> { it.wordTimed }.thenByDescending { it.timed })
            fun result(remote: List<Lyrics>, failed: Boolean = false): Lookup {
                val options = (local + remote).distinct()
                return Lookup(manual ?: local.firstOrNull() ?: clearMatch(query, remote), options, files, state?.folder.orEmpty(), manual != null, failed)
            }
            val initial = result(cached)
            progress(initial)
            val fresh = state?.query == cacheKey && System.currentTimeMillis() - state.searched < 86400000
            if (!online || query.title.isBlank() || (!force && (manual != null || local.isNotEmpty() || fresh))) return@withLock initial
            val (remote, failed) = OnlineLyrics.search(query) { progress(initial.copy(options = (local + ranked(query, it + cached)).distinct())) }
            val merged = ranked(query, remote + if (failed) cached else emptyList())
            edit(song.id) {
                it.cache = libraryJson.encodeToString(merged)
                it.query = cacheKey
                it.searched = if (failed) 0 else System.currentTimeMillis()
            }
            result(merged, failed)
        }
    }

    internal fun timingRow(id: Long) = row(id)
    internal fun timingChanges(id: Long) = realm.query(RecordingLyrics::class, "episodeId == $0", id).asFlow()
    internal suspend fun timingEdit(id: Long, action: (RecordingLyrics) -> Unit) = edit(id, action)

    suspend fun save(song: Song, lyrics: Lyrics) = edit(song.id) {
        it.manual = libraryJson.encodeToString(lyrics)
        it.timingProposal = ""
        it.timingId = ""
        it.timingInput = ""
        it.timingLocation = ""
    }
    suspend fun saveSidecar(song: Song, folder: android.net.Uri?, ext: String, text: String,
                            baseline: Map<String,String>?, replace: Boolean) = withContext(Dispatchers.IO) {
        lock(song).withLock {
            val saved = LyricFiles(song.location, folder).write(ext, text, baseline, replace)
            if (saved) written(song, text)
            saved
        }
    }
    suspend fun written(song: Song, text: String) = edit(song.id) { it.writtenHash = lyricHash(text) }
    suspend fun rememberFolder(song: Song, uri: String) = edit(song.id) { it.folder = uri }
    suspend fun reset(song: Song) = edit(song.id) { it.manual = "" }
}

