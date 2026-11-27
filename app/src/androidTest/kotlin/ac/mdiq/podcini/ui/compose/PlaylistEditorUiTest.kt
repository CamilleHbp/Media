package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.decodeLibraryFilter
import ac.mdiq.podcini.storage.model.Feed
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.QueueEntry
import ac.mdiq.podcini.storage.model.PlayQueue
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PlaylistEditorUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun nodes(): List<AccessibilityNodeInfo> {
        val automation = instrumentation.uiAutomation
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
    private fun await(message: String, condition: () -> Boolean) {
        repeat(150) {
            instrumentation.uiAutomation.clearCache()
            if (condition()) return
            Thread.sleep(100)
        }
        fail(message + ": " + nodes().mapNotNull { it.text }.joinToString())
    }
    private fun find(label: String) = nodes().firstOrNull { it.isVisibleToUser && (it.text?.toString() == label || it.contentDescription?.toString() == label) }
    private fun reveal(label: String) {
        for (direction in listOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            repeat(8) {
                instrumentation.uiAutomation.clearCache()
                val target = nodes().firstOrNull { it.text?.toString() == label || it.contentDescription?.toString() == label }
                if (target != null) {
                    target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    Thread.sleep(150)
                    instrumentation.uiAutomation.clearCache()
                    if (find(label) != null) return
                }
                val scroll = nodes().firstOrNull { it.isVisibleToUser && it.isScrollable }
                if (scroll?.performAction(direction) != true) return@repeat
                Thread.sleep(200)
            }
        }
        await("Visible after scrolling: $label") { find(label) != null }
    }
    private fun click(label: String) {
        reveal(label)
        var node = find(label)
        while (node != null && !node.isClickable) node = node.parent
        assertTrue("Clickable: $label", node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
        Thread.sleep(200)
    }
    private fun enter(value: String) {
        await("Editable field ready") { nodes().any { it.isVisibleToUser && it.isEditable } }
        await("Text entered") {
            val field = nodes().firstOrNull { it.isVisibleToUser && it.isEditable }
            field?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }) == true
        }
        await("Text retained") { nodes().any { it.isVisibleToUser && it.isEditable && it.text?.toString() == value } }
    }
    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "playlist-editor-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    @Test fun englishCreationPreservesDraftAndRules() = checkEditor("en")
    @Test fun frenchCreationPreservesDraftAndRules() = checkEditor("fr")

    @Test fun findPlaylistByAccentlessNameAfterEmptySearch() {
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        val ids = List(9) { getEntityId() }
        val item = Episode().apply { id = getEntityId(); title = "Fixture recording" }
        val target = "Répétition ${ids.last()}"
        try {
            runBlocking { AppConfig.awaitInitialized() }
            realm.writeBlocking {
                copyToRealm(item)
                ids.forEachIndexed { index, id ->
                    copyToRealm(PlayQueue().apply {
                        this.id = id
                        name = if (index == ids.lastIndex) target else "Listening list $index"
                    })
                }
            }
            instrumentation.runOnMainSync {
                activity.setContent { PodciniTheme { PlaylistPickerDialog(listOf(item), onDismiss = {}) } }
            }
            enter("no-such-playlist-${ids.first()}")
            await("No-match guidance") { find(activity.getString(R.string.ux_no_choices)) != null }
            click(activity.getString(R.string.ux_clear_search))
            enter("repetition ${ids.last()}")
            await("Accent-insensitive match") { find(target) != null }
            capture("filtered-picker")
            click(target)
            await("Membership saved in chosen playlist") {
                realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1", ids.last(), item.id).find().isNotEmpty()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "episodeId == $0", item.id).find())
                delete(query(PlayQueue::class, "id IN $0", ids).find())
                delete(query(Episode::class, "id == $0", item.id).find())
            }
        }
    }

    private fun checkEditor(language: String) {
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val localeManager = context.getSystemService(android.app.LocaleManager::class.java)
        val previousLocale = localeManager.applicationLocales
        instrumentation.runOnMainSync { localeManager.applicationLocales = android.os.LocaleList.forLanguageTags(language) }
        instrumentation.waitForIdleSync()
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val playlistName = "UX playlist $language ${System.nanoTime()}"
        val sourceId = 8_735_409L
        val sourceName = "UX playlist source"
        var dismissed = false
        try {
            runBlocking { AppConfig.awaitInitialized() }
            realm.writeBlocking {
                copyToRealm(Feed().apply { id = sourceId; title = sourceName })
                copyToRealm(Episode().apply { id = sourceId; feedId = sourceId; title = "Tag fixture"; tags.add("Genre/Malagasy") })
            }
            instrumentation.runOnMainSync { activity.setContent { PodciniTheme(if (language == "fr") AppThemes.DARK else AppThemes.LIGHT) { PlaylistEditorDialog(onDismiss = { dismissed = true }) } } }
            fun label(id: Int) = activity.getString(id)
            await("Manual option visible") { find(label(R.string.ux_playlist_manual)) != null }
            capture("$language-manual")
            enter(playlistName)
            click(label(R.string.playlist_smart))
            reveal(label(R.string.file_tags_search))
            var searchNode = find(label(R.string.file_tags_search))
            while (searchNode != null && !searchNode.isEditable) searchNode = searchNode.parent
            val query = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Mala") }
            assertTrue(searchNode?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, query) == true)
            await("Floating tag suggestion visible") { find("Malagasy") != null }
            capture("$language-tag-suggestions")
            click("Malagasy")
            click(label(R.string.library_favourites))
            capture("$language-smart")
            reveal(label(R.string.browse_media_type))
            reveal(label(R.string.library_items))
            capture("$language-media-type")
            click(label(R.string.ux_playlist_sources))
            enter("UX playlist")
            click(sourceName)
            click(label(R.string.confirm_label))
            reveal(playlistName)
            await("Name survives source picker") { find(playlistName) != null }
            click(label(R.string.ux_playlist_create))
            await("Saved and dismissed") { dismissed }
            val saved = realm.query(PlayQueue::class, "name == $0", playlistName).first().find()
            assertNotNull(saved)
            assertTrue(saved!!.smart)
            assertTrue(saved.ruleFavourite)
            assertEquals(listOf("Tags/Malagasy"), decodeLibraryFilter(saved.ruleBrowseFilter)?.tags)
            assertEquals(listOf(sourceId), saved.ruleFeedIds.toList())
        } finally {
            realm.writeBlocking {
                delete(query(PlayQueue::class, "name == $0", playlistName).find())
                delete(query(Episode::class, "id == $0", sourceId).find())
                delete(query(Feed::class, "id == $0", sourceId).find())
            }
            instrumentation.runOnMainSync { activity.finish(); localeManager.applicationLocales = previousLocale }
        }
    }
}
