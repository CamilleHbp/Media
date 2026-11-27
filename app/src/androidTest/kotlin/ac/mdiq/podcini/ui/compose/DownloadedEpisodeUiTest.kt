package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.ui.actions.ActionButton
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.core.os.LocaleListCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DownloadedEpisodeUiTest {
    @Test fun greenButtonShowsDownloadAndRequiresConfirmationToRemove() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        fun main(block: () -> Unit) = inst.runOnMainSync(block)
        fun find(text: String, node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
            return null
        }
        fun await(message: String, condition: () -> Boolean) {
            val until = System.currentTimeMillis() + 15000
            while (System.currentTimeMillis() < until) {
                inst.uiAutomation.clearCache()
                if (condition()) return
                Thread.sleep(100)
            }
            fail(message)
        }
        fun click(text: String) {
            inst.uiAutomation.waitForIdle(150, 5000)
            await(text) { find(text) != null }
            var node = find(text)!!
            while (!node.isClickable && node.parent != null) node = node.parent
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            inst.waitForIdleSync()
            inst.uiAutomation.waitForIdle(150, 5000)
        }
        var activity = inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("Initialized") { AppConfig.isInitialized.value }
        val originalLocale = AppCompatDelegate.getApplicationLocales()
        val id = getEntityId()
        val file = File(context.cacheDir, "download-dialog-$id.mp3").apply { writeBytes(ByteArray(1024)) }
        val title = "A conversation about cities"
        try {
            realm.writeBlocking { copyToRealm(Episode().apply {
                this.id = id; this.title = title; fileUrl = file.toURI().toString(); size = 1024
                downloadUrl = "https://example.invalid/$id.mp3"
            }) }
            for (language in listOf("en", "fr")) {
                main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language)) }
                activity = inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
                val episode = realm.query(Episode::class, "id == $0", id).first().find()!!
                main { activity.setContent { PodciniTheme { Box(Modifier.statusBarsPadding()) {
                    ArchiveEpisodeRow(episode, ActionButton(episode), false, false, false, false, false,
                        StatusRowMode.Tags, true, null, {}, {}, null)
                } } } }
                click(activity.getString(R.string.episode_download_saved, title))
                await("Offline status") { find(activity.getString(R.string.download_saved_offline)) != null }
                assertNull(find(episode.fileUrl!!))
                assertNull(find(episode.downloadUrl!!))
                assertTrue(file.exists())
                val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
                File(context.getExternalFilesDir(null), "download-details-$language.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                click(activity.getString(R.string.delete_episode_label))
                await("Removal confirmation") { find(activity.getString(R.string.download_remove_message)) != null }
                click(activity.getString(R.string.cancel_label))
                await("Cancellation returns to download details") { find(activity.getString(R.string.download_saved_offline)) != null }
                assertTrue(file.exists())
                if (language == "fr") {
                    click(activity.getString(R.string.delete_episode_label))
                    await("Removal confirmation reopened") { find(activity.getString(R.string.download_remove_message)) != null }
                    click(activity.getString(R.string.delete_episode_label))
                    await("File removed after confirmation") { !file.exists() && realm.query(Episode::class, "id == $0", id).first().find()?.fileUrl == null }
                    assertNotNull(realm.query(Episode::class, "id == $0", id).first().find())
                } else click(activity.getString(R.string.close))
            }
        } finally {
            main { activity.setContent {}; AppCompatDelegate.setApplicationLocales(originalLocale); activity.finish() }
            realm.writeBlocking { delete(query(Episode::class, "id == $0", id).find()) }
            file.delete()
        }
    }
}
