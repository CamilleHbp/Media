package ac.mdiq.podcini.ui.screens.prefscreens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.compose.PodciniTheme
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SettingsControlsUiTest {
    @Test fun numericDraftsShortcutCheckboxesAndCleanupChoicesPersistOnlyOnSave() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        fun find(label: String, node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (i in 0 until node.childCount) find(label, node.getChild(i))?.let { return it }
            return null
        }
        fun control(label: String): AccessibilityNodeInfo? {
            var node = find(label) ?: return null
            while (node.className?.toString() != "android.widget.Button" && !node.isClickable && node.parent != null) node = node.parent
            return node
        }
        fun editable(node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && node.isEditable) return node
            for (i in 0 until node.childCount) editable(node.getChild(i))?.let { return it }
            return null
        }
        fun capture(name: String) {
            inst.waitForIdleSync()
            Thread.sleep(400)
            val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
            java.io.File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        fun await(message: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 15000
            while (System.currentTimeMillis() < deadline) {
                inst.uiAutomation.clearCache()
                inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button2")
                    ?.firstOrNull { it.text?.toString()?.uppercase() in listOf("LATER", "PLUS TARD") }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (condition()) return
                Thread.sleep(100)
            }
            capture("settings-controls-failure")
            fun dump(node: AccessibilityNodeInfo?) {
                if (node == null) return
                android.util.Log.e("SettingsControlsUiTest", "${node.className}: ${node.text} / ${node.contentDescription}, enabled=${node.isEnabled}, clickable=${node.isClickable}, editable=${node.isEditable}")
                for (i in 0 until node.childCount) dump(node.getChild(i))
            }
            dump(inst.uiAutomation.rootInActiveWindow)
            fail(message)
        }
        fun click(label: String) {
            await("Control visible: $label") { control(label)?.let { it.isEnabled && it.isClickable } == true }
            assertTrue("Click: $label", control(label)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            inst.waitForIdleSync()
        }
        fun scroll(node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): Boolean {
            if (node == null) return false
            if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
            for (i in 0 until node.childCount) if (scroll(node.getChild(i))) return true
            return false
        }
        fun reveal(label: String) {
            repeat(12) {
                inst.uiAutomation.clearCache()
                if (find(label) != null) return
                scroll()
                Thread.sleep(200)
            }
            fail("Setting visible after scrolling: $label")
        }
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("Application initialized") { AppConfig.isInitialized.value }
        val strings = ac.mdiq.podcini.PodciniApp.getAppContext()
        fun label(id: Int) = strings.getString(id)
        fun show(content: @Composable () -> Unit) = inst.runOnMainSync {
            activity.setContent { PodciniTheme { Surface { content() } } }
        }
        val original = realm.copyFromRealm(appPrefsFlow!!.value)
        val number = mutableIntStateOf(2)
        val first = LibraryPin("settings-first", "First shortcut fixture", LibraryDestination("tags"))
        val second = LibraryPin("settings-second", "Second shortcut fixture", LibraryDestination("folders"))
        try {
            show { SettingsNumber(R.string.pref_auto_backup_limit, 0, number.intValue, "items", min = 1, max = 3) { number.intValue = it } }
            click(label(R.string.pref_auto_backup_limit))
            click(label(R.string.ux_settings_increase))
            await("Increase reaches upper bound and disables its button") {
                editable()?.text?.toString() == "3" && control(label(R.string.ux_settings_increase))?.isEnabled == false
            }
            capture("settings-number-upper-bound")
            assertEquals("Draft does not save automatically", 2, number.intValue)
            click(label(R.string.cancel_label))
            click(label(R.string.pref_auto_backup_limit))
            click(label(R.string.ux_settings_decrease))
            await("Decrease reaches lower bound and disables its button") {
                editable()?.text?.toString() == "1" && control(label(R.string.ux_settings_decrease))?.isEnabled == false
            }
            click(label(R.string.settings_save))
            await("Numeric value saved") { number.intValue == 1 }

            runBlocking { updateLibraryPreferences { it.copy(navigationShortcut = null, navigationPins = listOf(first), pins = listOf(first, second)) } }
            await("Shortcut fixture loaded") {
                decodeBrowsePreferences(appPrefsFlow!!.value.libraryBrowsePreferences).drawerPins().map { it.id } == listOf(first.id)
            }
            show { UserInterfaceScreen() }
            reveal(label(R.string.navigation_shortcut_title))
            click(label(R.string.navigation_shortcut_title))
            click(second.name)
            click(first.name)
            assertEquals(listOf(first.id), decodeBrowsePreferences(appPrefsFlow!!.value.libraryBrowsePreferences).drawerPins().map { it.id })
            assertNotNull("Picker stays open for multiple changes", find(label(R.string.settings_save)))
            capture("settings-shortcuts-draft")
            click(label(R.string.cancel_label))
            click(label(R.string.navigation_shortcut_title))
            click(second.name)
            click(label(R.string.settings_save))
            await("Both selected shortcuts persisted") {
                decodeBrowsePreferences(appPrefsFlow!!.value.libraryBrowsePreferences).drawerPins().map { it.destination }.toSet() == setOf(first.destination, second.destination)
            }

            upsertBlk(appPrefsFlow!!.value) { it.enableAutoDl = true; it.episodeCleanup = "24" }
            await("Positive cleanup interval loaded") { appPrefsFlow!!.value.episodeCleanup == "24" && appPrefsFlow!!.value.enableAutoDl }
            show { NetworkStorageScreen(section = "automation") }
            reveal(label(R.string.pref_episode_cleanup_title))
            click(label(R.string.pref_episode_cleanup_title))
            click(label(R.string.episode_cleanup_never))
            capture("settings-cleanup-never")
            click(label(R.string.OK))
            await("Switching away from a positive interval survives recomposition and save") {
                appPrefsFlow!!.value.episodeCleanup == EpisodeCleanupOptions.Never.num.toString()
            }
        } finally {
            inst.runOnMainSync { activity.setContent {} }
            upsertBlk(appPrefsFlow!!.value) {
                it.libraryBrowsePreferences = original.libraryBrowsePreferences
                it.enableAutoDl = original.enableAutoDl
                it.episodeCleanup = original.episodeCleanup
            }
            inst.runOnMainSync { activity.finish() }
        }
    }
}
