package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.config.CHANNEL_ID
import ac.mdiq.podcini.config.NotificationIds
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/** WorkManager owns notification removal, including cancellation and process recovery. */
class LibraryFolderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo() = foreground(LibraryScanProgress())

    private fun foreground(progress: LibraryScanProgress) = ForegroundInfo(
        0x70000000 or (id.hashCode() and 0x0fffffff), scanNotification(ac.mdiq.podcini.PodciniApp.getAppContext(), progress),
        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result = coroutineScope {
        AppConfig.awaitInitialized()
        try {
            val initial = getForegroundInfo()
            setForeground(initial)
            var updates: Job? = null
            try {
                LibraryFolders.scanAll {
                    updates = launch {
                        LibraryFolders.progress.filter { it.active }.sample(500).collect {
                            // Updating progress must not request another foreground-service start.
                            applicationContext.getSystemService(android.app.NotificationManager::class.java)
                                .notify(initial.notificationId, scanNotification(applicationContext, it))
                        }
                    }
                }
                Result.success()
            } finally {
                withContext(NonCancellable) { updates?.cancelAndJoin() }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { Result.retry() }
    }
}

internal fun scanNotification(context: Context, progress: LibraryScanProgress): Notification {
    val discovering = progress.phase == "discovering"
    val title = when (progress.phase) {
        "discovering" -> context.getString(R.string.folders_scan_notification_finding, progress.mediaTotal)
        "indexing" -> context.getString(R.string.folders_scan_notification_progress, progress.mediaDone, progress.mediaTotal)
        else -> context.getString(R.string.folders_scan_waiting)
    }
    val counts = if (discovering) context.getString(R.string.folders_scan_found, progress.foldersTotal, progress.mediaTotal)
        else context.getString(R.string.folders_scan_counts, progress.foldersDone, progress.foldersTotal, progress.mediaDone, progress.mediaTotal)
    val text = buildList {
        if (progress.active) {
            add(context.getString(R.string.folders_scan_connections, progress.rootsDone, progress.rootsTotal))
            add(counts)
            if (progress.current.isNotBlank()) add(progress.current)
            if (progress.issues > 0) add(context.resources.getQuantityString(R.plurals.folders_scan_issues, progress.issues, progress.issues))
        }
    }.joinToString("\n")
    val intent = Intent(context, MainActivity::class.java)
        .putExtra("shortcut_route", "LibraryFolders")
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    return NotificationCompat.Builder(context, CHANNEL_ID.library_scans.name)
        .setSmallIcon(R.drawable.ic_notification_sync)
        .setContentTitle(title)
        .setContentText(if (progress.active) counts.replace('\n', ' ') else title)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(PendingIntent.getActivity(context, NotificationIds.scanning_library, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .setProgress(progress.mediaTotal, progress.mediaDone, progress.phase != "indexing" || progress.mediaTotal == 0)
        .setOnlyAlertOnce(true).setSilent(true).setShowWhen(false)
        .setOngoing(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .build()
}
