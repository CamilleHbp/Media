package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.Rating
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.first
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import ac.mdiq.podcini.storage.tags.tagSnapshot
import ac.mdiq.podcini.storage.tags.recordTagUndo
import ac.mdiq.podcini.storage.tags.remapTagFilterReferences

const val UNKNOWN_LIBRARY_CREATOR = "__podcini_unknown_creator__"

data class LibraryCreator(val name: String, val roles: Set<String>, val mediaCount: Int, val podcastCount: Int)
data class LibraryAlbum(val key: String, val title: String, val artist: String, val image: String?, val itemIds: Set<Long>)
class LibraryCatalogue(
    val feeds: List<Feed> = emptyList(), val playlists: List<PlayQueue> = emptyList(),
    val facets: Map<Long, LibraryMedia> = emptyMap(), val creators: List<LibraryCreator> = emptyList(),
    val albums: List<LibraryAlbum> = emptyList(), val tags: List<String> = emptyList(), val loaded: Boolean = false,
    val failed: Boolean = false, val reset: Boolean = false, val tagCounts: Map<String, Int> = emptyMap(), val changedIds: Set<Long> = emptySet(),
)

private val catalogueRetry = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
fun retryLibraryCatalogue() { catalogueRetry.tryEmit(Unit) }
private var catalogueScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
private var catalogueDatabase: io.github.xilinjia.krdb.Realm? = null
private var sharedCatalogue: kotlinx.coroutines.flow.SharedFlow<LibraryCatalogue>? = null
@Synchronized
fun libraryCatalogueFlow(): kotlinx.coroutines.flow.SharedFlow<LibraryCatalogue> {
    if (catalogueDatabase !== realm || sharedCatalogue == null) {
        catalogueScope.cancel()
        catalogueScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        catalogueDatabase = realm
        sharedCatalogue = incrementalLibraryCatalogue(realm,
            appPrefsFlow!!.map { it.completionPercent to decodeBrowsePreferences(it.libraryBrowsePreferences).emptyTags })
            .retryWhen { _, _ ->
                emit(LibraryCatalogue(loaded = true, failed = true))
                catalogueRetry.first()
                true
            }
            .shareIn(catalogueScope, kotlinx.coroutines.flow.SharingStarted.Lazily, replay = 1)
    }
    return sharedCatalogue!!
}

@Synchronized
fun closeLibraryCatalogue() {
    catalogueScope.cancel()
    sharedCatalogue = null
    catalogueDatabase = null
}

fun Episode.browseMedia(completion: Int, source: Feed? = feed): LibraryMedia = LibraryMedia(
    id, title.orEmpty(), contentKind.ifBlank {
        if (source?.audioTypeSetting == Feed.AudioType.MUSIC) "music"
        else if (mediaType == ac.mdiq.podcini.storage.specs.MediaType.VIDEO) "video"
        else if (source?.isLocal == true) "audio" else "podcast"
    }, (listOf(artist, albumArtist, source?.takeUnless { it.isLocal }?.author.orEmpty()).filter { it.isNotBlank() }.toSet())
        .ifEmpty { setOf(UNKNOWN_LIBRARY_CREATOR) },
    libraryAlbumKey(album, albumArtist, artist), (tags + source?.tags.orEmpty()).map(::libraryTagPath).toSet(), feedId ?: 0,
    !fileUrl.isNullOrBlank(), !isPlaybackFinished(completion), rating >= Rating.GOOD.code, duration, album, artist,
    fromPodcastFeed = source != null && !source.isLocal && source.audioTypeSetting != Feed.AudioType.MUSIC,
)


suspend fun updateLibraryPreferences(change: (LibraryBrowsePreferences) -> LibraryBrowsePreferences) {
    realm.write {
        val prefs = query(AppPrefs::class).first().find() ?: return@write
        prefs.libraryBrowsePreferences = libraryJson.encodeToString(change(decodeBrowsePreferences(prefs.libraryBrowsePreferences)))
    }
}

/** Rename/move/merge the entire branch atomically, retaining IDs, media and annotations. */
suspend fun editLibraryTag(from: String, to: String) {
    require(TagPath.parse(from) != null)
    require(to.isBlank() || (TagPath.parse(to) != null && validTagDestination(from, to)))
    fun mapped(values: Collection<String>) = values.mapNotNull { remapLibraryTag(it, from, to) }.toSet()
    fun filter(value: LibraryFilter): LibraryFilter = if (to.isBlank()) value else value.copy(
        scopeTag = remapLibraryTag(value.scopeTag, from, to).orEmpty(),
        tags = mapped(value.tags).toList(), excludedTags = mapped(value.excludedTags).toList())
    MediaTagRepository.serialized {
    realm.write {
        val before = tagSnapshot()
        query(Episode::class).find().forEach { item -> if (item.tags.any { tagMatches(it, from) }) { MediaTagRepository.queue(this, item, mapped(item.tags)) } }
        query(Feed::class).find().forEach { feed -> if (feed.tags.any { tagMatches(it, from) }) { val tags = mapped(feed.tags); feed.tags.clear(); feed.tags.addAll(tags) } }
        query(PlayQueue::class).find().forEach { playlist ->
            if (playlist.tags.any { tagMatches(it, from) }) { val tags = mapped(playlist.tags); playlist.tags.clear(); playlist.tags.addAll(tags) }
            if (to.isNotBlank()) {
                playlist.ruleTag = remapLibraryTag(playlist.ruleTag, from, to).orEmpty()
                decodeLibraryFilter(playlist.ruleBrowseFilter)?.let { playlist.ruleBrowseFilter = filter(it).encode() }
            }
        }
        query(AppPrefs::class).first().find()?.let { prefs ->
            val saved = decodeBrowsePreferences(prefs.libraryBrowsePreferences)
            prefs.libraryBrowsePreferences = libraryJson.encodeToString(saved.copy(
                tagColors = remapTagColors(saved.tagColors, from, to),
                emptyTags = mapped(saved.emptyTags).toList(),
                navigationShortcut = saved.navigationShortcut?.let { pin -> if (to.isBlank()) pin else pin.copy(destination = pin.destination.copy(
                    tag = remapLibraryTag(pin.destination.tag, from, to).orEmpty(), filter = filter(pin.destination.filter))) },
                navigationPins = saved.navigationPins.map { pin -> if (to.isBlank()) pin else pin.copy(destination = pin.destination.copy(
                    tag = remapLibraryTag(pin.destination.tag, from, to).orEmpty(), filter = filter(pin.destination.filter))) },
                pins = saved.pins.map { pin -> if (to.isBlank()) pin else pin.copy(destination = pin.destination.copy(
                    tag = remapLibraryTag(pin.destination.tag, from, to).orEmpty(), filter = filter(pin.destination.filter))) }))
        }
        remapTagFilterReferences(from, to)
        recordTagUndo(before)
    }
    }
    MediaTagRepository.schedule()
}
