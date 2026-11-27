package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.*
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BulkMetadataUiTest {
    @Test fun selectAllNoneAndPatchOnlyCheckedFields() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun nodes(node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): List<AccessibilityNodeInfo> =
            if (node == null) emptyList() else listOf(node) + (0 until node.childCount).flatMap { nodes(node.getChild(it)) }
        fun waitFor(text: String): AccessibilityNodeInfo {
            repeat(150) {
                instrumentation.uiAutomation.clearCache()
                nodes().firstOrNull { it.isVisibleToUser && (it.text?.toString() == text || it.contentDescription?.toString() == text) }?.let { return it }
                Thread.sleep(100)
            }
            error("Not visible: $text; ${nodes().mapNotNull { it.text }}")
        }
        fun click(text: String) {
            var node = waitFor(text)
            while (!node.isClickable && node.parent != null) node = node.parent
            check(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
        }
        fun hold(text: String) {
            var node = waitFor(text)
            while (!node.isLongClickable && node.parent != null) node = node.parent
            check(node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            instrumentation.waitForIdleSync()
        }
        fun capture(name: String) {
            instrumentation.waitForIdleSync(); Thread.sleep(500)
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(context.getExternalFilesDir(null), "bulk-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val language = InstrumentationRegistry.getArguments().getString("bulkLanguage") ?: "en"
        val dark = language == "fr"
        val localeManager = context.getSystemService(android.app.LocaleManager::class.java)
        val previousLocale = localeManager.applicationLocales
        instrumentation.runOnMainSync { localeManager.applicationLocales = android.os.LocaleList.forLanguageTags(language) }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
        val ids = listOf(9_881_001L, 9_881_002L)
        try {
            realm.writeBlocking {
                ids.forEachIndexed { index, id -> copyToRealm(Episode().apply {
                    this.id = id; title = "Track ${index + 1}"; artist = "Artist ${index + 1}"; album = "Album ${index + 1}"
                }) }
            }
            val items = realm.query(Episode::class, "id IN $0", ids).find()
            instrumentation.runOnMainSync { activity.setContent {
                PodciniTheme(if (dark) AppThemes.DARK else AppThemes.LIGHT) { Surface { Box(Modifier.fillMaxSize().systemBarsPadding()) { EpisodeLazyColumn(items, librarySelection = true) } } }
            } }
            click(context.getString(R.string.bulk_select_items))
            click(context.getString(R.string.archive_select_all))
            waitFor(context.getString(R.string.archive_selected_count, 2))
            val options = context.getString(R.string.bulk_selection_options)
            assertFalse(nodes().any { it.contentDescription == options })
            capture("selection")
            click(context.getString(R.string.bulk_select_none))
            waitFor(context.getString(R.string.archive_selected_count, 0))
            var editAction = waitFor(context.getString(R.string.bulk_edit_metadata))
            while (!editAction.isClickable && editAction.parent != null) editAction = editAction.parent
            assertFalse(editAction.isEnabled)
            click("Track 1")
            waitFor(context.getString(R.string.archive_selected_count, 1))
            click("Track 1")
            waitFor(context.getString(R.string.archive_selected_count, 0))
            click(context.getString(R.string.archive_selection_done))
            hold("Track 1")
            waitFor(context.getString(R.string.archive_selected_count, 1))
            click(options)
            waitFor(context.getString(R.string.archive_select_above))
            waitFor(context.getString(R.string.archive_select_below))
            assertFalse(nodes().any { it.text == context.getString(R.string.archive_select_all) })
            click(context.getString(R.string.archive_select_below))
            waitFor(context.getString(R.string.archive_selected_count, 2))
            hold("Track 2")
            waitFor(context.getString(R.string.archive_selected_count, 2))
            click(context.getString(R.string.bulk_edit_metadata))
            capture("editor")
            click(context.getString(R.string.bulk_artist))
            Thread.sleep(500)
            instrumentation.uiAutomation.clearCache()
            val field = nodes().first { it.isEditable && it.isEnabled }
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Shared artist")
            }))
            capture("editor-active")
            click(context.getString(R.string.bulk_apply))
            repeat(150) {
                if (realm.query(Episode::class, "id IN $0", ids).find().all { it.artist == "Shared artist" }) return@repeat
                Thread.sleep(100)
            }
            ids.forEachIndexed { index, id ->
                val item = realm.query(Episode::class, "id == $0", id).first().find()!!
                assertEquals("Shared artist", item.artist)
                assertEquals("Track ${index + 1}", item.title)
                assertEquals("Album ${index + 1}", item.album)
                assertEquals("WAITING_FOR_FILE", realm.query(MediaTagState::class, "episodeId == $0", id).first().find()!!.status)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); localeManager.applicationLocales = previousLocale }
            realm.writeBlocking {
                delete(query(Episode::class, "id IN $0", ids).find())
                delete(query(MediaTagState::class, "episodeId IN $0", ids).find())
            }
        }
    }
}
