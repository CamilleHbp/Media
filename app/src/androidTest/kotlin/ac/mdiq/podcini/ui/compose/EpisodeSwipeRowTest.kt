package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class EpisodeSwipeRowTest {
    @Test fun scrollingSwipingCancellationAndDisabledRows() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val deadline = SystemClock.uptimeMillis() + 15000
        while (!AppConfig.isInitialized.value && SystemClock.uptimeMillis() < deadline) Thread.sleep(100)
        assertTrue(AppConfig.isInitialized.value)
        val swipes = AtomicInteger()
        val list = LazyListState()
        val enabled = mutableStateOf(true)
        instrumentation.runOnMainSync {
            activity.setContent {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(vertical = 48.dp)) {
                    items(200, key = { it }, contentType = { "episode" }) { index ->
                        EpisodeSwipeRow(enabled.value, { swipes.addAndGet(if (it) 1 else -1) }) {
                            Box(Modifier.fillMaxWidth().height(120.dp)) { Text("Episode $index") }
                        }
                    }
                }
            }
        }
        instrumentation.waitForIdleSync()
        fun hasEpisode(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.text?.toString() == "Episode 0") return true
            return (0 until node.childCount).any { hasEpisode(node.getChild(it)) }
        }
        val renderDeadline = SystemClock.uptimeMillis() + 10000
        while (!hasEpisode(instrumentation.uiAutomation.rootInActiveWindow) && SystemClock.uptimeMillis() < renderDeadline) {
            SystemClock.sleep(100)
            instrumentation.uiAutomation.clearCache()
        }
        assertTrue("Test list is visible", hasEpisode(instrumentation.uiAutomation.rootInActiveWindow))
        val width = activity.resources.displayMetrics.widthPixels.toFloat()
        val height = activity.resources.displayMetrics.heightPixels.toFloat()
        fun drag(dx: Float, dy: Float, cancel: Boolean = false) {
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, x: Float, y: Float) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            val x = width * .5f
            val y = height * .6f
            send(MotionEvent.ACTION_DOWN, x, y)
            for (step in 1..20) {
                SystemClock.sleep(16)
                send(MotionEvent.ACTION_MOVE, x + dx * step / 20, y + dy * step / 20)
            }
            send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, x + dx, y + dy)
            SystemClock.sleep(250)
            instrumentation.waitForIdleSync()
        }
        try {
            drag(width * .12f, -height * .3f)
            assertEquals("Diagonal scrolling must not swipe", 0, swipes.get())
            instrumentation.runOnMainSync { assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
            drag(width * .42f, 0f)
            assertEquals("Deliberate right swipe", 1, swipes.get())
            drag(-width * .42f, 0f)
            assertEquals("Deliberate left swipe", 0, swipes.get())
            drag(width * .42f, 0f, cancel = true)
            assertEquals("Cancellation must not trigger actions", 0, swipes.get())
            instrumentation.runOnMainSync { enabled.value = false }
            instrumentation.waitForIdleSync()
            drag(width * .42f, 0f)
            assertEquals("Disabled rows must not swipe", 0, swipes.get())
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
