package ac.mdiq.podcini.sourcing.download

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.CHANNEL_ID
import ac.mdiq.podcini.config.NotificationIds
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.AppAttribs
import ac.mdiq.podcini.storage.model.Episode
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** The persisted pending IDs are authoritative; transfer progress alone cannot represent a queue. */
object DownloadQueue {
    data class Entry(val id: Long, val url: String, val title: String, val progress: Int?)
    val entries = MutableStateFlow<List<Entry>>(emptyList())
    private val active = ConcurrentHashMap<Long, Downloader>()
    private var started = false

    @Synchronized fun start() {
        if (started) return
        started = true
        refresh()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            Downloader.downloadStatesFlow.collect { refresh() }
        }
    }

    fun pendingIds(): Set<Long> = realm.query(AppAttribs::class).first().find()?.episodeIdsToDownload?.toSet().orEmpty()

    @Synchronized fun refresh() {
        val ids = pendingIds()
        val media = if (ids.isEmpty()) emptyList() else realm.query(Episode::class, "id IN $0", ids).find().toList()
        entries.value = media.mapNotNull { episode ->
            val url = episode.downloadUrl ?: return@mapNotNull null
            val status = Downloader.downloadStatesFlow.value[url]
            Entry(episode.id, url, episode.title.orEmpty(),
                if (active.containsKey(episode.id)) {
                    if (status?.state == DownloadStatus.State.RUNNING.code) status.progress.coerceIn(0, 100) else 0
                } else null)
        }
        val context = getAppContext()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (entries.value.isEmpty()) manager.cancel(NotificationIds.downloading)
        else try { manager.notify(NotificationIds.downloading, notification()) } catch (_: SecurityException) {
            // Queue state remains available in the app when notification permission is denied.
        }
    }

    fun begin(id: Long, downloader: Downloader): Boolean {
        active[id] = downloader
        if (id !in pendingIds()) { active.remove(id); downloader.cancel(); return false }
        refresh()
        return true
    }

    fun finish(id: Long) { active.remove(id); refresh() }
    fun cancel(id: Long) { active[id]?.cancel(); refresh() }
    fun cancelAll() { active.values.forEach { it.cancel() }; refresh() }

    fun notification(): Notification {
        val context = getAppContext()
        val queue = entries.value
        val running = queue.filter { it.progress != null }
        val waiting = queue.size - running.size
        val summary = context.getString(R.string.download_queue_summary, running.size, waiting)
        val lines = queue.sortedBy { it.progress == null }.take(8).map {
            if (it.progress == null) context.getString(R.string.download_queue_waiting_item, it.title)
            else context.getString(R.string.download_queue_progress_item, it.title, it.progress)
        }
        val style = NotificationCompat.InboxStyle().setSummaryText(summary)
        lines.forEach { style.addLine(it) }
        val open = PendingIntent.getActivity(context, NotificationIds.downloading, Intent(context, MainActivity::class.java)
            .putExtra("shortcut_route", "DownloadQueue")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(context, CHANNEL_ID.downloading.name)
            .setContentTitle(context.getString(R.string.download_queue_title))
            .setContentText(summary).setStyle(style).setContentIntent(open)
            .apply { if (running.isNotEmpty()) setProgress(100, running.first().progress ?: 0, running.first().progress == 0) }
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setSmallIcon(R.drawable.ic_notification_sync)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
    }
}
