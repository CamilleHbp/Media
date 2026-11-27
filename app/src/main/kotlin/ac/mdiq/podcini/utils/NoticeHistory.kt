package ac.mdiq.podcini.utils

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class UserNotice(
    val id: String = UUID.randomUUID().toString(),
    val kind: String,
    val time: Long,
    val episodeId: Long? = null,
    val feedId: Long? = null,
    val read: Boolean = false,
    val occurrences: Int = 1
)

internal const val NOTICE_RETENTION_MS = 30L * 24 * 60 * 60 * 1000
internal const val NOTICE_GROUP_MS = 5L * 60 * 1000

internal fun retainedNotices(notices: List<UserNotice>, now: Long): List<UserNotice> =
    notices.filter { now - it.time < NOTICE_RETENTION_MS }.sortedByDescending { it.time }.take(50)

/** Same problem on the same item is one row, without repeated interruption during a retry burst. */
internal fun recordNotice(notices: List<UserNotice>, notice: UserNotice): Pair<List<UserNotice>, Boolean> {
    val retained = retainedNotices(notices, notice.time)
    val previous = retained.firstOrNull {
        it.kind == notice.kind && it.episodeId == notice.episodeId && it.feedId == notice.feedId &&
            notice.time - it.time in 0..NOTICE_GROUP_MS
    }
    if (previous != null) {
        val grouped = previous.copy(time = notice.time, occurrences = previous.occurrences + 1)
        return retainedNotices(retained.map { if (it.id == previous.id) grouped else it }, notice.time) to false
    }
    return retainedNotices(listOf(notice) + retained, notice.time) to true
}
