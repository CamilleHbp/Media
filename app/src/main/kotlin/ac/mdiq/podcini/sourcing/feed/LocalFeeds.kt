package ac.mdiq.podcini.sourcing.feed

import ac.mdiq.podcini.PodciniApp
import ac.mdiq.podcini.R
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.storage.parser.Id3MetadataReader
import ac.mdiq.podcini.storage.parser.VorbisCommentMetadataReader
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.utils.CountingSource
import ac.mdiq.podcini.storage.utils.MediaFormat
import ac.mdiq.podcini.storage.utils.MediaMetadataRetrieverCompat
import ac.mdiq.podcini.storage.utils.parseDate
import ac.mdiq.podcini.storage.utils.peekFileFormat
import ac.mdiq.podcini.storage.utils.toUF
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Logs
import ac.mdiq.podcini.utils.LogsFor
import ac.mdiq.podcini.utils.Logt
import ac.mdiq.podcini.utils.LogtFor
import ac.mdiq.podcini.utils.parsePatternTimestampToMillis
import android.media.MediaMetadataRetriever
import android.net.Uri
import okio.buffer
import kotlin.use

private const val TAG = "LocalFeeds"

suspend fun loadLocalFolder(uri: Uri, feedsExist: List<Feed> = listOf()) {
    ac.mdiq.podcini.storage.library.LibraryFolders.connect(uri)
}

suspend fun updateLocalFeed(feed: Feed, progressCB: ((Int, Int)->Unit)? = null) {
    ac.mdiq.podcini.storage.library.LibraryFolders.refresh(coalesce = true)
}

internal data class DocFile(val name: String, val type: String, val uri: Uri, val length: Long, val lastModified: Long)

internal fun readLocalMedia(feed: Feed, file: DocFile): Episode {
    val item = Episode(0L, file.name, null, file.name, file.lastModified, EpisodeState.UNPLAYED.code, feed)
    item.identifier = file.uri.toString()
    item.isAutoDownloadEnabled = false
    val size = file.length
    Logd(TAG) { "createEpisode file.uri: ${file.uri}" }
    item.fillMedia(0, 0, size, file.type, file.uri.toString(), file.uri.toString(), false, 0L, 0, 0)
    try {
        val fileSource = file.uri.toUF().source().buffer()
        val format = peekFileFormat(fileSource)
        CountingSource(fileSource).use { source ->
            when(format) {
                MediaFormat.MP3 -> {
                    val reader = Id3MetadataReader(source)
                    reader.readSource()
                    if (reader.trackNumber != null) item.trackNumber = reader.trackNumber!!
                    item.setDescriptionIfLonger(reader.comment)
                }
                MediaFormat.OGG, MediaFormat.FLAC -> {
                    val reader = VorbisCommentMetadataReader(source)
                    reader.readSource()
                    if (reader.trackNumber != null) item.trackNumber = reader.trackNumber!!
                    item.setDescriptionIfLonger(reader.description)
                }
                else -> LogtFor(TAG, item.id, "Unhandled file type: $format ${file.uri}")
            }
        }
        MediaMetadataRetrieverCompat().use { mmr ->
            val NULL_DATE_PLACEHOLDER = "19040101T000000.000Z"
            try {
                PodciniApp.getAppContext().contentResolver.openFileDescriptor(file.uri, "r")?.use { pfd ->
                    mmr.setDataSource(pfd.fileDescriptor)
                    val dateStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                    if (!dateStr.isNullOrEmpty() && dateStr != NULL_DATE_PLACEHOLDER) {
                        try {
                            item.pubDate = parsePatternTimestampToMillis("yyyyMMdd'T'HHmmss", dateStr) ?: 0L
                        } catch (e: Throwable) {
                            LogsFor(TAG, item.id, "MediaMetadataRetrieverCompat failed: ${e.message}")
                            val date = parseDate(dateStr)
                            if (date != null) item.pubDate = date.toEpochMilliseconds()
                        }
                    }
                    val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    if (!title.isNullOrEmpty()) item.title = title
                    item.artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
                    item.album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
                    item.albumArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty()
                    item.discNumber = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')?.toIntOrNull() ?: 0
                    item.contentKind = if (file.type.startsWith("video/")) "video" else if (feed.audioTypeSetting == Feed.AudioType.MUSIC) "music" else "audio"
                    val durationStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    if (!durationStr.isNullOrBlank()) item.duration = durationStr.toIntOrNull() ?: 30000
                    item.hasEmbeddedPicture = mmr.embeddedPicture != null
                }
            } catch (e: Throwable) {
                LogsFor(TAG, item.id, "MediaMetadataRetrieverCompat failure: ${e.message}")
            }
        }
    } catch (e: Exception) {
        LogsFor(TAG, item.id, "loadMetadata failed: ${file.uri} ${e.message}")
        item.setDescriptionIfLonger(e.message) }
    return item
}
