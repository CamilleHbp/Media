package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.compose.PodciniTheme
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class QueueBrowsingUiTest {
    @Test fun reorderFromHandleAndConfirmQueueSwitch() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val ui = inst.uiAutomation
        fun find(label: String, node: AccessibilityNodeInfo? = ui.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (i in 0 until node.childCount) find(label, node.getChild(i))?.let { return it }
            return null
        }
        fun await(message: String, predicate: () -> Boolean) {
            val until = android.os.SystemClock.elapsedRealtime() + 15000
            while (android.os.SystemClock.elapsedRealtime() < until) {
                ui.clearCache()
                if (predicate()) return
                Thread.sleep(80)
            }
            fail(message)
        }
        fun node(label: String): AccessibilityNodeInfo {
            await(label) { find(label) != null }
            return find(label)!!
        }
        fun tap(label: String) {
            var target = node(label)
            while (!target.isClickable && target.parent != null) target = target.parent
            assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val listId = getEntityId()
        val ids = List(4) { getEntityId() }
        try {
            await("App initialized") { AppConfig.isInitialized.value }
            realm.writeBlocking {
                copyToRealm(PlayQueue().apply { id = listId; name = "Arrange" })
                ids.forEachIndexed { index, media ->
                    copyToRealm(Episode().apply { id = media; title = "Track $index" })
                    copyToRealm(QueueEntry().apply { id = getEntityId(); queueId = listId; episodeId = media; position = (index + 1L) * QUEUE_POSITION_DELTA })
                }
            }
            inst.runOnMainSync { activity.setContent { PodciniTheme { PlaylistScreen(listId) } } }
            tap(context.getString(R.string.playlist_edit_order))
            fun handle(index: Int) = Rect().also { node(context.getString(R.string.browse_drag_item, "Track $index")).getBoundsInScreen(it) }
            val from = handle(0)
            val to = handle(2)
            ui.executeShellCommand("input swipe ${from.centerX()} ${from.centerY()} ${to.centerX()} ${to.centerY()} 550").use {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
            }
            await("Six-dot drag persists new order") {
                realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", listId).find().map { it.episodeId } ==
                    listOf(ids[1], ids[2], ids[0], ids[3])
            }
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            node(context.getString(R.string.playlist_play))
            assertNull(find(context.getString(R.string.browse_drag_item, "Track 0")))
            runBlocking {
                val answer = async(Dispatchers.IO) { askBeforeQueueSwitch("My session") }
                val add = context.getString(R.string.queue_switch_add)
                val replace = context.getString(R.string.replace)
                val left = Rect().also { node(add).getBoundsInScreen(it) }
                val right = Rect().also { node(replace).getBoundsInScreen(it) }
                assertTrue(left.centerX() < right.centerX())
                tap(add)
                assertEquals(QueueSwitchChoice.ADD, withTimeout(5000) { answer.await() })
            }
        } finally {
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId == $0", listId).find())
                delete(query(PlayQueue::class, "id == $0", listId).find())
                delete(query(Episode::class, "id IN $0", ids).find())
            }
            inst.runOnMainSync { activity.finish() }
        }
    }
}
