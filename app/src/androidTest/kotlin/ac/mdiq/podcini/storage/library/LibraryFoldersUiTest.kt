package ac.mdiq.podcini.storage.library

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.screens.*
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Synthetic examples for native UI verification; fixtures are removed after capture. */
class LibraryFoldersUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun waitUntil(message: String, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            // The automation cache can retain the old app-bar label after a Compose destination change.
            if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.clearCache()
            if (predicate()) return
            Thread.sleep(80)
        }
        if (InstrumentationRegistry.getArguments().getString("folderReview") == "true") {
            fun describe(node: AccessibilityNodeInfo?): String = if (node == null) "" else
                "${node.text} | ${node.contentDescription} | visible=${node.isVisibleToUser}\n" +
                    (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
            File(instrumentation.targetContext.getExternalFilesDir(null), "folders-failure.txt").writeText(message + "\n" + describe(instrumentation.uiAutomation.rootInActiveWindow))
            capture("failure")
        }
        fail(message)
    }
    private fun shell(command: String) { instrumentation.uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).use { it.readBytes() } } }
    private fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
        for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
        return null
    }
    private fun click(text: String) {
        waitUntil("Visible control: $text") { find(text)?.isVisibleToUser == true }
        val bounds = android.graphics.Rect(); find(text)!!.getBoundsInScreen(bounds)
        val down = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.uiAutomation.injectInputEvent(event, true); event.recycle()
        }
    }
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("folderReview") != "true") return
        main { ac.mdiq.podcini.utils.UserErrors.clear(); ac.mdiq.podcini.ui.compose.commonMessage = null }
        instrumentation.waitForIdleSync(); Thread.sleep(1000)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "folders-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun open(destination: LibraryDestination, expected: String) {
        main { openLibrary(destination) }
        waitUntil("Browser opened: $expected") { find(expected)?.isVisibleToUser == true }
        Thread.sleep(500)
    }

    @Test fun emptyMoodBrowserOpensDeviceFolders() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            waitUntil("Application initialization") { AppConfig.isInitialized.value }
            open(LibraryDestination("tag", tag = "Mood"), "No moods yet")
            capture("empty-mood")
            click("Device folders")
            waitUntil("Folder picker entry point") { find("Add folder")?.isVisibleToUser == true }
            val id = ac.mdiq.podcini.shared.getEntityId()
            try {
                realm.writeBlocking {
                    copyToRealm(Episode().apply {
                        this.id = id; title = "Evening song"; contentKind = "music"; tags.add("Mood/Chill")
                    })
                }
                open(LibraryDestination("tag", tag = "Mood"), "Chill")
                capture("populated-mood")
                click("Chill")
                waitUntil("Track in selected mood") { find("Evening song")?.isVisibleToUser == true }
            } finally { realm.writeBlocking { delete(query(Episode::class, "id == $0", id).find()) } }
        } finally { main { activity.finish() } }
    }

    @Test fun foldersHaveNativeNavigationAndLocalizedManagement() = reviewFolders(includeScan = true)

    @Test fun folderBrowsingKeepsMaintenanceOutOfTheContent() = reviewFolders(includeScan = false)

    private fun reviewFolders(includeScan: Boolean) {
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
        shell("dumpsys deviceidle whitelist +${context.packageName}")
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val before = realm.query(Episode::class).find().map { it.id }.toSet()
        val previous = realm.copyFromRealm(appPrefsFlow!!.value)
        val provider = android.net.Uri.parse("content://studio.camille.podcini.foldertest")
        try {
            val uri = android.net.Uri.parse(context.contentResolver.call(provider, "seed", context.packageName, null)!!.getString("uri"))
            val rootId = runBlocking {
                val id = LibraryFolders.connect(uri)
                WorkManager.getInstance(context).cancelUniqueWork("library-folders").result.get()
                LibraryFolders.scanAll()
                id
            }
            runBlocking {
                upsert(realm.query(LibraryFolder::class, "id == $0", rootId).first().find()!!) { it.name = "Audio collection" }
                upsert(appPrefsFlow!!.value) { it.theme = "0"; it.dont_ask_again_unrestricted_background = true }
            }
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }
            open(LibraryDestination("folders"), "Audio collection")
            assertNull("Completed scans do not occupy browsing space", find("Scan complete"))
            assertNull("Ready status is replaced by a useful media count", find("Up to date"))
            assertNotNull(find("1 media item"))
            assertNotNull(find("Add folder"))
            assertNull(find("Refresh folders"))
            if (!includeScan) {
                click("Device folders options")
                waitUntil("Refresh is available in folder options") { find("Refresh folders")?.isVisibleToUser == true }
                click("Manage folders")
                waitUntil("Folder management is available") { find("App storage") != null }
                open(LibraryDestination("folders"), "Audio collection")
            }
            capture("phone-light-roots")
            click("Audio collection"); click("Music"); click("Night")
            waitUntil("Physical media is visible") { find("Track") != null || find("Track.wav") != null }
            capture("phone-light-media")
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            waitUntil("Back restores parent") { find("Night") != null }
            runBlocking { upsert(appPrefsFlow!!.value) { it.theme = "1" } }
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fr")) }
            shell("settings put system font_scale 1.3")
            Thread.sleep(1200)
            open(LibraryDestination("folderManage"), "Gérer les dossiers")
            capture("phone-dark-fr-large")
            shell("wm size 1600x2560"); shell("wm density 240"); shell("settings put system font_scale 1.0")
            Thread.sleep(1500)
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }
            runBlocking { upsert(appPrefsFlow!!.value) { it.theme = "0" } }
            open(LibraryDestination("folderManage"), "Manage folders")
            capture("tablet-light-manage")
            runBlocking { upsert(LibraryFileMove().apply { id = "folder-review-paused"; paused = true; name = "Example.wav" }) {} }
            waitUntil("Paused move status") { find("Move paused") != null }
            assertTrue(find("Resume / retry")!!.isEnabled)
            var pauseNode = find("Pause after this file")
            var disabled = false
            while (pauseNode != null) {
                if (!pauseNode.isEnabled) disabled = true
                pauseNode = pauseNode.parent
            }
            assertTrue("Pause control is disabled while paused", disabled)
            capture("tablet-paused-move")

            runBlocking { upsert(appPrefsFlow!!.value) { it.theme = "1" } }
            open(LibraryDestination("folders", folderId = rootId), "Music")
            capture("tablet-dark-folder")
            if (!includeScan) return
            context.contentResolver.call(provider, "many", "50", null)
            context.contentResolver.call(provider, "readDelay", "200", null)
            shell("wm size reset"); shell("wm density reset")
            runBlocking {
                val manager = WorkManager.getInstance(context)
                val request = androidx.work.OneTimeWorkRequestBuilder<LibraryFolderWorker>().build()
                manager.enqueue(request).result.get()
                val notifications = context.getSystemService(android.app.NotificationManager::class.java)
                try {
                    waitUntil("Determinate scan progress") { LibraryFolders.progress.value.phase == "indexing" && LibraryFolders.progress.value.mediaDone > 0 }
                    assertEquals(51, LibraryFolders.progress.value.mediaTotal)
                    waitUntil("Scan notification is visible") { notifications.activeNotifications.any { it.notification.channelId == "library_scans" && it.notification.extras.getInt(android.app.Notification.EXTRA_PROGRESS_MAX) == 51 } }
                    val notice = notifications.activeNotifications.first { it.notification.channelId == "library_scans" }.notification
                    assertTrue(notice.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
                    assertEquals(51, notice.extras.getInt(android.app.Notification.EXTRA_PROGRESS_MAX))
                    // Storage operations can acquire their lock before the full scan finishes.
                    kotlinx.coroutines.withTimeout(5000) { LibraryFolders.serialized { } }
                    assertTrue(LibraryFolders.progress.value.active)
                    main { openLibrary(LibraryDestination("items")) }
                    waitUntil("Media screen remains usable during scan") { find("Media")?.isVisibleToUser == true }
                    assertTrue(LibraryFolders.progress.value.active)
                    shell("cmd statusbar expand-notifications")
                    Thread.sleep(800)
                    capture("scan-notification")
                    fun scanTitle(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString()?.startsWith("Scanning media:") == true) return node
                        for (i in 0 until node.childCount) scanTitle(node.getChild(i))?.let { return it }
                        return null
                    }
                    var parent = scanTitle(instrumentation.uiAutomation.rootInActiveWindow)
                    var expand: AccessibilityNodeInfo? = null
                    while (parent != null && expand == null) { expand = find("Expand", parent); parent = parent.parent }
                    expand?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    capture("scan-notification-expanded")
                    shell("cmd statusbar collapse")
                    notice.contentIntent.send()

                    upsert(appPrefsFlow!!.value) { it.theme = "0" }
                    open(LibraryDestination("folderManage"), "Scanning library…")
                    capture("scan-phone-light")
                    upsert(appPrefsFlow!!.value) { it.theme = "1" }
                    main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fr")) }
                    shell("settings put system font_scale 1.3")
                    waitUntil("French scan status") { find("Analyse de la bibliothèque…") != null }
                    capture("scan-phone-dark-fr-large")
                    shell("wm size 1600x2560"); shell("wm density 240"); shell("settings put system font_scale 1.0")
                    Thread.sleep(1200)
                    capture("scan-tablet-dark-fr")
                } finally {
                    context.contentResolver.call(provider, "readDelay", "0", null)
                    waitUntil("Worker finishes") { manager.getWorkInfoById(request.id).get()?.state?.isFinished == true }
                    assertEquals(androidx.work.WorkInfo.State.SUCCEEDED, manager.getWorkInfoById(request.id).get()!!.state)
                    waitUntil("Temporary scan notification removed") { notifications.activeNotifications.none { it.notification.channelId == "library_scans" } }
                }
            }
            assertEquals(51, LibraryFolders.progress.value.mediaDone)
            assertEquals(0, LibraryFolders.progress.value.issues)
            context.contentResolver.call(provider, "readDelay", "200", null)
            runBlocking {
                val manager = WorkManager.getInstance(context)
                val request = androidx.work.OneTimeWorkRequestBuilder<LibraryFolderWorker>().build()
                manager.enqueue(request).result.get()
                waitUntil("Scan running before interruption") { LibraryFolders.progress.value.phase == "indexing" && LibraryFolders.progress.value.mediaDone > 0 }
                manager.cancelWorkById(request.id).result.get()
                waitUntil("Cancelled scan stopped") { LibraryFolders.progress.value.phase == "interrupted" }
                waitUntil("Cancelled scan notification removed") {
                    context.getSystemService(android.app.NotificationManager::class.java).activeNotifications.none { it.notification.channelId == "library_scans" }
                }
            }
            assertEquals("interrupted", LibraryFolders.progress.value.phase)
            assertTrue(LibraryFolders.progress.value.mediaDone < LibraryFolders.progress.value.mediaTotal)
            assertEquals(0L, realm.query(LibraryFolder::class, "status == 'scanning'").count().find())


        } finally {
            context.contentResolver.call(provider, "readDelay", "0", null)
            shell("wm size reset"); shell("wm density reset"); shell("settings put system font_scale 1.0")
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList()) }
            runBlocking { upsert(previous) {} }
            realm.writeBlocking {
                query(LibraryFileMove::class, "id == $0", "folder-review-paused").first().find()?.let { delete(it) }
                query(LibraryLocation::class).find().filter { it.folderId.contains("foldertest") }.forEach { delete(it) }
                query(LibraryFolder::class).find().filter { it.id.contains("foldertest") }.forEach { delete(it) }
                query(Episode::class).find().filter { it.id !in before }.forEach { delete(it) }
                query(Feed::class).find().filter { it.downloadUrl?.contains("foldertest") == true }.forEach { delete(it) }
            }
            main { activity.finish() }
        }
    }
}
