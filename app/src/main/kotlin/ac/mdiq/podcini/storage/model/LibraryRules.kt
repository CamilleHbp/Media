package ac.mdiq.podcini.storage.model

/** Namespace and hierarchy boundaries are significant: science never matches science-fiction. */
fun tagMatches(tag: String, filter: String, descendants: Boolean = true): Boolean {
    return storedTagMatches(libraryTagPath(tag), libraryTagPath(filter), descendants)
}

fun storedTagMatches(tag: String, filter: String, descendants: Boolean = true): Boolean {
    val value = decodeTagSegments(tag) ?: return false
    val query = decodeTagSegments(filter) ?: return false
    return value.size >= query.size && (descendants || value.size == query.size) &&
        query.indices.all { value[it].lowercase(java.util.Locale.ROOT) == query[it].lowercase(java.util.Locale.ROOT) }
}

fun tagParents(tag: String): List<String> {
    val parts = decodeTagSegments(tag) ?: return emptyList()
    return parts.indices.map { encodeTagSegments(parts.take(it + 1)) }
}

enum class ListeningRepeatMode {
    OFF, ALL, ONE;

    fun next(): ListeningRepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }

    companion object {
        fun from(repeatQueue: Boolean, repeatItem: Boolean): ListeningRepeatMode = when {
            repeatItem -> ONE
            repeatQueue -> ALL
            else -> OFF
        }
    }
}

/** Pure ordering policy shared by the player and the upcoming preview. */
fun nextListeningId(ids: List<Long>, current: Long?, repeat: Boolean): Long? {
    if (ids.isEmpty()) return null
    val index = ids.indexOf(current)
    return ids.getOrNull(index + 1) ?: ids.firstOrNull()?.takeIf { repeat }
}
