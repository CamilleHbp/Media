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

class EpisodeScrollPerformanceTest {
    @Test fun scrollRealEpisodeRows() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val deadline = SystemClock.uptimeMillis() + 15000
        while (!AppConfig.isInitialized.value && SystemClock.uptimeMillis() < deadline) Thread.sleep(100)
        assertTrue(AppConfig.isInitialized.value)
        val list = LazyListState()
        val episodes = List(826) { index -> ac.mdiq.podcini.storage.model.Episode().apply {
            id = 900000L + index
            title = "Episode $index — La matinée est tienne, entretien et actualités"
            downloadUrl = "https://example.invalid/episode-$index.mp3"
            duration = 3600000
        } }
        instrumentation.runOnMainSync { activity.setContent { EpisodeLazyColumn(episodes, lazyListState = list) } }
        instrumentation.waitForIdleSync()
        fun hasEpisode(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.text?.toString()?.startsWith("Episode 0") == true) return true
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
        val frames = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val handlerThread = android.os.HandlerThread("scroll-frame-metrics").apply { start() }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            frames.add(metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION))
        }
        instrumentation.runOnMainSync { activity.window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(handlerThread.looper)) }
        try {
            repeat(15) { drag(width * .04f, -height * .45f) }
            instrumentation.runOnMainSync { assertTrue("Real list scrolled", list.firstVisibleItemIndex > 20) }
            val ordered = synchronized(frames) { frames.sorted() }
            assertTrue(ordered.isNotEmpty())
            val report = "frames=${ordered.size} p50Ms=${ordered[ordered.size / 2] / 1e6} p95Ms=${ordered[(ordered.size * .95).toInt()] / 1e6} over32Ms=${ordered.count { it > 32000000 }}"
            android.util.Log.i("EpisodeScrollPerf", report)
            java.io.File(context.getExternalFilesDir(null), "scroll-performance.txt").writeText(report)
        } finally {
            instrumentation.runOnMainSync { activity.window.removeOnFrameMetricsAvailableListener(listener); activity.finish() }
            handlerThread.quitSafely()
        }
    }
}
