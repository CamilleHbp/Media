package ac.mdiq.podcini.utils

import ac.mdiq.podcini.R
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.ui.screens.*

class NotificationDeliveryTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun waitFor(message: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < until) {
            if (condition()) return
            Thread.sleep(80)
        }
        fail(message)
    }

    private fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
        for (index in 0 until node.childCount) find(text, node.getChild(index))?.let { return it }
        return null
    }

    private fun click(text: String) {
        waitFor("Visible control: $text") { find(text)?.isVisibleToUser == true }
        val bounds = android.graphics.Rect()
        find(text)!!.getBoundsInScreen(bounds)
        val down = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
    }

    private fun showsLogAttachment(node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): Boolean {
        if (node == null) return false
        if (node.isVisibleToUser && node.text?.toString()?.contains("podcini-logs-") == true) return true
        return (0 until node.childCount).any { showsLogAttachment(node.getChild(it)) }
    }

    private fun capture(name: String) {
        val prefix = InstrumentationRegistry.getArguments().getString("notificationReview") ?: return
        instrumentation.waitForIdleSync()
        Thread.sleep(600)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "$prefix-$name.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun userErrorOpensHistoryAndTheAndroidShareChooser() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("Application initialized") { AppConfig.isInitialized.value }
        runBlocking { UserErrors.clear(); UserErrors.flush() }
        instrumentation.runOnMainSync {
            ac.mdiq.podcini.ui.compose.commonConfirms.clear()
            ac.mdiq.podcini.ui.compose.commonMessage = null
            selectPrimary(Listen, resetToRoot = true)
            psState = PSState.Hidden
        }
        UserError.Download.report("UiTest", "Background fixture", background = true)
        runBlocking { UserErrors.flush() }
        assertTrue(UserErrors.pending.value.isEmpty())
        UserError.Storage.report("UiTest", "User requested folder is inaccessible")
        waitFor("Friendly error snackbar") { find(activity.getString(R.string.notice_view)) != null }
        capture("snackbar")
        click(activity.getString(R.string.notice_view))
        waitFor("Notification center opens") { backStack.lastOrNull() == Notifications }
        waitFor("Recovery action is visible") { find(activity.getString(R.string.notice_open_storage)) != null }
        waitFor("New error is labeled") { find(activity.getString(R.string.notice_new)) != null }
        capture("history")
        click(activity.getString(R.string.notice_open_storage))
        waitFor("Storage settings opens") { ac.mdiq.podcini.ui.screens.prefscreens.pfBackStack.lastOrNull() == ac.mdiq.podcini.ui.screens.prefscreens.PFNav.NetworkStorage }
        instrumentation.runOnMainSync { navTo(Diagnostics) }
        waitFor("Share logs control") { find(activity.getString(R.string.diagnostics_share)) != null }
        capture("diagnostics")
        click(activity.getString(R.string.diagnostics_share))
        waitFor("Android chooser shows the log attachment") { showsLogAttachment() }
        capture("share")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitFor("Returned from chooser") { find(activity.getString(R.string.diagnostics_save)) != null }
        click(activity.getString(R.string.diagnostics_save))
        waitFor("Android document picker opens") { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()?.contains("documentsui") == true }
        capture("save")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        runBlocking { UserErrors.clear(); UserErrors.flush() }
        instrumentation.runOnMainSync { navTo(Notifications) }
        waitFor("Empty history") { find(activity.getString(R.string.notice_empty_title)) != null }
        capture("empty")
    }

    @Test fun errorsAndDiagnosticsHaveSeparateDeliveryAndPersistence() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        UserErrors.clear()
        UserErrors.flush()
        AppDiagnostics.clear()
        Logt("DeliveryTest", "Routine refresh completed")
        Loge("DeliveryTest", IllegalStateException("token=do-not-export-this"), "Recoverable internal failure")
        val file = AppDiagnostics.snapshot()
        assertTrue(file.readText().contains("IllegalStateException"))
        assertFalse(file.readText().contains("do-not-export-this"))
        assertTrue(UserErrors.history.value.isEmpty())
        assertTrue(UserErrors.pending.value.isEmpty())

        UserError.Sync.report("DeliveryTest", "Background task failed", background = true)
        UserErrors.flush()
        assertEquals(1, UserErrors.history.value.size)
        assertTrue(UserErrors.pending.value.isEmpty())

        UserError.Playback.report("DeliveryTest", "Technical decoder failure", cause = IllegalStateException("decoder-code=123"))
        UserErrors.flush()
        assertEquals(2, UserErrors.history.value.size)
        assertEquals(1, UserErrors.pending.value.size)
        UserError.Playback.report("DeliveryTest", "Technical decoder failure repeated")
        UserErrors.flush()
        assertEquals(2, UserErrors.history.value.size)
        assertEquals(2, UserErrors.history.value.first().occurrences)
        assertEquals(1, UserErrors.pending.value.size)

        val saved = File(context.noBackupFilesDir, "notifications.json").readText()
        assertFalse(saved.contains("decoder-code"))
        assertFalse(saved.contains("Technical"))
        assertEquals(UserErrors.history.value, Json.decodeFromString<List<UserNotice>>(saved))
        UserErrors.markRead(UserErrors.history.value.map { it.id }.toSet())
        UserErrors.flush()
        assertTrue(UserErrors.history.value.all { it.read })
        assertTrue(UserErrors.pending.value.isEmpty())

        val snapshot = AppDiagnostics.snapshot()
        val uri = FileProvider.getUriForFile(context, context.getString(R.string.provider_authority), snapshot)
        val exported = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        assertTrue(exported.contains("decoder-code=123"))
        assertEquals(snapshot.readText(), exported)

        // Exercise the same content-resolver write used by Save to file, including truncation.
        snapshot.writeText("Old content that must be replaced")
        AppDiagnostics.export(uri)
        val savedExport = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        assertTrue(savedExport.contains("decoder-code=123"))
        assertFalse(savedExport.contains("Old content that must be replaced"))
        assertFalse(savedExport.contains("do-not-export-this"))

        UserErrors.clear()
        UserErrors.flush()
        assertEquals("[]", File(context.noBackupFilesDir, "notifications.json").readText())
        assertTrue(AppDiagnostics.snapshot().readText().contains("Technical decoder failure"))
        AppDiagnostics.clear()
    }

    @Test fun notificationsOutsideTheViewportStayUnread() {
        val context = instrumentation.targetContext
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("Application initialized") { AppConfig.isInitialized.value }
        runBlocking { UserErrors.clear(); UserErrors.flush() }
        repeat(20) { UserError.Sync.report("VisibilityTest", "Background fixture", feedId = -100L - it, background = true) }
        runBlocking { UserErrors.flush() }
        instrumentation.runOnMainSync {
            ac.mdiq.podcini.ui.compose.commonConfirms.clear()
            ac.mdiq.podcini.ui.compose.commonMessage = null
            psState = PSState.Hidden
            selectPrimary(Listen, resetToRoot = true)
            navTo(Notifications)
        }
        waitFor("Visible notifications are read") { UserErrors.history.value.any { it.read } }
        assertTrue("Unseen notifications must stay unread", UserErrors.history.value.any { !it.read })
        runBlocking { UserErrors.clear(); UserErrors.flush() }
    }
}
