package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.screens.PlaylistScreen
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PlaylistQuickActionsTest {
    @Test fun removalTargetsOnlyTheChosenSavedPlaylist() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
        fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
            for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
            return null
        }
        fun await(message: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 15000
            while (System.currentTimeMillis() < deadline) {
                instrumentation.uiAutomation.clearCache()
                if (condition()) return
                Thread.sleep(100)
            }
            fail(message)
        }
        fun click(text: String) {
            await("Visible action: $text") { find(text)?.isEnabled == true }
            var node = find(text)!!
            while (!node.isClickable && node.parent != null) node = node.parent
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
        }
        fun capture(name: String) {
            if (InstrumentationRegistry.getArguments().getString("quickActionsReview") != "true") return
            instrumentation.waitForIdleSync(); Thread.sleep(700)
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        var activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("Application initialized") { AppConfig.isInitialized.value }
        val locale = AppCompatDelegate.getApplicationLocales()
        val mediaId = getEntityId()
        val firstId = getEntityId()
        val secondId = getEntityId()
        val smartId = getEntityId()
        fun member(id: Long) = realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1", id, mediaId).find().isNotEmpty()
        fun seed() = realm.writeBlocking {
            delete(query(QueueEntry::class, "episodeId == $0", mediaId).find())
            listOf(firstId, secondId, smartId, LISTENING_QUEUE_ID).forEach { queue ->
                copyToRealm(QueueEntry().apply { id = getEntityId(); queueId = queue; episodeId = mediaId; position = 10000 })
            }
        }
        try {
            realm.writeBlocking {
                copyToRealm(Episode().apply { id = mediaId; title = "Quick actions fixture"; duration = 1800000; downloadUrl = "https://example.invalid/quick-actions.mp3" })
                copyToRealm(PlayQueue().apply { id = firstId; name = "Morning listening" })
                copyToRealm(PlayQueue().apply { id = secondId; name = "Evening listening" })
                copyToRealm(PlayQueue().apply { id = smartId; name = "Smart fixture"; smart = true })
            }
            for (language in listOf("en", "fr")) {
                main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language)) }
                activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
                seed()
                main { activity.setContent { PodciniTheme { PlaylistScreen(firstId) } } }
                click(context.getString(R.string.archive_episode_actions, "Quick actions fixture"))
                click(context.getString(R.string.library))
                val remove = context.getString(R.string.playlist_remove_named, "Morning listening")
                await("Current playlist removal") { find(remove) != null }
                capture("playlist-quick-actions-$language")
                click(remove)
                await("Only current membership removed") { !member(firstId) }
                assertTrue(member(secondId)); assertTrue(member(LISTENING_QUEUE_ID))
                assertNotNull(realm.query(Episode::class, "id == $0", mediaId).first().find())
                seed()
                val episode = realm.query(Episode::class, "id == $0", mediaId).first().find()!!
                var dismissed = false
                main { activity.setContent { PodciniTheme { EpisodeActionSheet(episode, onDismiss = { dismissed = true }, onChoosePlaylist = {}) {} } } }
                click(context.getString(R.string.library))
                click(context.getString(R.string.playlist_remove_choose))
                await("Playlist choices") { find("Evening listening") != null }
                assertNull(find("Smart fixture"))
                capture("playlist-removal-picker-$language")
                click("Evening listening")
                await("Chosen membership removed") { !member(secondId) && dismissed }
                assertTrue(member(firstId)); assertTrue(member(LISTENING_QUEUE_ID))
            }
        } finally {
            main { activity.setContent {} }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "episodeId == $0", mediaId).find())
                delete(query(PlayQueue::class, "id IN $0", listOf(firstId, secondId, smartId)).find())
                delete(query(Episode::class, "id == $0", mediaId).find())
            }
            main { AppCompatDelegate.setApplicationLocales(locale); activity.finish() }
        }
    }
}
