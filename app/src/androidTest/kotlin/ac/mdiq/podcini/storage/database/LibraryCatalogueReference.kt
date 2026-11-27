package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.storage.model.*

/** Full rebuild oracle for checking incremental results. Never shipped in the app. */
fun libraryCatalogue(media: List<Episode>, feeds: List<Feed>, playlists: List<PlayQueue>, completion: Int,
                     emptyTags: List<String> = emptyList()): LibraryCatalogue {
    val sources = feeds.associateBy { it.id }
    val facets = media.associate { it.id to it.browseMedia(completion, sources[it.feedId]) }
    data class CreatorAccumulator(val name: String, val roles: MutableSet<String> = mutableSetOf(), var media: Int = 0, var podcasts: Int = 0)
    val byCreator = linkedMapOf<String, CreatorAccumulator>()
    feeds.filter { !it.isLocal }.forEach { feed -> feed.author?.takeIf { it.isNotBlank() }?.let { name ->
        val creator = byCreator.getOrPut(libraryKey(name)) { CreatorAccumulator(name) }
        creator.podcasts++; creator.roles.add("publisher")
    } }
    facets.values.forEach { item -> item.creators.distinctBy(::libraryKey).forEach { name ->
        val creator = byCreator.getOrPut(libraryKey(name)) { CreatorAccumulator(name) }
        creator.media++
        if (item.kind == "music") creator.roles.add("artist") else if (creator.podcasts == 0) creator.roles.add("author")
    } }
    val creators = byCreator.values.map { LibraryCreator(it.name, it.roles, it.media, it.podcasts) }.sortedBy { libraryKey(it.name) }
    val albums = media.filter { it.album.isNotBlank() }.groupBy { libraryAlbumKey(it.album, it.albumArtist, it.artist) }.map { (key, tracks) ->
        val item = tracks.first()
        LibraryAlbum(key, item.album, item.albumArtist.ifBlank { item.artist },
            tracks.firstNotNullOfOrNull { it.images.firstOrNull()?.href } ?: sources[item.feedId]?.images?.firstOrNull()?.href,
            tracks.map { it.id }.toSet())
    }.sortedBy { libraryKey(it.title) }
    return LibraryCatalogue(feeds, playlists, facets, creators, albums,
        visibleTags((media.flatMap { it.tags } + feeds.flatMap { it.tags } + playlists.flatMap { it.tags } + emptyTags + TagKind.MOOD.root).flatMap(::tagParents)), true, tagCounts = countLibraryTags(facets.values))
}
