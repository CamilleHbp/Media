package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.playback.*
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.ui.actions.ActionButton
import ac.mdiq.podcini.ui.screens.AVPlayerVM
import ac.mdiq.podcini.ui.screens.prefscreens.*
import ac.mdiq.podcini.sync.SynchronizationSettings
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.UpdatePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ContextualStateUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context get() = inst.targetContext
    private fun main(block: () -> Unit) = inst.runOnMainSync(block)
    private fun label(id: Int) = context.getString(id)
    private fun find(text: String, node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
        for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
        return null
    }
    private fun control(text: String): AccessibilityNodeInfo? {
        var node = find(text) ?: return null
        while (!node.isClickable && !node.isCheckable && node.parent != null && node.className?.toString() != "android.widget.Button") node = node.parent
        return node
    }
    private fun await(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < deadline) {
            inst.uiAutomation.clearCache()
            inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button2")?.firstOrNull {
                it.text?.toString()?.uppercase() in listOf("LATER", "PLUS TARD")
            }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (condition()) return
            Thread.sleep(100)
        }
        fun describe(node: AccessibilityNodeInfo?): String = if (node == null) "" else
            "${node.text} | ${node.contentDescription} | ${node.isVisibleToUser}\n" + (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
        File(context.getExternalFilesDir(null), "context-state-failure.txt").writeText(message + "\n" + describe(inst.uiAutomation.rootInActiveWindow))
        capture("failure")
        fail(message)
    }
    private fun click(text: String) {
        await("Enabled action: $text") { control(text)?.let { it.isEnabled && it.isClickable } == true }
        assertTrue(control(text)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        inst.waitForIdleSync()
    }
    private fun capture(name: String) {
        inst.waitForIdleSync(); Thread.sleep(1500)
        val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
        File(context.getExternalFilesDir(null), "context-state-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun withActivity(language: String = "en", block: (MainActivity) -> Unit) {
        val manager = context.getSystemService(android.app.LocaleManager::class.java)
        val previous = manager.applicationLocales
        main { manager.applicationLocales = android.os.LocaleList.forLanguageTags(language) }
        inst.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try { await("App initialized") { AppConfig.isInitialized.value }; block(activity) }
        finally { main { activity.finish(); manager.applicationLocales = previous } }
    }

    @Test fun finishedEpisodeCanBeMarkedUnplayed() = withActivity { checkFinished(it, "en") }
    @Test fun finishedEpisodeCanBeMarkedUnplayedInFrench() = withActivity("fr") { checkFinished(it, "fr") }
    private fun checkFinished(activity: MainActivity, language: String) {
        val item = runBlocking { upsert(Episode().apply { id = getEntityId(); title = "A completed episode"; duration = 60000; setPlayState(EpisodeState.PLAYED) }) {} }
        fun revealAction(text: String) {
            fun scroll(node: AccessibilityNodeInfo?): Boolean {
                if (node == null) return false
                if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
                return (0 until node.childCount).any { scroll(node.getChild(it)) }
            }
            await("Library action visible: $text") {
                if (find(text) != null) true else {
                    scroll(inst.uiAutomation.rootInActiveWindow)
                    false
                }
            }
        }
        try {
            main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                val change by remember { realm.query(Episode::class, "id == $0", item.id).first().asFlow() }.collectAsState(initial = null)
                val current = change?.obj ?: item
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    ArchiveEpisodeRow(current, remember { ActionButton(current) }, playing = false, current = false,
                        selected = false, selecting = false, isExternal = false, statusMode = StatusRowMode.Normal,
                        showActions = true, downloadProgress = null, onOpen = {}, onSelect = {}, onAction = null)
                }
            } } } }
            click(context.getString(R.string.archive_episode_actions, item.title))
            click(label(R.string.library))
            revealAction(label(R.string.context_mark_unplayed))
            assertNull(find(label(R.string.archive_mark_played)))
            assertNull("No media source means no play-only action", find(label(R.string.play_only_item)))
            capture("$language-finished-episode")
            click(label(R.string.context_mark_unplayed))
            await("Unplayed state persisted") { episodeById(item.id)?.playState == EpisodeState.UNPLAYED.code }
            assertEquals(0, episodeById(item.id)!!.position)
            await("Completed sheet dismissal") { find(label(R.string.library)) == null }
            inst.waitForIdleSync(); Thread.sleep(400)
            click(context.getString(R.string.archive_episode_actions, item.title))
            click(label(R.string.library))
            revealAction(label(R.string.archive_mark_played))
        } finally { realm.writeBlocking { delete(query(Episode::class, "id == $0", item.id).find()) } }
    }

    @Test fun signOutRequiresConfirmationAndCancelPreservesAccount() = withActivity("fr") { activity ->
        val previous = realm.copyFromRealm(syncPrefs)
        try {
            upsertBlk(syncPrefs) { it.SELECTED_SYNC_PROVIDER = "NEXTCLOUD_GPODDER"; it.PREF_USERNAME = null; it.PREF_PASSWORD = null; it.PREF_HOSTNAME = "https://example.invalid" }
            main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { SynchronizationScreen() }
            } } } }
            click(label(R.string.synchronization_logout))
            await("Sign-out explains scope") { find(label(R.string.context_sign_out_hint)) != null }
            assertTrue(SynchronizationSettings.isSyncProviderConnected)
            capture("fr-sign-out")
            click(label(R.string.cancel_label))
            await("Cancel closes confirmation") { find(label(R.string.context_sign_out_hint)) == null }
            assertTrue(SynchronizationSettings.isSyncProviderConnected)
        } finally { realm.writeBlocking { copyToRealm(previous, UpdatePolicy.ALL) } }
    }

    @Test fun nextTracksQueueAndBookmarkUndoPreservesExistingMark() = withActivity { activity ->
        val saved = realm.copyFromRealm(actQueueFlow.value)
        val savedEntries = saved.entries.map { realm.copyFromRealm(it) }
        val ids = List(2) { getEntityId() }
        val wave = File(context.cacheDir, "context-player.wav")
        val size = 16000 * 2 * 60
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        wave.outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
        try {
            main { theatres[0].mPlayerFlow.value?.pause(false) }
            realm.writeBlocking { ids.forEach { copyToRealm(Episode().apply {
                id = it; title = "Playback controls"; fileUrl = wave.absolutePath; mimeType = "audio/wav"; duration = 60000; marks.add(0L)
            }) } }
            val media = ids.map { episodeById(it)!! }
            runBlocking(Dispatchers.IO) { replaceListeningQueue(capturePlaybackSnapshot(media), ids.first(), "Context test", confirmSwitch = false) }
            main { PlaybackStarter(media.first()).setStartNow(false).start() }
            await("Player prepared") { theatres[0].mPlayerFlow.value?.let { it.isPrepared || it.isPaused } == true }
            val player = theatres[0].mPlayerFlow.value!!
            main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { CurrentItemPlayer(); ArchivePlayerTools(remember { AVPlayerVM(0) }) }
            } } } }
            await("Next enabled with successor") { control(label(R.string.archive_next))?.isEnabled == true }
            runBlocking { removeFromQueue(actQueueFlow.value, listOf(media.last())) }
            await("Next disabled at queue end") { control(label(R.string.archive_next))?.isEnabled == false }
            await("Shuffle disabled for one item") { control(label(R.string.ui_shuffle))?.isEnabled == false }
            capture("en-end-of-queue")
            click(label(R.string.archive_bookmark))
            await("Existing bookmark feedback") { find(label(R.string.archive_add_note)) != null }
            assertNull("Existing bookmarks must not offer destructive undo", find(label(R.string.archive_undo)))
            main { player.seekTo(1000) }
            Thread.sleep(500)
            click(label(R.string.archive_bookmark))
            await("New bookmark offers undo") { find(label(R.string.archive_undo)) != null }
            click(label(R.string.archive_undo))
            await("Undo preserves original mark") { episodeById(ids.first())!!.marks.toList() == listOf(0L) }
        } finally {
            main { theatres[0].mPlayerFlow.value?.let { it.pause(false); it.setAsCurMedia(null) } }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find())
                delete(query(Episode::class, "id IN $0", ids).find())
                copyToRealm(saved, UpdatePolicy.ALL); savedEntries.forEach { copyToRealm(it) }
            }
            refreshListeningQueue(); wave.delete()
        }
    }
    @Test fun localDeletionRequiresParentSettingAndExplicitConfirmation() = withActivity { activity ->
        val previous = realm.copyFromRealm(appPrefsFlow!!.value)
        fun scroll(node: AccessibilityNodeInfo? = inst.uiAutomation.rootInActiveWindow): Boolean {
            if (node == null) return false
            if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
            for (i in 0 until node.childCount) if (scroll(node.getChild(i))) return true
            return false
        }
        try {
            upsertBlk(appPrefsFlow!!.value) { it.autoDelete = false; it.autoDeleteLocal = false }
            main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { NetworkStorageScreen(section = "downloads") }
            } } } }
            repeat(15) {
                inst.uiAutomation.clearCache()
                if (find(label(R.string.pref_auto_local_delete_title)) == null) { scroll(); Thread.sleep(200) }
            }
            await("Local deletion disabled without playback cleanup") { control(label(R.string.pref_auto_local_delete_title))?.isEnabled == false }
            assertNotNull(find(label(R.string.context_enable_cleanup_first)))
            capture("en-cleanup-dependency")
            click(label(R.string.settings_delete_after_playback))
            await("Local deletion enabled by parent") { control(label(R.string.pref_auto_local_delete_title))?.isEnabled == true }
            click(label(R.string.pref_auto_local_delete_title))
            await("Explicit confirmation required") { commonConfirms.isNotEmpty() }
            assertFalse(appPrefsFlow!!.value.autoDeleteLocal)
            assertEquals(label(R.string.pref_auto_local_delete_title), commonConfirms.last().title)
            assertEquals(R.string.context_enable_local_deletion, commonConfirms.last().confirmRes)
        } finally {
            main { commonConfirms.clear() }
            upsertBlk(appPrefsFlow!!.value) { it.autoDelete = previous.autoDelete; it.autoDeleteLocal = previous.autoDeleteLocal }
        }
    }

    @Test fun aboutVersionAndManualUpdateAreActions() = withActivity { checkAbout(it, "en") }
    @Test fun aboutVersionAndManualUpdateAreActionsInFrench() = withActivity("fr") { checkAbout(it, "fr") }
    private fun checkAbout(activity: MainActivity, language: String) {
        main { activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { AboutScreen() }
        } } } }
        val version = "${ac.mdiq.podcini.BuildConfig.VERSION_NAME} (${ac.mdiq.podcini.BuildConfig.VERSION_CODE})"
        await("Actual installed version visible") { find(version) != null }
        assertNotNull(find(context.getString(R.string.app_installed_version, ac.mdiq.podcini.BuildConfig.VERSION_NAME, ac.mdiq.podcini.BuildConfig.VERSION_CODE)))
        click(label(R.string.podcini_version))
        main {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            assertEquals("${context.getString(R.string.app_name)} $version", clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
        capture("$language-about")
        val resource = context.resources.getIdentifier("camille_update_checking", "string", context.packageName)
        assertNotEquals(0, resource)
        val checking = context.getString(resource)
        val event = inst.uiAutomation.executeAndWaitForEvent({ click(label(R.string.app_check_updates)) },
            { it.eventType == android.view.accessibility.AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && it.text.any { text -> text.toString().contains(checking) } }, 15000)
        assertNotNull("Manual update check starts and reports status", event)
        event.recycle()
    }

}
