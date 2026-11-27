package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.model.LibraryDestination
import ac.mdiq.podcini.ui.compose.PodciniTheme
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ContextualActionsUiTest {
    @Test fun englishActions() = checkActions("en")
    @Test fun frenchActions() = checkActions("fr")

    private fun checkActions(language: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
        fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
            for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
            return null
        }
        fun waitFor(message: String, predicate: () -> Boolean) {
            val end = System.currentTimeMillis() + 20000
            while (System.currentTimeMillis() < end) {
                instrumentation.uiAutomation.clearCache()
                if (predicate()) return
                Thread.sleep(100)
            }
            fail(message)
        }
        fun label(id: Int) = context.getString(id)
        fun click(text: String) {
            waitFor("Missing action: $text") { find(text)?.isEnabled == true }
            var node = find(text)!!
            while (!node.isClickable && node.parent != null) node = node.parent
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
        }
        fun capture(name: String) {
            instrumentation.waitForIdleSync(); Thread.sleep(600)
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(context.getExternalFilesDir(null), "context-$language-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val localeManager = context.getSystemService(android.app.LocaleManager::class.java)
        val previous = localeManager.applicationLocales
        main { localeManager.applicationLocales = android.os.LocaleList.forLanguageTags(language) }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try {
            waitFor("App initialization") { AppConfig.isInitialized.value }
            main { activity.setContent { PodciniTheme { UnifiedLibraryScreen() } } }
            fun visit(section: String, title: Int) {
                main { LibraryBrowseRequest.destination = LibraryDestination(section); LibraryBrowseRequest.revision++ }
                waitFor("Destination: $section") { find(label(title)) != null }
            }
            visit("playlists", R.string.library_playlists)
            capture("playlists")
            click(label(R.string.playlist_new))
            waitFor("Playlist editor opens directly") { find(label(R.string.playlist_name)) != null }
            assertNull(find(label(R.string.library_add_directory)))
            assertNull(find(label(R.string.archive_find_podcasts)))
            capture("playlist-create")
            click(label(R.string.close))
            click(context.getString(R.string.context_destination_options, label(R.string.library_playlists)))
            waitFor("Playlist options") { find(label(R.string.navigation_shortcut_set)) != null }
            assertNull(find(label(R.string.file_tags_settings)))
            assertNull(find(label(R.string.search_manage_library)))
            capture("playlist-options")
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            visit("tags", R.string.browse_tag_folders)
            click(label(R.string.browse_new_tag))
            waitFor("Tag editor opens directly") { find(label(R.string.cancel_label)) != null }
            capture("tag-create")
            click(label(R.string.cancel_label))
            visit("home", R.string.library)
            click(label(R.string.library_add))
            waitFor("Library creation choices") { find(label(R.string.media_add_url)) != null }
            assertNull(find(label(R.string.search_import_library)))
            capture("library-add")
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            main {
                LibraryBrowseRequest.destination = LibraryDestination("tag", tag = "Tags/Evening")
                LibraryBrowseRequest.revision++
            }
            click(context.getString(R.string.context_destination_options, "Evening"))
            waitFor("Folder tools are grouped") { find(label(R.string.settings_edit_tag_folder)) != null }
            assertNull(find(label(R.string.browse_remove_tag)))
            click(label(R.string.settings_edit_tag_folder))
            waitFor("Folder editing actions") { find(label(R.string.browse_move_tag)) != null && find(label(R.string.browse_remove_tag)) != null }
            click(label(R.string.archive_back))
            waitFor("Folder options restored") { find(label(R.string.settings_edit_tag_folder)) != null }
            main { activity.setContent { PodciniTheme { ac.mdiq.podcini.ui.screens.prefscreens.PrefPortalScreen() } } }
            waitFor("Grouped settings") { find(label(R.string.archive_search_settings)) != null && find(label(R.string.settings_listening)) != null }
            capture("settings")
        } finally {
            main { activity.finish(); localeManager.applicationLocales = previous }
        }
    }
}
