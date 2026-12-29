package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.R
import ac.mdiq.podcini.sourcing.searcher.SearchScope
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.ui.screens.*
import ac.mdiq.podcini.storage.library.mediaParentFolder
import ac.mdiq.podcini.storage.library.openFolder
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Real database and native UI; all example library records are temporary fixtures. */
class LibraryBrowseUiTest {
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
        if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true") {
            fun describe(node: AccessibilityNodeInfo?): String = if (node == null) "" else
                "${node.text} | ${node.contentDescription} | visible=${node.isVisibleToUser}\n" +
                    (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
            File(instrumentation.targetContext.getExternalFilesDir(null), "browse-failure.txt").writeText(message + "\n" + describe(instrumentation.uiAutomation.rootInActiveWindow))
            capture("failure")
        }
        fun dump(node: AccessibilityNodeInfo?): String = if (node == null) "" else
            "${node.text} | ${node.contentDescription}\n" + (0 until node.childCount).joinToString("") { dump(node.getChild(it)) }
        android.util.Log.e("LibraryBrowseFailure", message + "\n" + dump(instrumentation.uiAutomation.rootInActiveWindow))
        fail(message)
    }
    private fun shell(command: String) { instrumentation.uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).use { it.readBytes() } } }
    private fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
        for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
        return null
    }
    private fun actionable(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) {
            var parent: AccessibilityNodeInfo? = node
            while (parent != null) { if (parent.isClickable) return node; parent = parent.parent }
        }
        for (i in 0 until node.childCount) actionable(text, node.getChild(i))?.let { return it }
        return null
    }
    private fun click(text: String) {
        instrumentation.uiAutomation.waitForIdle(150, 5000)
        waitUntil("Visible control: $text") { actionable(text) != null }
        val bounds = android.graphics.Rect(); actionable(text)!!.getBoundsInScreen(bounds)
        val down = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.uiAutomation.injectInputEvent(event, true); event.recycle()
        }
        instrumentation.uiAutomation.waitForIdle(150, 5000)
    }
    private fun editor(node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) return node
        for (index in 0 until node.childCount) editor(node.getChild(index))?.let { return it }
        return null
    }
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("libraryBrowseReview") != "true") return
        main { ac.mdiq.podcini.utils.UserErrors.clear(); ac.mdiq.podcini.ui.compose.commonMessage = null }
        instrumentation.waitForIdleSync(); Thread.sleep(1000)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "browse-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun open(destination: LibraryDestination, expected: String) {
        main { openLibrary(destination) }
        waitUntil("Browser opened: $expected") { find(expected)?.isVisibleToUser == true }
        Thread.sleep(500)
    }

    fun holdFolder(label: String) {
        waitUntil("Folder available to hold: $label") { actionable(label) != null }
        instrumentation.uiAutomation.waitForIdle(250, 5000)
        val bounds = android.graphics.Rect()
        actionable(label)!!.getBoundsInScreen(bounds)
        shell("input swipe ${bounds.centerX()} ${bounds.centerY()} ${bounds.centerX()} ${bounds.centerY()} 800")
    }

    @Test fun tagSearchRecoveryAndSearchGuidanceFollowTheActiveScope() {
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val missing = "unmatched-night-recordings"
        fun visible(text: String) = waitUntil(text) { find(text)?.isVisibleToUser == true }
        fun discoveryActions(visible: Boolean) {
            for (id in listOf(R.string.search_browse, R.string.search_add_url))
                assertEquals(activity.getString(id), visible, find(activity.getString(id))?.isVisibleToUser == true)
        }
        try {
            main { selectPrimary(Music, resetToRoot = true) }
            visible(activity.getString(R.string.browse_tag_folders))
            visible(activity.getString(R.string.library_playlists))
            assertNull(find(activity.getString(R.string.browse_device_folders)))
            capture("music-shortcuts")
            capture("music-front-row")
            main { openLibrary(LibraryDestination("tags", filter = LibraryFilter(text = missing))) }
            visible(activity.getString(R.string.tag_folder_no_matches, missing))
            capture("tag-search-empty")
            click(activity.getString(R.string.browse_clear_search))
            waitUntil("Tag search cleared") { editor()?.text?.toString() != missing && find(activity.getString(R.string.tag_folder_no_matches, missing)) == null }
            click(activity.getString(R.string.tag_folder_jump))
            visible(activity.getString(R.string.tag_folder_search))
            val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, missing) }
            assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            visible(activity.getString(R.string.tag_folder_no_matches, missing))
            capture("tag-picker-empty")
            click(activity.getString(R.string.close))
            main { openEverywhereSearch(scope = SearchScope.All) }
            visible(activity.getString(R.string.search_start_body))
            discoveryActions(true)
            click(activity.getString(R.string.search_library_only))
            visible(activity.getString(R.string.search_start_library))
            discoveryActions(false)
            click(activity.getString(R.string.library_podcasts))
            visible(activity.getString(R.string.search_start_saved_podcasts))
            discoveryActions(false)
            click(activity.getString(R.string.search_include_online))
            visible(activity.getString(R.string.search_start_podcasts))
            discoveryActions(true)
            click(activity.getString(R.string.episodes_label))
            visible(activity.getString(R.string.search_start_episodes))
            discoveryActions(false)
            capture("search-episodes")
            click(activity.getString(R.string.library_playlists))
            visible(activity.getString(R.string.search_start_playlists))
            discoveryActions(false)
            val url = "https://example.invalid/scope-test"
            val urlInput = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, url) }
            assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, urlInput))
            visible(activity.getString(R.string.search_in_your_library))
            assertNull(find(activity.getString(R.string.search_preview)))
            visible(activity.getString(R.string.search_advanced))
            assertNull(find(activity.getString(R.string.search_add_url)))
            assertNull(find(activity.getString(R.string.search_directories)))
            click(activity.getString(R.string.library_podcasts))
            visible(activity.getString(R.string.search_preview))
        } finally {
            main { activity.finish() }
        }
    }

    @Test fun scopedMissCanRevealAnExistingPlaylistWithoutSearchingOnline() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val id = ac.mdiq.podcini.shared.getEntityId()
        val name = "Evening field recordings"
        fun visible(text: String) = waitUntil(text) { find(text)?.isVisibleToUser == true }
        try {
            realm.writeBlocking { copyToRealm(PlayQueue().apply { this.id = id; this.name = name }) }
            main { openEverywhereSearch(query = name, scope = SearchScope.Episodes) }
            visible(activity.getString(R.string.search_no_saved_episodes, name))
            val broaden = activity.getString(R.string.search_show_library_matches)
            visible(broaden)
            capture("scoped-search-miss")
            click(broaden)
            visible(activity.getString(R.string.search_include_online))
            waitUntil("Matching playlist can be opened") { find(activity.getString(R.string.search_in_your_library)) != null && find(broaden) == null && editor()?.text?.toString() == name && actionable(name) != null }
            assertNull(find(activity.getString(R.string.search_online_podcasts)))
            capture("scoped-search-recovered")
            val missing = "xyz-unmatched-field-recording"
            main { openEverywhereSearch(query = missing, scope = SearchScope.Playlists) }
            visible(activity.getString(R.string.search_no_saved_playlists, missing))
            assertNull(find(broaden))
        } finally {
            realm.writeBlocking { delete(query(PlayQueue::class, "id == $0", id).find()) }
            main { activity.finish() }
        }
    }

    @Test fun localizedTagPathFindsTheSameTrackInBrowserAndPicker() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val id = ac.mdiq.podcini.shared.getEntityId()
        val track = "Night at the observatory"
        val leaf = "Soirée"
        val query = "concerts / soiree"
        try {
            realm.writeBlocking { copyToRealm(Episode().apply {
                this.id = id
                title = track
                contentKind = "music"
                mimeType = "audio/mpeg"
                downloadUrl = "https://example.invalid/$id.mp3"
                tags.add("Genre/Concerts/$leaf")
            }) }
            main { openLibrary(LibraryDestination("tags", musicOnly = true, filter = LibraryFilter(text = query))) }
            waitUntil("Tag list matches the displayed path without accents") { actionable(leaf) != null }
            capture("tag-path-list")
            click(activity.getString(R.string.tag_folder_jump))
            waitUntil("Picker retains the tag search and the matching branch") {
                editor()?.text?.toString() == query && actionable(leaf) != null
            }
            capture("tag-path-picker")
            click(leaf)
            waitUntil("Chosen tag shows its track") { find(track)?.isVisibleToUser == true }
        } finally {
            realm.writeBlocking { delete(query(Episode::class, "id == $0", id).find()) }
            main { activity.finish() }
        }
    }

    @Test fun downloadedEpisodeOpensItsOwnDirectoryInFiles() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val folder = File(context.getExternalFilesDir("media"), "Location test ${System.nanoTime()}")
        val download = File(folder, "Episode location test.mp3")
        try {
            assertTrue(folder.mkdir())
            assertTrue(download.createNewFile())
            val parent = requireNotNull(mediaParentFolder(activity, 0, android.net.Uri.fromFile(download).toString()))
            assertEquals(parent, mediaParentFolder(activity, 0, download.absolutePath))
            assertNull(mediaParentFolder(activity, 0, "https://example.invalid/episode.mp3"))
            val document = android.provider.DocumentsContract.getDocumentId(parent)
            assertEquals("downloads/${folder.name}", document)
            var error: Int? = null
            main { error = runBlocking { openFolder(activity, parent) } }
            assertNull(error)
            waitUntil("Native Files displays the stored episode") {
                val window = instrumentation.uiAutomation.rootInActiveWindow
                window?.packageName != context.packageName && find(download.name, window)?.isVisibleToUser == true
            }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        } finally {
            download.delete()
            folder.delete()
            main { activity.finish() }
        }
    }

    @Test fun cancellingFolderRemovalKeepsTheSelectedBranch() {
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val leaf = "Quartets and quintets"
        val parent = "Tags/Concert recordings/Chamber music"
        val path = "$parent/$leaf"
        val previousTags = decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).emptyTags
        try {
            runBlocking { updateLibraryPreferences { it.copy(emptyTags = it.emptyTags + path) } }
            open(LibraryDestination("tag", tag = parent), "Chamber music")
            holdFolder(leaf)
            val readablePath = listOf("Concert recordings", "Chamber music", leaf).joinToString(" › ")
            waitUntil("Full folder hierarchy is readable") { find(readablePath)?.isVisibleToUser == true }
            capture("folder-actions-large")
            val remove = activity.getString(ac.mdiq.podcini.R.string.browse_remove_tag)
            if (actionable(remove) == null) {
                val bounds = android.graphics.Rect()
                find(readablePath)!!.getBoundsInScreen(bounds)
                val height = activity.resources.displayMetrics.heightPixels
                shell("input swipe ${bounds.centerX()} ${height * 8 / 10} ${bounds.centerX()} ${height / 3} 350")
            }
            click(remove)
            waitUntil("Removal confirms the exact branch") {
                find(activity.getString(ac.mdiq.podcini.R.string.browse_remove_tag_hint, readablePath, 0)) != null
            }
            click(activity.getString(ac.mdiq.podcini.R.string.cancel_label))
            waitUntil("Cancelling keeps the folder in its parent") { actionable(leaf) != null }
        } finally {
            if (path !in previousTags) runBlocking { updateLibraryPreferences { it.copy(emptyTags = it.emptyTags - path) } }
            main { activity.finish() }
        }
    }

    @Test fun tabPlaylistsFollowContentsAndNewEmptyListsStayInTheirTab() {
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Initialized") { AppConfig.isInitialized.value }
        val music = ac.mdiq.podcini.shared.getEntityId()
        val podcast = ac.mdiq.podcini.shared.getEntityId()
        val lists = List(4) { ac.mdiq.podcini.shared.getEntityId() }
        val names = listOf("Fixture tracks", "Fixture episodes", "Fixture mixed", "Fixture smart")
        fun addEntry(list: Long, media: Long) = realm.writeBlocking {
            copyToRealm(QueueEntry().apply { id = ac.mdiq.podcini.shared.getEntityId(); queueId = list; episodeId = media })
        }
        fun label(id: Int) = activity.getString(id)
        val created = "Fixture new music list"
        try {
            realm.writeBlocking {
                copyToRealm(Episode().apply { id = music; title = "Fixture song"; contentKind = "music" })
                copyToRealm(Episode().apply { id = podcast; title = "Fixture show"; contentKind = "podcast" })
                lists.forEachIndexed { index, list -> copyToRealm(PlayQueue().apply {
                    id = list; name = names[index]
                    if (index == 3) { smart = true; ruleKind = "music" }
                }) }
            }
            addEntry(lists[0], music); addEntry(lists[1], podcast)
            addEntry(lists[2], music); addEntry(lists[2], podcast)
            main { selectPrimary(Music, resetToRoot = true) }
            waitUntil("Music shortcuts ready") { actionable(label(R.string.browse_tag_folders)) != null }
            assertNull(find(label(R.string.browse_device_folders)))
            click(label(ac.mdiq.podcini.R.string.browse_tag_folders))
            click(label(ac.mdiq.podcini.R.string.archive_back))
            capture("music-folder-shortcuts")
            click(label(ac.mdiq.podcini.R.string.library_playlists))
            waitUntil("Music and mixed playlists") { listOf(0, 2, 3).all { find(names[it]) != null } }
            assertNull(find(names[1]))
            click(label(ac.mdiq.podcini.R.string.playlist_new))
            click(label(ac.mdiq.podcini.R.string.playlist_name))
            waitUntil("Playlist name is editable") { editor()?.isVisibleToUser == true }
            val name = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, created) }
            assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, name))
            waitUntil("Complete playlist name entered") { editor()?.text?.toString() == created }
            click(label(ac.mdiq.podcini.R.string.ux_playlist_create))
            waitUntil("Empty Music playlist is visible") { find(created) != null }
            main { selectPrimary(Podcasts, resetToRoot = true) }
            click(label(ac.mdiq.podcini.R.string.library_playlists))
            waitUntil("Podcast and mixed playlists") { find(names[1]) != null && find(names[2]) != null }
            assertNull(find(names[0])); assertNull(find(names[3])); assertNull(find(created))
            addEntry(lists[0], podcast)
            waitUntil("Playlist becomes mixed without leaving the screen") { find(names[0]) != null }
            click(label(ac.mdiq.podcini.R.string.playlist_new))
            waitUntil("Podcast playlist editor") { find(label(ac.mdiq.podcini.R.string.playlist_name)) != null }
        } finally {
            main { activity.finish() }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId IN $0", lists).find())
                delete(query(PlayQueue::class, "id IN $0 OR name == $1", lists, created).find())
                delete(query(Episode::class, "id IN $0", listOf(music, podcast)).find())
            }
        }
    }

    @Test fun podcastToolbarKeepsSearchOptionalAndSecondaryActionsReachable() {
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val wasExempt = power.isIgnoringBatteryOptimizations(context.packageName)
        if (!wasExempt) shell("dumpsys deviceidle whitelist +${context.packageName}")
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val locale = AppCompatDelegate.getApplicationLocales()
        val feedId = ac.mdiq.podcini.shared.getEntityId()
        val ids = (0..3).map { ac.mdiq.podcini.shared.getEntityId() }
        val title = "La Matinée Est Tienne, par Samuel Etienne"
        fun label(id: Int) = activity.getString(id)
        fun sortChoiceVisible(node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): Boolean {
            if (node == null) return false
            return (node.isVisibleToUser && node.className?.toString() == "android.widget.RadioButton") ||
                (0 until node.childCount).any { sortChoiceVisible(node.getChild(it)) }
        }
        try {
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }
            realm.writeBlocking {
                copyToRealm(Feed().apply { id = feedId; this.title = title; author = "Samuel Etienne"; keepUpdated = false })
                listOf("Mapping the Moon", "Life in the deep ocean", "A guide to the night sky", "First light").forEachIndexed { index, name ->
                    copyToRealm(Episode().apply { id = ids[index]; this.title = name; this.feedId = feedId
                        duration = 1_500_000; mimeType = "audio/mpeg"; contentKind = "podcast"
                        downloadUrl = "https://example.invalid/toolbar-$index.mp3" })
                }
            }
            val destination = LibraryDestination("podcast", feedId = feedId, title = title, group = "items")
            open(destination, title)
            waitUntil("Episodes visible") { find("Mapping the Moon")?.isVisibleToUser == true }
            assertNull("Search is collapsed initially", editor())
            assertNull("Author is not a separate header row", find("Samuel Etienne"))
            capture("podcast-compact-en")
            click(label(ac.mdiq.podcini.R.string.bulk_select_items))
            waitUntil("Selection replaces browser tools") { find(label(ac.mdiq.podcini.R.string.archive_selection_done)) != null && find(label(ac.mdiq.podcini.R.string.archive_filter)) == null }
            click("Mapping the Moon")
            waitUntil("Toolbar entry selects rows") { find(activity.getString(ac.mdiq.podcini.R.string.archive_selected_count, 1)) != null }
            capture("podcast-selection")
            click(label(ac.mdiq.podcini.R.string.archive_selection_done))
            waitUntil("Closing selection restores browser tools") { find(label(ac.mdiq.podcini.R.string.archive_filter)) != null }
            click(label(ac.mdiq.podcini.R.string.browse_search_episodes))
            waitUntil("Search editor opened") { editor() != null }
            val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Moon") }
            assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            waitUntil("Search narrows visible episodes") { find("Life in the deep ocean") == null && find("Mapping the Moon") != null }
            click(label(ac.mdiq.podcini.R.string.browse_clear_search))
            waitUntil("Cleared search restores episodes") { find("Life in the deep ocean") != null }
            click(label(ac.mdiq.podcini.R.string.browse_search_episodes))
            waitUntil("Search collapses") { editor() == null }
            click(label(ac.mdiq.podcini.R.string.archive_sort))
            waitUntil("Sort options shown") { sortChoiceVisible() }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            waitUntil("Sort options dismissed") { !sortChoiceVisible() && find(label(ac.mdiq.podcini.R.string.archive_filter)) != null }
            click(label(ac.mdiq.podcini.R.string.archive_filter))
            waitUntil("Filter editor shown") { find(label(ac.mdiq.podcini.R.string.browse_quick_filters)) != null }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            waitUntil("Filter editor dismissed") { find(label(ac.mdiq.podcini.R.string.browse_quick_filters)) == null }
            click(context.getString(ac.mdiq.podcini.R.string.context_destination_options, title))
            waitUntil("Secondary podcast actions reachable") {
                    find(label(ac.mdiq.podcini.R.string.browse_podcast_details)) != null && find("Samuel Etienne") != null
            }
            capture("podcast-overflow")
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            shell("settings put system font_scale 1.3"); shell("cmd uimode night yes")
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fr")) }
            open(destination, title)
            capture("podcast-fr-large-dark")
            shell("wm size 1600x2560"); shell("wm density 240"); shell("settings put system font_scale 1.0")
            open(destination, title)
            capture("podcast-tablet")
        } finally {
            shell("wm size reset"); shell("wm density reset"); shell("settings put system font_scale 1.0"); shell("cmd uimode night no")
            main { AppCompatDelegate.setApplicationLocales(locale); selectPrimary(Library, resetToRoot = true) }
            realm.writeBlocking { delete(query(Episode::class, "id IN $0", ids).find()); delete(query(Feed::class, "id == $0", feedId).find()) }
            if (!wasExempt) shell("dumpsys deviceidle whitelist -${context.packageName}")
            main { activity.finish() }
        }
    }

    @Test fun browsePinFilterAndTagBranchPreserveLibraryAndListeningSession() {
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val wasExempt = power.isIgnoringBatteryOptimizations(context.packageName)
        if (!wasExempt) shell("dumpsys deviceidle whitelist +${context.packageName}")
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitUntil("Application initialization") { AppConfig.isInitialized.value }
        val previous = realm.copyFromRealm(realm.query(AppPrefs::class).first().find()!!)
        val locale = AppCompatDelegate.getApplicationLocales()
        val oldEpisodeTags = realm.query(Episode::class).find().associate { it.id to it.tags.toSet() }
        val oldFeedTags = realm.query(Feed::class).find().associate { it.id to it.tags.toSet() }
        val oldPlaylistTags = realm.query(PlayQueue::class).find().associate { it.id to Triple(it.tags.toSet(), it.ruleTag, it.ruleBrowseFilter) }
        val sessionEntries = realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().map { it.episodeId }
        val feedId = ac.mdiq.podcini.shared.getEntityId()
        val mediaIds = (0..5).map { ac.mdiq.podcini.shared.getEntityId() }
        var smartId = 0L
        val review = InstrumentationRegistry.getArguments().getString("libraryBrowseReview") == "true"
        try {
            realm.writeBlocking {
                copyToRealm(Feed().apply { id = feedId; title = "The Observatory"; author = "Maya Chen"; keepUpdated = false; tags.add("Tags/Science/Astronomy") })
                listOf("Mapping the Moon", "Life in the deep ocean", "A guide to the night sky", "First light", "Blue hour", "Night walk").forEachIndexed { index, name ->
                    copyToRealm(Episode().apply {
                        id = mediaIds[index]; title = name; duration = 1_500_000; mimeType = "audio/mpeg"
                        downloadUrl = "https://example.invalid/browse-fixture-$index.mp3"
                        if (index == 0) fileUrl = "file:///browse-fixture-download.mp3"
                        if (index == 0 || index == 3) tags.addAll(listOf("Tags/Mixed/Evening", "Tags/Nuit/Evening"))
                        if (index < 3) { this.feedId = feedId; contentKind = if (index == 0) "video" else "podcast"; tags.add(if (index == 1) "Tags/Science/Biology" else "Tags/Study") }
                        else { contentKind = "music"; artist = "Maya Chen"; albumArtist = "Maya Chen"; album = "Night Studies"; trackNumber = index - 2; tags.add("Genre/Ambient") }
                    })
                }
                query(AppPrefs::class).first().find()!!.apply { theme = "system"; themeBlack = false; useDynamicThemes = false; libraryBrowsePreferences = "" }
            }
            main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")); selectPrimary(Library, resetToRoot = true) }
            shell("cmd uimode night no"); shell("settings put system font_scale 1.0")
            runBlocking { updateLibraryPreferences { it.copy(pins = listOf(
                LibraryPin("fixture-science", "Science", LibraryDestination("tag", tag = "Tags/Science")),
                LibraryPin("fixture-music", "Evening music", LibraryDestination("items", filter = LibraryFilter(kind = "music"))))) } }
            fun searchFolder(text: String) {
                val args = android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                waitUntil("Folder search is editable") { editor()?.isVisibleToUser == true }
                assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }
            fun renameFolder(from: String, to: String) {
                holdFolder(from)
                waitUntil("Action sheet identifies the selected folder") {
                    find(from)?.isVisibleToUser == true &&
                        actionable(context.getString(ac.mdiq.podcini.R.string.rename)) != null
                }
                if (from == "Ambient") capture("folder-edit")
                click(context.getString(ac.mdiq.podcini.R.string.rename))
                waitUntil("Editor targets the selected folder") { editor()?.text?.toString() == from }
                val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, to) }
                assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                click(context.getString(ac.mdiq.podcini.R.string.library_save))
            }
            open(LibraryDestination("tags", musicOnly = true), "Tags")
            renameFolder("Ambient", "Atmospheric")
            waitUntil("Renamed genre appears in the same parent") {
                actionable("Atmospheric") != null &&
                    realm.query(Episode::class, "id == $0", mediaIds[3]).first().find()?.tags?.contains("Genre/Atmospheric") == true
            }
            click(context.getString(ac.mdiq.podcini.R.string.tag_folder_jump))
            searchFolder("mospher")
            renameFolder("Atmospheric", "Ambient")
            waitUntil("Editing in the picker restores the genre name") { actionable("Ambient") != null }
            for ((tab, expected, other) in listOf(Triple(Music, "First light", "Mapping the Moon"), Triple(Podcasts, "Mapping the Moon", "First light"))) {
                main { selectPrimary(tab, resetToRoot = true) }
                val options = if (tab == Music) "Music options" else "Podcasts options"
                waitUntil("Scoped browser is ready") { actionable(options) != null }
                if (tab == Music) {
                    assertNull(find(context.getString(R.string.tag_folder_jump)))
                    click(context.getString(R.string.browse_tag_folders))
                }
                click(context.getString(ac.mdiq.podcini.R.string.tag_folder_jump))
                searchFolder("evening")
                waitUntil("Matching folders show distinct parent paths") {
                    find("Mixed") != null && find("Nuit") != null
                }
                if (tab == Music) capture("folder-jump")
                searchFolder("no matching branch")
                waitUntil("Unmatched search") { find(context.getString(ac.mdiq.podcini.R.string.tag_folder_no_matches, "no matching branch")) != null }
                searchFolder("mixed / EVENING")
                waitUntil("Search narrows by full path") { find("Mixed") != null && find("Nuit") == null }
                holdFolder("Evening")
                waitUntil("Sheet distinguishes the selected Evening folder") { find("Mixed › Evening")?.isVisibleToUser == true }
                if (tab == Music) capture("nested-folder-actions")
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitUntil("Dismissing folder actions keeps the picker query") {
                    editor()?.text?.toString() == "mixed / EVENING" && actionable("Evening") != null
                }
                click("Evening")
                waitUntil("Jump selects media in this tab") { find(expected) != null }
                assertNull(find(other))
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                if (tab == Podcasts) {
                    waitUntil("Back returns to the starting tab") { actionable(options) != null }
                    click("Tags")
                }
                if (tab == Music) {
                    assertNull(find("Genre"))
                }
                waitUntil("Mixed branch is visible") { find("Mixed") != null }
                if (tab == Music) assertNull(find("Science"))
                click("Mixed")
                click("Evening")
                waitUntil("Folder displays the current tab's media") { find(expected) != null }
                assertNull(find(other))
                capture(if (tab == Music) "music-tag-folder" else "podcast-tag-folder")
                click(context.getString(ac.mdiq.podcini.R.string.archive_settings))
                waitUntil("App settings opens directly") { backStack.lastOrNull() == Settings && find("Search settings")?.isVisibleToUser == true }
                instrumentation.uiAutomation.waitForIdle(300, 5000)
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitUntil("Settings returns to the scoped folder") { find(expected) != null }
            }
            val filtered = LibraryDestination("tag", tag = "Tags/Mixed/Evening", podcastOnly = true,
                filter = LibraryFilter(text = "Moon", downloaded = true, descendants = true))
            open(filtered, "Evening")
            click(context.getString(ac.mdiq.podcini.R.string.tag_folder_jump))
            searchFolder("astronomy")
            click("Astronomy")
            waitUntil("Sibling jump keeps the media search and download filter") {
                find("Mapping the Moon") != null && find("Downloads") != null && editor()?.text?.toString() == "Moon"
            }
            click(context.getString(ac.mdiq.podcini.R.string.tag_folder_jump))
            searchFolder("unmatched")
            click(context.getString(ac.mdiq.podcini.R.string.close))
            waitUntil("Closing the sheet leaves the selected branch and filter intact") {
                find("Astronomy") != null && find("Downloads") != null && find("Mapping the Moon") != null
            }
            open(LibraryDestination(), "Library")
            assertNull(find("Pinned"))
            assertNull(find("Evening music"))
            capture("phone-library")
            assertTrue(decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).homeCards)
            click("Library options")
            click("Show as list")
            waitUntil("List layout saved") { !decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).homeCards }
            waitUntil("List descriptions visible") { find("Your shows and their episodes")?.isVisibleToUser == true }
            capture("phone-library-list")
            click("Podcasts")
            waitUntil("List opens the podcast browser") { find("The Observatory")?.isVisibleToUser == true }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            waitUntil("Back retains the home list layout") { find("Your shows and their episodes")?.isVisibleToUser == true }
            click("Library options")
            click("Show as cards")
            waitUntil("Cards layout saved") { decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).homeCards }
            waitUntil("Cards replace list descriptions") { find("Your shows and their episodes") == null }
            assertEquals(2, decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).pins.size)
            click("Music")
            waitUntil("Music shows tracks") { find("First light") != null }
            assertNull(find("Mapping the Moon"))
            click("Albums")
            click("Night Studies")
            waitUntil("Music album opens its tracks") { find("First light") != null }
            open(LibraryDestination(), "Library")
            click("Tags")
            click("Science")
            waitUntil("Nested tag children") { find("Astronomy") != null }
            capture("phone-tag")
            val scopeSwitch = context.getString(ac.mdiq.podcini.R.string.browse_include_nested)
            click(scopeSwitch)
            waitUntil("Including descendants shows media from child folders") { find("Mapping the Moon") != null }
            click(scopeSwitch)
            waitUntil("Exact folder scope hides child media and keeps subfolders") {
                find("Mapping the Moon") == null && find("Astronomy") != null
            }
            click("Astronomy")
            waitUntil("Inherited podcast tag reaches episodes") { find("Mapping the Moon") != null }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            waitUntil("Back restores parent tag") { find("Subfolders") != null && find("Astronomy") != null }
            open(LibraryDestination("creator", creator = "Maya Chen"), "Maya Chen")
            capture("phone-creator")
            open(LibraryDestination("albums", grid = true), "Night Studies")
            click("Night Studies")
            waitUntil("Album tracks") { find("First light") != null }
            capture("phone-album")
            open(LibraryDestination("tag", tag = "Tags/Science"), "Science")
            click("Filter")
            waitUntil("Filter editor") { find("Quick filters") != null }
            click("Unfinished")
            capture("phone-filters")
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            // The editor was cancelled; the browser has no applied Unfinished chip.
            waitUntil("Draft dismissed") { find("Quick filters") == null }
            assertNull(find("Unfinished"))
            click("Filter")
            waitUntil("Reopened editor discards the cancelled draft") { find(context.getString(ac.mdiq.podcini.R.string.filter_none_active)) != null }
            click("Unfinished")
            click("Show 3 results")
            waitUntil("Applied chip stays visible") { find("Unfinished") != null }
            assertNull(find("Pin"))
            open(LibraryDestination("tag", tag = "Tags/Science"), "Science")
            val rule = LibraryFilter(scopeTag = "Tags/Science", tags = listOf("Tags/Study"), creators = listOf("Maya Chen"), maxMinutes = 30)
            val saved = runBlocking { createPlaylist("Library browse fixture", rules = PlayQueue().apply { smart = true; ruleBrowseFilter = rule.encode() }) }
            smartId = saved.id
            realm.writeBlocking { query(PlayQueue::class, "id == $0", smartId).first().find()!!.tags.add("Tags/Science") }
            waitUntil("Source metadata has reached the feed index") { feedsMap[feedId] != null }
            val actual = runBlocking { playlistItems(saved) }.map { it.id }.filter { it in mediaIds }.toSet()
            assertEquals(setOf(mediaIds[0], mediaIds[2]), actual)
            val downloads = LibraryFilter(downloaded = true)
            open(LibraryDestination("tag", tag = "Tags/Science", filter = downloads.copy(descendants = false)), "Science")
            waitUntil("Child counts use the child's scope even in exact-tag mode") { find("1 media item") != null }
            assertNotNull(find("0 media items"))
            capture("phone-tag-filtered")
            click("Astronomy")
            waitUntil("Child count agrees with filtered results") { find("Mapping the Moon") != null && find("1 media item") != null }
            assertNull(find("Life in the deep ocean"))
            val creatorFilter = LibraryFilter(creators = listOf("Maya Chen"))
            val excludedFilter = LibraryFilter(excludedTags = listOf("Tags/Science/Biology"))
            for ((filter, label) in listOf(downloads to "Downloads", excludedFilter to "Exclude: Science › Biology",
                creatorFilter to "Creators: Maya Chen")) {
                open(LibraryDestination("tag", tag = "Tags/Science", filter = filter), "Science")
                waitUntil("Media filter applied: $label") { find(label) != null }
                click("Playlists")
                waitUntil("Playlist filters explicitly suspended") { find(context.getString(ac.mdiq.podcini.R.string.browse_playlist_filters_paused)) != null }
                assertNull(find(label))
                assertNull(find(context.getString(ac.mdiq.podcini.R.string.archive_clear_filters)))
                waitUntil("Tag scope still applies to playlists") { find("Library browse fixture") != null }
                if (filter == downloads) capture("phone-playlists-paused")
                click("Media")
                waitUntil("Media filter restored: $label") { find(label) != null && find("Mapping the Moon") != null }
            }
            open(LibraryDestination("tag", tag = "Tags/Science"), "Science")
            runBlocking { editLibraryTag("Tags/Science", "Tags/Learning/Science") }
            val after = realm.query(PlayQueue::class, "id == $0", smartId).first().find()!!
            assertEquals("Tags/Learning/Science", decodeLibraryFilter(after.ruleBrowseFilter)!!.scopeTag)
            val persisted = decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences)
            assertEquals("Tags/Learning/Science", persisted.pins.first().destination.tag)
            assertTrue(realm.query(Feed::class, "id == $0", feedId).first().find()!!.tags.contains("Tags/Learning/Science/Astronomy"))
            runBlocking { editLibraryTag("Tags/Learning/Science", "Tags/Science") }
            assertEquals(sessionEntries, realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().map { it.episodeId })
            assertEquals(6, realm.query(Episode::class, "id IN $0", mediaIds).find().size)
            if (review) {
                shell("cmd uimode night yes"); shell("settings put system font_scale 1.3")
                main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fr")) }
                open(LibraryDestination(), "Bibliothèque")
                capture("phone-library-fr-large-dark")
                click("Options de Bibliothèque")
                click("Afficher en liste")
                waitUntil("French list visible") { !decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).homeCards }
                capture("phone-library-list-fr-large-dark")
                click("Options de Bibliothèque")
                click("Afficher en cartes")
                waitUntil("French cards saved") { decodeBrowsePreferences(realm.query(AppPrefs::class).first().find()!!.libraryBrowsePreferences).homeCards }
                open(LibraryDestination("tag", tag = "Tags/Science"), "Science")
                capture("phone-fr-large-dark")
                click("Filtrer")
                capture("phone-fr-filters")
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                shell("wm size 1600x2560"); shell("wm density 240"); shell("settings put system font_scale 1.0"); shell("cmd uimode night no")
                main { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }
                open(LibraryDestination(), "Library")
                capture("tablet-library")
                open(LibraryDestination("tag", tag = "Tags/Science"), "Science")
                capture("tablet-tag")
            }
        } finally {
            if (review) { shell("wm size reset"); shell("wm density reset"); shell("settings put system font_scale 1.0"); shell("cmd uimode night no") }
            main { AppCompatDelegate.setApplicationLocales(locale); selectPrimary(Library, resetToRoot = true) }
            realm.writeBlocking {
                oldEpisodeTags.forEach { (id, tags) -> query(Episode::class, "id == $0", id).first().find()?.let { it.tags.clear(); it.tags.addAll(tags) } }
                oldFeedTags.forEach { (id, tags) -> query(Feed::class, "id == $0", id).first().find()?.let { it.tags.clear(); it.tags.addAll(tags) } }
                oldPlaylistTags.forEach { (id, saved) -> query(PlayQueue::class, "id == $0", id).first().find()?.let { it.tags.clear(); it.tags.addAll(saved.first); it.ruleTag = saved.second; it.ruleBrowseFilter = saved.third } }
                delete(query(QueueEntry::class, "queueId == $0", smartId).find())
                delete(query(PlayQueue::class, "id == $0", smartId).find())
                delete(query(Episode::class, "id IN $0", mediaIds).find())
                delete(query(Feed::class, "id == $0", feedId).find())
                query(AppPrefs::class).first().find()!!.apply { theme = previous.theme; themeBlack = previous.themeBlack; useDynamicThemes = previous.useDynamicThemes; libraryBrowsePreferences = previous.libraryBrowsePreferences }
            }
            if (!wasExempt) shell("dumpsys deviceidle whitelist -${context.packageName}")
            main { activity.finish() }
        }
    }
}
