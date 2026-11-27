package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.config.settings.prepareMediaDestination
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.utils.toUF
import ac.mdiq.podcini.ui.screens.prefscreens.*
import androidx.activity.compose.setContent
import ac.mdiq.podcini.ui.compose.PodciniTheme
import ac.mdiq.podcini.ui.compose.TodoDialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Exercises reported data-loss and preference bugs against the native UI and real storage. */
class UxConsistencyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun nodes(node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): List<AccessibilityNodeInfo> =
        if (node == null) emptyList() else listOf(node) + (0 until node.childCount).flatMap { nodes(node.getChild(it)) }
    private fun find(text: String) = nodes().firstOrNull { it.isVisibleToUser && (it.text?.toString() == text || it.contentDescription?.toString() == text) }
    private fun waitFor(message: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15000
        while (System.currentTimeMillis() < end) {
            instrumentation.uiAutomation.clearCache()
            if (condition()) return
            Thread.sleep(100)
        }
        File(context.getExternalFilesDir(null), "ux-failure.txt").writeText(message + "\n" + nodes().joinToString("\n") { "${it.text} | ${it.contentDescription} | ${it.className} | ${it.isVisibleToUser}" })
        capture("failure")
        fail(message)
    }
    private fun click(text: String) {
        waitFor("Visible control: $text") { find(text) != null }
        instrumentation.waitForIdleSync(); Thread.sleep(350); instrumentation.uiAutomation.clearCache()
        val bounds = android.graphics.Rect(); find(text)!!.getBoundsInScreen(bounds)
        val down = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.uiAutomation.injectInputEvent(event, true); event.recycle()
        }
        instrumentation.waitForIdleSync()
    }
    private fun scrollTo(text: String) {
        repeat(30) {
            instrumentation.uiAutomation.clearCache()
            if (find(text) != null) return
            nodes().firstOrNull { it.isScrollable && it.isVisibleToUser }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            Thread.sleep(180)
        }
        fail("Could not scroll to $text")
    }
    private fun text(index: Int, value: String) {
        waitFor("Editable field $index") { nodes().count { it.isEditable && it.isVisibleToUser } > index }
        val field = nodes().filter { it.isEditable && it.isVisibleToUser }[index]
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }))
        instrumentation.waitForIdleSync()
    }
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("uxReview") != "true") return
        main { ac.mdiq.podcini.utils.UserErrors.clear(); ac.mdiq.podcini.ui.compose.commonMessage = null }
        instrumentation.waitForIdleSync(); Thread.sleep(1500)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(context.getExternalFilesDir(null), "ux-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun shell(command: String) { instrumentation.uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).use { file -> file.readBytes() } } }

    @Test fun invalidReminderKeepsTheTodoDraft() {
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        waitFor("Application initialized") { AppConfig.isInitialized.value }
        val id = ac.mdiq.podcini.shared.getEntityId()
        val todoId = ac.mdiq.podcini.shared.getEntityId()
        realm.writeBlocking { copyToRealm(Episode().apply { this.id = id; title = "Reminder fixture"; todos.add(Todo().apply {
            this.id = todoId; title = "Original"; dueTime = System.currentTimeMillis() - 60000
        }) }) }
        var dismissed = false
        try {
            val episode = realm.query(Episode::class, "id == $0", id).first().find()!!
            main { activity.setContent { PodciniTheme { TodoDialog(episode, episode.todos.first()) { dismissed = true } } } }
            text(0, "Draft survives validation")
            click(context.getString(R.string.notify))
            waitFor("Past reminders are explained inline") { find(context.getString(R.string.ux_future_reminder)) != null }
            assertFalse(dismissed)
            assertNotNull(find("Draft survives validation"))
            capture("todo-invalid-reminder")
            click(context.getString(R.string.notify))
            click(context.getString(R.string.settings_save))
            waitFor("Successful save closes the editor") { dismissed }
            assertEquals("Draft survives validation", realm.query(Episode::class, "id == $0", id).first().find()!!.todos.first().title)
        } finally {
            main { activity.finish() }
            realm.writeBlocking { delete(query(Episode::class, "id == $0", id).find()) }
        }
    }

    @Test fun preferencesAndSafeFolderSelection() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        shell("dumpsys deviceidle whitelist +${context.packageName}")
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitFor("Application initialized") { AppConfig.isInitialized.value }
        val feedId = ac.mdiq.podcini.shared.getEntityId()
        val episodeId = ac.mdiq.podcini.shared.getEntityId()
        val root = File(context.cacheDir, "ux-folder-${System.nanoTime()}").apply { mkdirs() }
        try {
            runBlocking {
                val unrelated = File(root, "keep.txt").apply { writeText("Keep this file") }
                assertNull(prepareMediaDestination(root.toUF()))
                assertEquals("Keep this file", unrelated.readText())
                assertEquals(listOf("keep.txt"), root.listFiles()!!.map { it.name })
                unrelated.delete()
                val prepared = prepareMediaDestination(root.toUF())
                assertNotNull(prepared)
                assertEquals("Podcini.media", prepared!!.name)
                assertNull(prepareMediaDestination(root.toUF()))
            }
            val en = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) })
            val fr = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.FRENCH) })
            assertTrue(settingsSearchEntries.any { it.title == R.string.pref_proxy_title && it.matches(en, "proxy") })
            assertTrue(settingsSearchEntries.any { it.title == R.string.settings_completion_percent && it.matches(en, "completion") })
            assertTrue(settingsSearchEntries.any { it.title == R.string.app_language && it.matches(fr, "langue") })
            assertEquals(settingsSearchEntries.size, settingsSearchEntries.map { it.title }.distinct().size)
            realm.writeBlocking {
                copyToRealm(Feed().apply { id = feedId; title = "The Observatory"; author = "Maya Chen"; keepUpdated = false; skipSilence = false; username = "listener"; password = "old" })
                copyToRealm(Episode().apply { id = episodeId; this.feedId = feedId; title = "Mapping the night sky"; description = "A field guide to observing our changing sky."; duration = 1_500_000; mimeType = "audio/mpeg"; downloadUrl = "https://example.invalid/ux-episode.mp3"; pubDate = System.currentTimeMillis() })
            }
            main { pfBackStack.clear(); pfBackStack.add(PFNav.Portal); navTo(Settings) }
            waitFor("Settings search") { find(context.getString(R.string.archive_search_settings)) != null }
            text(0, "proxy")
            click(context.getString(R.string.pref_proxy_title))
            waitFor("Preference search navigates to Downloads and storage") { pfBackStack.lastOrNull() == PFNav.NetworkStorage }
            waitFor("Matching preference is scrolled into view") { find(context.getString(R.string.pref_proxy_title)) != null }
            capture("phone-proxy-search")
            main { navTo(FeedDetails(feedId)) }
            click(context.getString(R.string.archive_more))
            waitFor("Routine podcast actions are visible") { find(context.getString(R.string.refresh_label)) != null }
            assertNull(find(context.getString(R.string.remove_feed_label)))
            click(context.getString(R.string.settings_manage_podcast))
            waitFor("Podcast maintenance actions are reachable") { find(context.getString(R.string.refresh_complete_feed)) != null && find(context.getString(R.string.remove_feed_label)) != null }
            click(context.getString(R.string.archive_back))
            click(context.getString(R.string.feed_settings_label))
            scrollTo(context.getString(R.string.pref_skip_silence_title))
            click(context.getString(R.string.on))
            waitFor("On persists true") { realm.query(Feed::class, "id == $0", feedId).first().find()?.skipSilence == true }
            capture("phone-podcast-playback")
            scrollTo(context.getString(R.string.authentication_label))
            click(context.getString(R.string.authentication_label))
            text(1, "updated")
            capture("phone-authentication")
            click(context.getString(R.string.settings_save))
            waitFor("Password-only change persists") { realm.query(Feed::class, "id == $0", feedId).first().find()?.password == "updated" }
            if (InstrumentationRegistry.getArguments().getString("uxReview") == "true") {
                listOf(PFNav.Portal, PFNav.Playback, PFNav.Interface, PFNav.Providers, PFNav.Automation, PFNav.NetworkStorage, PFNav.ImportExport, PFNav.Sync, PFNav.Notification, PFNav.About).forEach { page ->
                    main { settingsSearchTarget = 0; pfBackStack.clear(); pfBackStack.add(PFNav.Portal); if (page != PFNav.Portal) pfBackStack.add(page); navTo(Settings) }
                    capture("phone-settings-${page::class.simpleName}")
                }
                main { navTo(EpisodeInfo(episodeId)) }; capture("phone-episode")
                main { navTo(Statistics) }; capture("phone-statistics")
                main { navTo(Logs) }; capture("phone-logs")
                main { selectPrimary(Library, resetToRoot = true) }; capture("phone-library")
                shell("wm size 1600x1100"); shell("wm density 160")
                main { pfBackStack.clear(); pfBackStack.add(PFNav.Portal); pfBackStack.add(PFNav.Playback); navTo(Settings) }; capture("wide-settings")
                shell("wm size reset"); shell("wm density reset"); shell("cmd uimode night yes"); shell("settings put system font_scale 1.5")
                main { androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags("fr")) }
                Thread.sleep(1500)
                main { pfBackStack.clear(); pfBackStack.add(PFNav.Portal); pfBackStack.add(PFNav.ImportExport); navTo(Settings) }
                instrumentation.waitForIdleSync(); Thread.sleep(700)
                if (find("Parcourir les épisodes") != null) shell("input keyevent BACK")
                capture("phone-fr-large-backups")
            }
        } finally {
            shell("wm size reset"); shell("wm density reset"); shell("cmd uimode night no"); shell("settings put system font_scale 1.0")
            main { androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.getEmptyLocaleList()); selectPrimary(Listen, resetToRoot = true) }
            realm.writeBlocking { delete(query(Episode::class, "id == $0", episodeId).find()); delete(query(Feed::class, "id == $0", feedId).find()) }
            root.deleteRecursively()
            instrumentation.waitForIdleSync(); Thread.sleep(900)
        }
    }
}
