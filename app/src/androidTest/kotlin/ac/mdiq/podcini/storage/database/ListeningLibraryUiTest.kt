package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.playback.ensureAController
import ac.mdiq.podcini.playback.theatres
import android.view.accessibility.AccessibilityNodeInfo
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.screens.*
import android.content.Intent
import android.graphics.Bitmap
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.UpdatePolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ListeningLibraryUiTest {
    @Test fun browsingSavedListsLeavesTheSessionUntouched() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val packageName = instrumentation.targetContext.packageName
        val powerManager = instrumentation.targetContext.getSystemService(android.os.PowerManager::class.java)
        val wasExempt = powerManager.isIgnoringBatteryOptimizations(packageName)
        if (!wasExempt) instrumentation.uiAutomation.executeShellCommand("dumpsys deviceidle whitelist +$packageName").use {
            java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() }
        }
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val deadline = System.currentTimeMillis() + 15000
        while (!AppConfig.isInitialized.value && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertTrue(AppConfig.isInitialized.value)
        val session = realm.copyFromRealm(realm.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!)
        val entries = realm.query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find().map { realm.copyFromRealm(it) }
        val locale = AppCompatDelegate.getApplicationLocales()
        val playlistId = ac.mdiq.podcini.shared.getEntityId()
        val ids = (0..11).map { ac.mdiq.podcini.shared.getEntityId() }
        val longTitle = "29/10/26 (Partie2) Un homme condamné pour apologie du tueur de Trappes ; La mise au point de France Info sur Sarah Knafo ; Mélenchon à la conquête des gameurs ; L'Odyssée selon Musk et Grok, comment dire..."
        fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
            for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
            return null
        }
        fun await(message: String, condition: () -> Boolean) {
            val end = System.currentTimeMillis() + 15000
            while (System.currentTimeMillis() < end) {
                instrumentation.uiAutomation.clearCache()
                if (condition()) return
                Thread.sleep(100)
            }
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                File(instrumentation.targetContext.getExternalFilesDir(null), "shared-player-failure.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            fun dump(node: AccessibilityNodeInfo?, depth: Int = 0) {
                if (node == null || depth > 40) return
                if (node.isVisibleToUser) android.util.Log.e("ListeningUiFailure", "${node.className}: ${node.text} / ${node.contentDescription}")
                for (i in 0 until node.childCount) dump(node.getChild(i), depth + 1)
            }
            dump(instrumentation.uiAutomation.rootInActiveWindow)
            fail(message)
        }
        fun click(text: String) {
            await("Control visible: $text") { find(text)?.isEnabled == true }
            var node = find(text)!!
            while (!node.isClickable && node.parent != null) node = node.parent
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        fun shell(command: String) {
            instrumentation.uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } }
        }
        fun capture(name: String) {
            if (InstrumentationRegistry.getArguments().getString("libraryReview") != "true") return
            instrumentation.runOnMainSync { ac.mdiq.podcini.utils.UserErrors.clear(); ac.mdiq.podcini.ui.compose.commonMessage = null }
            instrumentation.waitForIdleSync(); Thread.sleep(900)
            val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
            val file = File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
        }
        try {
            val media = realm.writeBlocking {
                (listOf(longTitle, "A walk through the night sky", "Blue in Green") + (4..12).map { "Listening episode $it" }).mapIndexed { i, title ->
                    copyToRealm(Episode().apply { id = ids[i]; this.title = title; parentTitle = "The Observatory"; duration = 1800000
                        downloadUrl = "https://example.invalid/library-review-$i.mp3"; mimeType = "audio/mpeg"
                        contentKind = if (i == 2) "music" else "podcast"; if (i == 2) { artist = "Miles Davis"; album = "Kind of Blue" }
                    })
                }.also { media ->
                    copyToRealm(PlayQueue().apply { id = playlistId; name = "Morning listening"; removeWhenFinished = true })
                    media.forEachIndexed { i, item -> copyToRealm(QueueEntry().apply { id = ac.mdiq.podcini.shared.getEntityId(); queueId = playlistId; episodeId = item.id; position = i * 10000L }) }
                    snapshotListeningSession(media.map { it.id }, "Morning listening", playlistId, true, -1, 0)
                }
            }
            refreshListeningQueue()
            instrumentation.runOnMainSync { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")); selectPrimary(Listen, resetToRoot = true) }
            instrumentation.runOnMainSync { ensureAController() }
            await("Player ready") { theatres[0].mPlayerFlow.value != null }
            val player = theatres[0].mPlayerFlow.value!!
            instrumentation.runOnMainSync { player.setAsCurMedia(episodeById(ids.first())!!); player.setRepeat(false) }
            await("Current player visible") { find("Expand player") != null || find("Morning listening") != null }
            if (find("Expand player") != null) click("Expand player")
            await("Simplified listening header") { find("Now playing") != null && find("Morning listening") != null }
            await("Long titles leave the next episode visible") { find("A walk through the night sky") != null }
            fun titleCount(node: AccessibilityNodeInfo?): Int {
                if (node == null) return 0
                return (if (node.isVisibleToUser && node.text?.toString() == longTitle) 1 else 0) +
                    (0 until node.childCount).sumOf { titleCount(node.getChild(it)) }
            }
            assertEquals("Listen shows the current item only once", 1, titleCount(instrumentation.uiAutomation.rootInActiveWindow))
            assertNull(find("Listening queue"))
            assertNull(find("Resume listening"))
            assertNull(find("Continue to the next item"))
            click("Repeat playlist")
            await("Repeat all") { actQueueFlow.value.repeatQueue && !player.shouldRepeatFlow.value }
            click("Repeat current item")
            await("Repeat one") { !actQueueFlow.value.repeatQueue && player.shouldRepeatFlow.value }
            capture("listen-phone-repeat-one")
            click("Turn repeat off")
            await("Repeat off") { !actQueueFlow.value.repeatQueue && !player.shouldRepeatFlow.value }
            click("Shuffle")
            await("Shuffle enabled") { actQueueFlow.value.unshuffledEntryIds.isNotEmpty() }
            click("Shuffle")
            await("Shuffle restores order") { actQueueFlow.value.unshuffledEntryIds.isEmpty() }
            val transportLabels = listOf(
                instrumentation.targetContext.getString(ac.mdiq.podcini.R.string.archive_rewind, rewindSecs),
                "Play",
                instrumentation.targetContext.getString(ac.mdiq.podcini.R.string.archive_forward, fastForwardSecs),
                "Next", "Shuffle", "Repeat playlist", "Collapse player")
            fun sameControls() {
                await("Every host exposes the same transport and modes") { transportLabels.all { find(it) != null } }
            }
            sameControls()
            val seekLabel = instrumentation.targetContext.getString(ac.mdiq.podcini.R.string.archive_position)
            assertNotNull("Listen starts with the large player", find(seekLabel))
            val destinations = listOf<Pair<String, () -> Unit>>(
                "library" to { selectPrimary(Library, resetToRoot = true) },
                "search" to { selectPrimary(Search, resetToRoot = true) },
                "settings" to { navTo(Settings) },
                "listen" to { selectPrimary(Listen, resetToRoot = true) })
            for ((name, navigate) in destinations) {
                click("Collapse player")
                instrumentation.runOnMainSync { navigate() }
                await("Collapsed state follows navigation to $name") { find("Expand player") != null && find("Collapse player") == null }
                capture("shared-$name-collapsed")
                click("Expand player")
                sameControls()
                await("Correct restored player size on $name") {
                    if (name == "listen") find(seekLabel) != null else find(seekLabel) == null
                }
                capture("shared-$name-expanded")
                if (name == "library" && InstrumentationRegistry.getArguments().getString("motionReview") == "true") {
                    fun motionFrame(name: String) {
                        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
                        File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                    }
                    shell("settings put global animator_duration_scale 5")
                    Thread.sleep(300)
                    click("Collapse player")
                    Thread.sleep(100)
                    motionFrame("player-motion-closing")
                    // Reverse while the size transition is still in flight.
                    click("Expand player")
                    Thread.sleep(100)
                    motionFrame("player-motion-opening")
                    sameControls()
                    Thread.sleep(1500)
                    assertNull("Reversing a transition removes the outgoing hidden view", find("Expand player"))
                    shell("settings put global animator_duration_scale 1")
                }
            }
            instrumentation.runOnMainSync { psState = PSState.Expanded }
            await("Full player opened") { find("Close full player") != null }
            sameControls()
            click("Morning listening")
            await("Shared playlist link leaves the full player") { psState == PSState.PartiallyExpanded && backStack.lastOrNull() == Queues(playlistId) }
            instrumentation.runOnMainSync { selectPrimary(Listen, resetToRoot = true); psState = PSState.Expanded }
            await("Full player opened") { find("Close full player") != null }
            sameControls()
            click("Collapse player")
            await("Full player uses the shared toggle") { find("Expand player") != null }
            instrumentation.runOnMainSync { psState = PSState.PartiallyExpanded }
            await("Full player collapse persists on return") { find("Expand player") != null && find("Collapse player") == null }
            val popup = instrumentation.startActivitySync(Intent(instrumentation.targetContext, ac.mdiq.podcini.activity.PlayerUIActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("Popup uses the persisted collapsed state") { find("Expand player") != null }
            click("Expand player")
            sameControls()
            capture("shared-popup-expanded")
            instrumentation.runOnMainSync { popup.finish() }
            sameControls()
            capture("library-review-phone-listen")
            fun scroll(forward: Boolean) {
                fun scrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (node.isScrollable && node.isVisibleToUser) return node
                    for (i in 0 until node.childCount) scrollable(node.getChild(i))?.let { return it }
                    return null
                }
                instrumentation.uiAutomation.waitForIdle(150, 5000)
                await("Episode list is ready after closing the popup") { scrollable(instrumentation.uiAutomation.rootInActiveWindow) != null }
                instrumentation.uiAutomation.clearCache()
                assertTrue(scrollable(instrumentation.uiAutomation.rootInActiveWindow)?.performAction(
                    if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true)
                instrumentation.waitForIdleSync(); Thread.sleep(600)
            }
            scroll(true)
            capture("listen-phone-scroll-transition")
            await("Mini player appears after the top card leaves the viewport") { find("Collapse player") != null && titleCount(instrumentation.uiAutomation.rootInActiveWindow) == 1 }
            assertNull("Scrolled Listen uses the medium dock, not the large panel", find(seekLabel))
            sameControls()
            capture("listen-phone-scrolled-player")
            click("Collapse player")
            await("Collapsed player keeps the title and playback time") { find("Expand player") != null && find("00:00 / 30:00") != null && titleCount(instrumentation.uiAutomation.rootInActiveWindow) == 1 }
            capture("listen-phone-scrolled-hidden")
            click("Expand player")
            await("Mini player can be restored") { find("Collapse player") != null && titleCount(instrumentation.uiAutomation.rootInActiveWindow) == 1 }
            scroll(false)
            if (find("Collapse player") == null) scroll(false)
            capture("listen-phone-returned-top")
            await("Returning to the top keeps one player with integrated controls") { find("Collapse player") != null && titleCount(instrumentation.uiAutomation.rootInActiveWindow) == 1 }
            await("Returning to the header restores the large presentation") { find(seekLabel) != null }
            click("Collapse player")
            await("Top player collapses in place") { find("Expand player") != null && find("00:00 / 30:00") != null }
            capture("listen-phone-top-collapsed")
            click("Expand player")
            await("Top player restores its session controls") { find("Shuffle") != null && find("Morning listening") != null }
            if (InstrumentationRegistry.getArguments().getString("libraryReview") == "true") {
                instrumentation.runOnMainSync { psState = PSState.Expanded }
                capture("tonal-phone-player")
                shell("cmd uimode night yes")
                capture("tonal-phone-player-dark")
                shell("cmd uimode night no")
                instrumentation.runOnMainSync { psState = PSState.PartiallyExpanded; navTo(Settings) }
                capture("tonal-phone-settings")
                instrumentation.runOnMainSync { selectPrimary(Search, resetToRoot = true) }
                capture("tonal-phone-search")
            }
            instrumentation.runOnMainSync { selectPrimary(Library, resetToRoot = true) }
            await("Browsing still exposes the compact player") { titleCount(instrumentation.uiAutomation.rootInActiveWindow) == 1 }
            capture("library-review-phone-library")
            instrumentation.runOnMainSync { navTo(Queues(playlistId)) }
            capture("library-review-phone-playlist")
            assertEquals(ids, realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().map { it.episodeId })
            if (InstrumentationRegistry.getArguments().getString("libraryReview") == "true") {
                instrumentation.uiAutomation.executeShellCommand("wm size 1600x2560").close()
                instrumentation.uiAutomation.executeShellCommand("wm density 240").close()
                Thread.sleep(800)
                instrumentation.runOnMainSync { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fr")); selectPrimary(Listen, resetToRoot = true) }
                capture("library-review-tablet-fr")
                shell("wm size reset"); shell("wm density reset")
                shell("cmd uimode night yes"); shell("settings put system font_scale 1.5")
                Thread.sleep(1200)
                capture("listen-phone-fr-dark-large")
                instrumentation.runOnMainSync { selectPrimary(Library, resetToRoot = true) }
                capture("medium-phone-fr-dark-large")
                shell("wm size 864x1920"); shell("wm density 432")
                Thread.sleep(800)
                capture("medium-narrow-fr-dark-large")
            }
        } finally {
            if (!wasExempt) shell("dumpsys deviceidle whitelist -$packageName")
            if (InstrumentationRegistry.getArguments().getString("libraryReview") == "true") {
                instrumentation.uiAutomation.executeShellCommand("wm size reset").close()
                instrumentation.uiAutomation.executeShellCommand("wm density reset").close()
            }
            if (InstrumentationRegistry.getArguments().getString("libraryReview") == "true") {
                shell("cmd uimode night no"); shell("settings put system font_scale 1.0")
            }
            instrumentation.runOnMainSync {
                theatres[0].mPlayerFlow.value?.let { it.setRepeat(false); it.setAsCurMedia(null) }
                AppCompatDelegate.setApplicationLocales(locale); selectPrimary(Listen, resetToRoot = true)
            }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId IN $0", listOf(LISTENING_QUEUE_ID, playlistId)).find())
                delete(query(PlayQueue::class, "id == $0", playlistId).find())
                delete(query(Episode::class, "id IN $0", ids).find())
                copyToRealm(session, UpdatePolicy.ALL)
                entries.forEach { copyToRealm(it) }
            }
            refreshListeningQueue()
        }
    }
}
