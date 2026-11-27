package ac.mdiq.podcini.storage.database

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException

internal data class QueueSaveChoice(val name: String?, val temporary: Boolean = true)
internal class QueueSwitchRequest(val origin: String) {
    val answer = CompletableDeferred<QueueSaveChoice?>()
}

internal val queueDialogHosts = java.util.concurrent.atomic.AtomicInteger()
internal val pendingQueueSwitch = MutableStateFlow<QueueSwitchRequest?>(null)

/** Snapshot installation serializes requests. Cancelling the dialog also stops the pending playback action. */
internal suspend fun askBeforeQueueSwitch(origin: String): QueueSaveChoice {
    val request = QueueSwitchRequest(origin)
    pendingQueueSwitch.value = request
    val context = ac.mdiq.podcini.PodciniApp.getAppContext()
    val manager = androidx.core.app.NotificationManagerCompat.from(context)
    val notify = queueDialogHosts.get() == 0 && manager.areNotificationsEnabled() &&
        (android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED)
    try {
        if (notify) {
            val open = android.content.Intent(context, ac.mdiq.podcini.activity.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val action = android.app.PendingIntent.getActivity(context, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE)
            val notification = androidx.core.app.NotificationCompat.Builder(context, ac.mdiq.podcini.config.CHANNEL_ID.user_action.name)
                .setSmallIcon(ac.mdiq.podcini.R.drawable.ic_notifications)
                .setContentTitle(context.getString(ac.mdiq.podcini.R.string.browse_save_prompt))
                .setContentText(context.getString(ac.mdiq.podcini.R.string.browse_switch_open))
                .setContentIntent(action).setAutoCancel(true).build()
            manager.notify("queue-switch", 1, notification)
        }
        return request.answer.await() ?: throw CancellationException("Queue switch cancelled")
    } finally {
        if (notify) manager.cancel("queue-switch", 1)
        pendingQueueSwitch.compareAndSet(request, null)
    }
}
