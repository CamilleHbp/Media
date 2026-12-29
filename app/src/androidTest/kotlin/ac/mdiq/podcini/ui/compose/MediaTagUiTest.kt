package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.tags.MediaTagRepository
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MediaTagUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private var searchingPopup = false
    private fun nodes(): List<AccessibilityNodeInfo> {
        val automation = instrumentation.uiAutomation
        if (!searchingPopup) return nodes(automation.rootInActiveWindow)
        val info = automation.serviceInfo
        val windowsFlag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        if (info.flags and windowsFlag == 0) {
            info.flags = info.flags or windowsFlag
            automation.serviceInfo = info
        }
        return automation.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .flatMap { nodes(it.root) }
    }
    private fun nodes(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if (node == null) emptyList() else listOf(node) + (0 until node.childCount).flatMap { nodes(node.getChild(it)) }
    private fun waitFor(label: String): AccessibilityNodeInfo {
        repeat(150) {
            instrumentation.uiAutomation.clearCache()
            nodes().firstOrNull { it.isVisibleToUser && (it.text?.toString() == label || it.contentDescription?.toString() == label) }?.let { return it }
            Thread.sleep(100)
        }
        error("Control not visible: $label; " + nodes().mapNotNull { it.text }.joinToString())
    }
    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = waitFor(label)
        while (node != null && !node.isClickable) node = node.parent
        check(node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
        Thread.sleep(200)
    }
    private fun screenshot(name: String) {
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "file-tags-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun englishTreeBreadcrumbsSearchAndInheritancePromptAreUsable() = checkPicker("en")
    @Test fun frenchTreeBreadcrumbsSearchAndInheritancePromptAreUsable() = checkPicker("fr")

    @Test fun manyTagsStaySearchableWithColorPersistence() = checkPicker("en", true)
    @Test fun manyFrenchTagsInDarkTheme() = checkPicker("fr", true, true)

    @Test fun addedSongTagsUseTheChosenFileField() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val id = 8_730_102L
        fun label(res: Int) = activity.getString(res)
        try {
            kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
            realm.writeBlocking {
                copyToRealm(Episode().apply {
                    this.id = id
                    tags.addAll(listOf("Tags/Jazz", "Genre/Jazz", "Genre/Soul"))
                })
            }
            for ((name, kind) in listOf("Late night" to TagKind.CUSTOM, "Bebop" to TagKind.GENRE, "Calm" to TagKind.MOOD)) {
                var closed = false
                main { activity.setContent {
                    PodciniTheme(AppThemes.LIGHT) { MediaTagsDialog(listOf(id)) { closed = true } }
                } }
                waitFor(label(ac.mdiq.podcini.R.string.browse_new_tag))
                val field = nodes().last { it.isEditable && it.isVisibleToUser }
                val input = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name) }
                check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, input))
                click(label(ac.mdiq.podcini.R.string.archive_add))
                waitFor(label(ac.mdiq.podcini.R.string.file_tags_save_new_in))
                if (kind == TagKind.MOOD) click(label(ac.mdiq.podcini.R.string.file_tags_mood))
                if (kind == TagKind.GENRE) click(label(ac.mdiq.podcini.R.string.file_tags_genre))
                screenshot("song-${kind.field.lowercase()}-field")
                click(label(ac.mdiq.podcini.R.string.confirm_label))
                val end = android.os.SystemClock.elapsedRealtime() + 10000
                while (!closed && android.os.SystemClock.elapsedRealtime() < end) Thread.sleep(100)
                assertTrue(closed)
                assertTrue(realm.query(Episode::class, "id == $0", id).first().find()!!.tags.contains(
                    TagPath(kind, listOf(name)).path))
            }
            assertTrue(realm.query(Episode::class, "id == $0", id).first().find()!!.tags.containsAll(listOf("Genre/Jazz", "Tags/Jazz", "Genre/Soul")))
        } finally {
            realm.writeBlocking {
                delete(query(MediaTagState::class, "episodeId == $0", id).find())
                delete(query(Episode::class, "id == $0", id).find())
            }
            main { activity.finish() }
        }
    }

    private fun checkPicker(language: String, dense: Boolean = false, dark: Boolean = false) {
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        instrumentation.uiAutomation.executeShellCommand("dumpsys deviceidle whitelist +${context.packageName}").close()
        val localeManager = context.getSystemService(android.app.LocaleManager::class.java)
        val previousLocale = localeManager.applicationLocales
        main { localeManager.applicationLocales = android.os.LocaleList.forLanguageTags(language) }
        instrumentation.waitForIdleSync()
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val id = 8_730_101L
        var chosen: List<String>? = null
        var embed: Boolean? = null
        var previousPreferences: String? = null
        val selected = setOf("Tags/Activity/Focus") + if (dense) (1..40).map { "Tags/Activity/Topic $it" } else emptyList()
        val capture = "$language-${if (dense) "dense" else "basic"}-${if (dark) "dark" else "light"}"
        try {
            assertEquals(language, activity.resources.configuration.locales[0].language)
            kotlinx.coroutines.runBlocking { AppConfig.awaitInitialized() }
            previousPreferences = realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences
            realm.writeBlocking {
                val item = copyToRealm(Episode().apply { this.id = id; title = "Tag fixture"; tags.addAll(listOf("Genre/Rock/Alternative", "Mood/Calm", "Tags/Activity/Focus")) })
                MediaTagRepository.queue(this, item, item.tags.toList())
                query(AppPrefs::class).first().find()!!.inheritedTagPolicy = "ask"
            }
            main {
                activity.setContent { PodciniTheme(if (dark) AppThemes.DARK else AppThemes.LIGHT) { TagSettingDialog(TagType.Feed, selected, onDismiss = {}, onEmbeddingChoice = { embed = it }) { chosen = it } } }
            }
            waitFor(activity.getString(ac.mdiq.podcini.R.string.file_tags_search))
            screenshot("picker-$capture")
            click(activity.getString(ac.mdiq.podcini.R.string.tag_color_choose_for, "Rock"))
            waitFor(activity.getString(ac.mdiq.podcini.R.string.tag_color_title))
            val wheel = waitFor(activity.getString(ac.mdiq.podcini.R.string.tag_color_wheel))
            val bounds = android.graphics.Rect().also(wheel::getBoundsInScreen)
            val time = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(time, time + if (action == 1) 50 else 0,
                    action, bounds.centerX() + bounds.width() * .22f, bounds.exactCenterY(), 0)
                instrumentation.uiAutomation.injectInputEvent(event, true)
                event.recycle()
            }
            Thread.sleep(300)
            val brightness = nodes().first { it.contentDescription?.toString() == activity.getString(ac.mdiq.podcini.R.string.tag_color_brightness) && it.rangeInfo != null }
            val progress = android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, .45f) }
            check(brightness.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, progress))
            Thread.sleep(300)
            check(nodes().first { it.isEditable }.text.toString() != "")
            val exactColor = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "96745B") }
            check(nodes().first { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, exactColor))
            Thread.sleep(300)
            screenshot("colour-$capture")
            click(activity.getString(ac.mdiq.podcini.R.string.library_save))
            waitFor(activity.getString(ac.mdiq.podcini.R.string.file_tags_search))
            assertEquals(0xFF96745B.toInt(), decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).tagColors["tags/rock"])
            click(activity.getString(ac.mdiq.podcini.R.string.tag_color_choose_for, "Rock"))
            waitFor(activity.getString(ac.mdiq.podcini.R.string.tag_color_title))
            assertEquals("96745B", nodes().first { it.isEditable }.text.toString())
            click(activity.getString(ac.mdiq.podcini.R.string.tag_color_automatic))
            click(activity.getString(ac.mdiq.podcini.R.string.cancel_label))
            waitFor(activity.getString(ac.mdiq.podcini.R.string.file_tags_search))
            assertEquals(0xFF96745B.toInt(), decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).tagColors["tags/rock"])
            if (dense) {
                click(activity.getString(ac.mdiq.podcini.R.string.tag_selected_count, selected.size))
                waitFor("Activity › Focus")
                screenshot("selected-$capture")
                val filter = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Topic 40") }
                check(nodes().first { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, filter))
                searchingPopup = true
                waitFor("Activity › Topic 40")
                click("Activity › Topic 40")
                searchingPopup = false
                click(activity.getString(ac.mdiq.podcini.R.string.tag_browse))
            }
            val row = android.graphics.Rect()
            waitFor(activity.getString(ac.mdiq.podcini.R.string.tag_color_choose_for, "Rock")).getBoundsInScreen(row)
            val openBranch = activity.getString(ac.mdiq.podcini.R.string.file_tags_open_branch)
            var arrow: AccessibilityNodeInfo? = nodes().first { node ->
                val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
                node.contentDescription?.toString() == openBranch && row.centerY() in bounds.top..bounds.bottom
            }
            while (arrow != null && !arrow.isClickable) arrow = arrow.parent
            check(arrow?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            waitFor("Alternative"); waitFor("Rock")
            screenshot("hierarchy-$capture")
            click(activity.getString(ac.mdiq.podcini.R.string.file_tags_parent))
            val query = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Alternative") }
            check(nodes().first { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, query))
            searchingPopup = true
            waitFor("Rock › Alternative")
            screenshot("suggestions-$capture")
            click("Rock › Alternative")
            searchingPopup = false
            click(activity.getString(ac.mdiq.podcini.R.string.confirm_label))
            waitFor(activity.getString(ac.mdiq.podcini.R.string.file_tags_keep_inherited)); waitFor(activity.getString(ac.mdiq.podcini.R.string.file_tags_embed))
            screenshot("inheritance-$capture")
            click(activity.getString(ac.mdiq.podcini.R.string.file_tags_keep_inherited))
            assertEquals(canonicalTags((if (dense) selected - "Tags/Activity/Topic 40" else selected) + "Tags/Rock/Alternative"), chosen)
            assertEquals(false, embed)
            if (dense) {
                var overflowOpened = false
                main { activity.setContent { PodciniTheme(if (dark) AppThemes.DARK else AppThemes.LIGHT) {
                    Surface { Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                        CompactTagList(selected, onTagClick = {}, onShowAll = { overflowOpened = true })
                    } }
                } } }
                val more = activity.resources.getQuantityString(ac.mdiq.podcini.R.plurals.tag_more_count, selected.size - 3, selected.size - 3)
                waitFor(more); screenshot("compact-$capture"); click(more)
                assertTrue(overflowOpened)
            }
            assertTrue(realm.query(Episode::class, "id == $0", id).first().find()!!.tags.contains("Genre/Rock/Alternative"))
        } finally {
            realm.writeBlocking {
                previousPreferences?.let { query(AppPrefs::class).first().find()!!.libraryBrowsePreferences = it }
                delete(query(MediaTagState::class, "episodeId == $0", id).find())
                delete(query(Episode::class, "id == $0", id).find())
            }
            main { activity.finish(); localeManager.applicationLocales = previousLocale }
            instrumentation.waitForIdleSync()
        }
    }
}
