package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.sourcing.download.*
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Run on an offline emulator: requests must remain constrained while the queue is inspected. */
class DownloadQueueUiTest {
    @Test fun waitingItemsAndNotificationSurviveIndividualCancellation() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        fun await(message: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 15000
            while (System.currentTimeMillis() < deadline) {
                if (condition()) return
                Thread.sleep(100)
            }
            fail(message)
        }
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("Initialized") { AppConfig.isInitialized.value }
        val episodes = listOf("Morning listening", "A conversation about cities", "The next chapter").map { title ->
            Episode().apply { id = getEntityId(); this.title = title; duration = 1800000; downloadUrl = "https://example.invalid/$id.mp3" }
        }
        realm.writeBlocking { episodes.forEach { copyToRealm(it) } }
        try {
            EpisodeAdrDLManager.manager.downloadNow(episodes, true)
            await("All three waiting") { DownloadQueue.entries.value.count { it.progress == null && it.id in episodes.map { e -> e.id } } == 3 }
            assertTrue(episodes.all { EpisodeAdrDLManager.manager.isDownloading(it.downloadUrl!!) })
            val fake = object : Downloader(runBlocking { DownloadRequest.requestFor(episodes.first()).build() }) {}
            assertTrue(DownloadQueue.begin(episodes.first().id, fake))
            Downloader.downloadStatesFlow.value = Downloader.downloadStatesFlow.value + (episodes.first().downloadUrl!! to DownloadStatus(DownloadStatus.State.RUNNING.code, 35))
            DownloadQueue.refresh()
            assertEquals(context.getString(R.string.download_queue_summary, 1, 2), DownloadQueue.notification().extras.getString(Notification.EXTRA_TEXT))
            fun find(label: String, node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.contentDescription?.toString() == label) return node
                for (i in 0 until node.childCount) find(label, node.getChild(i))?.let { return it }
                return null
            }
            DownloadQueue.notification().contentIntent.send()
            val cancelActive = context.getString(R.string.episode_download_cancel, episodes.first().title)
            await("Notification opens the download queue") {
                inst.uiAutomation.clearCache()
                find(cancelActive) != null
            }
            val queueImage = checkNotNull(inst.uiAutomation.takeScreenshot())
            File(context.getExternalFilesDir(null), "download-queue-screen.png").outputStream().use {
                queueImage.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            queueImage.recycle()
            inst.runOnMainSync {
                activity.setContent {
                    PodciniTheme { Surface(color = MaterialTheme.colorScheme.surface) {
                        val queue by DownloadQueue.entries.collectAsStateWithLifecycle()
                        Column {
                            episodes.forEach { episode ->
                                val entry = queue.firstOrNull { it.id == episode.id }
                                ArchiveEpisodeRow(episode, ac.mdiq.podcini.ui.actions.ActionButton(episode), false, false, false, false, false,
                                    StatusRowMode.Tags, true, entry?.progress, {}, {}, null, downloadQueued = entry != null && entry.progress == null)
                            }
                        }
                    } }
                }
            }
            val label = context.getString(R.string.download_queue_cancel_waiting, episodes[1].title)
            await("Waiting action visible") { inst.uiAutomation.clearCache(); find(label) != null }
            inst.waitForIdleSync(); Thread.sleep(700)
            val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
            File(context.getExternalFilesDir(null), "download-queue.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            inst.uiAutomation.executeShellCommand("cmd statusbar expand-notifications").close()
            Thread.sleep(1000)
            val notificationBitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
            File(context.getExternalFilesDir(null), "download-queue-notification.png").outputStream().use { notificationBitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            notificationBitmap.recycle()
            inst.uiAutomation.executeShellCommand("cmd statusbar collapse").close()
            await("Waiting action visible after notification shade closes") { inst.uiAutomation.clearCache(); find(label) != null }
            var node = checkNotNull(find(label))
            while (!node.isClickable && node.parent != null) node = node.parent
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await("Only the selected waiting item removed") { episodes[1].id !in DownloadQueue.pendingIds() }
            assertFalse(EpisodeAdrDLManager.manager.isDownloading(episodes[1].downloadUrl!!))
            assertTrue(EpisodeAdrDLManager.manager.isDownloading(episodes[2].downloadUrl!!))
            assertEquals(context.getString(R.string.download_queue_summary, 1, 1), DownloadQueue.notification().extras.getString(Notification.EXTRA_TEXT))
            runBlocking { EpisodeAdrDLManager.manager.cancel(episodes.first()) }
            assertTrue(fake.cancelled)
            assertEquals(context.getString(R.string.download_queue_summary, 0, 1), DownloadQueue.notification().extras.getString(Notification.EXTRA_TEXT))
            DownloadQueue.finish(episodes.first().id)
        } finally {
            episodes.forEach { runBlocking { EpisodeAdrDLManager.manager.cancel(it) } }
            inst.runOnMainSync { activity.setContent {}; activity.finish() }
            realm.writeBlocking { delete(query(Episode::class, "id IN $0", episodes.map { it.id }).find()) }
            DownloadQueue.refresh()
        }
    }
}
