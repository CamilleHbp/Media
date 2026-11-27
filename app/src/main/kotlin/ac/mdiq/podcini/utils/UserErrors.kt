package ac.mdiq.podcini.utils

import ac.mdiq.podcini.R
import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import androidx.annotation.StringRes
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Call explicitly at a failed user operation boundary. Log severity never decides UI behavior. */
enum class UserError(@param:StringRes val title: Int, @param:StringRes val message: Int) {
    Playback(R.string.notice_playback_title, R.string.notice_playback_body),
    Offline(R.string.notice_offline_title, R.string.notice_offline_body),
    Download(R.string.notice_download_title, R.string.notice_download_body),
    FeedRefresh(R.string.notice_refresh_title, R.string.notice_refresh_body),
    AddPodcast(R.string.notice_add_title, R.string.notice_add_body),
    Search(R.string.notice_search_title, R.string.notice_search_body),
    Storage(R.string.notice_storage_title, R.string.notice_storage_body),
    Sync(R.string.notice_sync_title, R.string.notice_sync_body),
    Import(R.string.notice_import_title, R.string.notice_import_body),
    Export(R.string.notice_export_title, R.string.notice_export_body),
    Share(R.string.notice_share_title, R.string.notice_share_body),
    Content(R.string.notice_content_title, R.string.notice_content_body),
    Speech(R.string.notice_speech_title, R.string.notice_speech_body),
    Clip(R.string.notice_clip_title, R.string.notice_clip_body),
    Save(R.string.notice_save_title, R.string.notice_save_body),
    SleepTimer(R.string.notice_sleep_title, R.string.notice_sleep_body),
    ExternalApp(R.string.notice_external_title, R.string.notice_external_body);

    fun report(tag: String, detail: String, cause: Throwable? = null, episodeId: Long? = null, feedId: Long? = null, background: Boolean = false) {
        if (cause is CancellationException) return
        val notice = UserNotice(kind = name, time = System.currentTimeMillis(), episodeId = episodeId, feedId = feedId)
        AppDiagnostics.record("Error", tag, "[${notice.id}] $name episode=$episodeId feed=$feedId: $detail", cause)
        UserErrors.add(notice, interrupt = !background)
    }

    fun report(tag: String, cause: Throwable, detail: String = "") = report(tag, detail, cause)
}

/** One IO worker owns persistence and state transitions, including startup and clear operations. */
object UserErrors {
    private val mutableHistory = MutableStateFlow<List<UserNotice>>(emptyList())
    val history = mutableHistory.asStateFlow()
    private val mutablePending = MutableStateFlow<List<UserNotice>>(emptyList())
    val pending = mutablePending.asStateFlow()
    private val commands = Channel<() -> Unit>(Channel.UNLIMITED)
    private val lastInterruption = mutableMapOf<String, Long>()
    private val json = Json { ignoreUnknownKeys = true }
    private val file by lazy { AtomicFile(File(getAppContext().noBackupFilesDir, "notifications.json")) }

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val saved = json.decodeFromString<List<UserNotice>>(file.readFully().toString(Charsets.UTF_8))
                mutableHistory.value = retainedNotices(saved.filter { notice -> UserError.entries.any { it.name == notice.kind } }, System.currentTimeMillis())
            } catch (_: java.io.FileNotFoundException) {
                // First launch has no history.
            } catch (e: Exception) { Loge("UserErrors", e, "Unable to read notification history") }
            for (command in commands) command()
        }
    }

    fun initialize() = Unit

    internal suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        commands.send { done.complete(Unit) }
        done.await()
    }

    internal fun add(notice: UserNotice, interrupt: Boolean) = submit {
        val (updated, isNew) = recordNotice(mutableHistory.value, notice)
        mutableHistory.value = updated
        val ids = updated.map { it.id }.toSet()
        lastInterruption.keys.retainAll(ids)
        mutablePending.value = mutablePending.value.filter { it.id in ids }
        val grouped = updated.first { it.kind == notice.kind && it.episodeId == notice.episodeId && it.feedId == notice.feedId }
        if (interrupt && mutablePending.value.none { it.id == grouped.id } &&
            (isNew || notice.time - (lastInterruption[grouped.id] ?: 0) >= 10_000)) {
            lastInterruption[grouped.id] = notice.time
            mutablePending.value = (mutablePending.value + grouped).takeLast(3)
        }
    }

    fun acknowledge(id: String) = submit { mutablePending.value = mutablePending.value.filterNot { it.id == id } }

    fun markRead(ids: Set<String>) = submit {
        mutableHistory.value = mutableHistory.value.map { if (it.id in ids) it.copy(read = true) else it }
        mutablePending.value = mutablePending.value.filterNot { it.id in ids }
    }

    fun remove(id: String) = submit {
        mutableHistory.value = mutableHistory.value.filterNot { it.id == id }
        mutablePending.value = mutablePending.value.filterNot { it.id == id }
    }

    fun clear() = submit { mutableHistory.value = emptyList(); mutablePending.value = emptyList(); lastInterruption.clear() }

    fun prune() = submit { mutableHistory.value = retainedNotices(mutableHistory.value, System.currentTimeMillis()) }

    private fun submit(action: () -> Unit) {
        commands.trySend {
            action()
            var stream: java.io.FileOutputStream? = null
            try {
                stream = file.startWrite()
                stream.write(json.encodeToString(mutableHistory.value).toByteArray(Charsets.UTF_8))
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                Loge("UserErrors", e, "Unable to save notification history")
            }
        }
    }
}
