package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NavigationShortcutUiTest {
    @Test fun optionalShortcutAndRepeatedNavigationReachTheirRoots() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
        fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow, descriptionOnly: Boolean = false): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && ((!descriptionOnly && node.text?.toString() == text) || node.contentDescription?.toString() == text)) return node
            for (i in 0 until node.childCount) find(text, node.getChild(i), descriptionOnly)?.let { return it }
            return null
        }
        fun await(message: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 20000
            while (System.currentTimeMillis() < deadline) {
                instrumentation.uiAutomation.clearCache()
                // A catalogue update prompt can cover the test activity on foreground entry.
                instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button2")
                    ?.firstOrNull { it.text?.toString()?.uppercase() in listOf("LATER", "PLUS TARD") }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (condition()) return
                Thread.sleep(100)
            }
            fun describe(node: AccessibilityNodeInfo?): String = if (node == null) "<no active window>" else
                "${node.text} | ${node.contentDescription}\n" + (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
            fail(message + "\n" + describe(instrumentation.uiAutomation.rootInActiveWindow))
        }
        fun click(text: String, longPress: Boolean = false, primaryTab: Boolean = false) {
            await("Visible control: $text") { find(text, descriptionOnly = primaryTab) != null }
            val bounds = android.graphics.Rect()
            find(text, descriptionOnly = primaryTab)!!.getBoundsInScreen(bounds)
            val down = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
                event.recycle()
                if (longPress && action == android.view.MotionEvent.ACTION_DOWN) Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 700)
            }
            instrumentation.waitForIdleSync()
        }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("Application initialized") { AppConfig.isInitialized.value }
        val saved = appPrefsFlow!!.value.libraryBrowsePreferences
        val strings = ac.mdiq.podcini.PodciniApp.getAppContext()
        val target = LibraryDestination("tag", tag = "Shortcut fixture/Target")
        try {
            runBlocking { updateLibraryPreferences { it.copy(navigationShortcut = LibraryPin("prior", "Quick access fixture", target),
                navigationPins = emptyList(), navigationOrder = listOf("listen", "pin:prior", "library", "search")) } }
            main {
                selectPrimary(Music, resetToRoot = true)
                selectPrimary(Podcasts, resetToRoot = true)
                selectPrimary(Listen, resetToRoot = true)
            }
            fun label(id: Int) = strings.getString(id)
            val music = label(R.string.library_music)
            val podcasts = label(R.string.library_podcasts)
            val albums = label(R.string.browse_albums)
            val library = label(R.string.library)
            await("Four primary destinations") { listOf(music, podcasts, label(R.string.archive_listen), label(R.string.archive_search)).all { find(it) != null } }
            assertNull(find("Quick access fixture"))
            fun checkTools(action: Int) {
                click(label(R.string.archive_more_library))
                await("Browse action available") { find(label(action)) != null }
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            }
            click(music, primaryTab = true)
            click(albums)
            checkTools(R.string.browse_grid_view)
            click(podcasts, primaryTab = true)
            await("Podcast root") { find(label(R.string.library_add)) != null }
            click(music, primaryTab = true)
            checkTools(R.string.browse_grid_view)
            click(label(R.string.ui_open_drawer))
            click(library)
            click("Quick access fixture")
            await("Shortcut opens its folder") { find("Target") != null }
            click(podcasts, primaryTab = true)
            await("Podcasts resumes outside Library") { find(label(R.string.library_add)) != null && find("Target") == null }
            click(music, primaryTab = true)
            checkTools(R.string.browse_grid_view)
            click(music, primaryTab = true)
            await("Music root restored") { find(label(R.string.library_add)) != null && find("Target") == null }
            checkTools(R.string.archive_sort)
            assertNull(find("Target"))
            val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            java.io.File(context.getExternalFilesDir(null), "navigation-four.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            screenshot.recycle()
            click(podcasts, primaryTab = true)
            main { navTo(Logs) }
            val logTabs = listOf(R.string.downloads_label, R.string.logs_shares, R.string.logs_deletions).map(::label)
            await("Log categories have visible labels") { logTabs.all { find(it) != null } }
            main { selectPrimary(Library) }
            click(music, primaryTab = true)
            click(podcasts, primaryTab = true)
            await("Podcasts retains its previous screen") { logTabs.all { find(it) != null } }
            click(podcasts, primaryTab = true)
            await("Repeating Podcasts returns to its root") { find(label(R.string.library_add)) != null && find(logTabs.first()) == null }
            main { navTo(Logs) }
            for (tab in logTabs.reversed()) {
                click(tab)
                await("Selected log category: $tab") {
                    generateSequence(find(tab)) { it.parent }.any { it.isSelected }
                }
            }
        } finally {
            realm.writeBlocking { query(AppPrefs::class).first().find()!!.libraryBrowsePreferences = saved }
            main { activity.finish() }
        }
    }
}
