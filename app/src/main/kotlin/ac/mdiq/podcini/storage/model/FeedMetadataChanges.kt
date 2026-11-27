package ac.mdiq.podcini.storage.model

/** Mirrors updateFromOther's merge policy, without copying an entity or assigning unchanged values. */
fun Episode.hasFeedMetadataChanges(other: Episode, includeState: Boolean, includeDuration: Boolean): Boolean {
    if (identifier != other.identifier || (other.title != null && title != other.title) || aiContent != other.aiContent ||
        (other.link != null && link != other.link) || (other.pubDate != 0L && pubDate != other.pubDate) ||
        downloadUrl != other.downloadUrl || (other.size > 0 && size != other.size) ||
        (includeDuration && other.duration > 0 && duration <= 0) || (other.mimeType != null && mimeType != other.mimeType) ||
        (!other.paymentLink.isNullOrBlank() && paymentLink != other.paymentLink) ||
        (other.podcastIndexChapterUrl != null && podcastIndexChapterUrl != other.podcastIndexChapterUrl) ||
        (other.viewCount > 0 && viewCount != other.viewCount) || (other.likeCount > 0 && likeCount != other.likeCount) ||
        (!other.description.isNullOrEmpty() && (description == null || description!!.length < other.description!!.length))) return true
    if (other.images.isNotEmpty() && (images.size != other.images.size || images.indices.any { i ->
        val a = images[i]; val b = other.images[i]
        a.href != b.href || a.alt != b.alt || a.aspectRatio != b.aspectRatio || a.width != b.width || a.height != b.height || a.type != b.type || a.purpose != b.purpose
    })) return true
    if (other.transcriptMetas.isNotEmpty() && transcriptMetas.toList() != other.transcriptMetas.toList()) return true
    if (other.chapters.isNotEmpty() && (chapters.size != other.chapters.size || chapters.indices.any { i ->
        val a = chapters[i]; val b = other.chapters[i]
        a.start != b.start || a.title != b.title || a.link != b.link || a.imageUrl != b.imageUrl || a.chapterId != b.chapterId
    })) return true
    return includeState && (rating != other.rating || playState != other.playState || playStateSetTime != other.playStateSetTime ||
        position != other.position || playedPosition != other.playedPosition || playbackCompletionTime != other.playbackCompletionTime ||
        playedDuration != other.playedDuration || hasEmbeddedPicture != other.hasEmbeddedPicture || lastPlayedTime != other.lastPlayedTime || isAutoDownloadEnabled != other.isAutoDownloadEnabled)
}
