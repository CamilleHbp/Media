package ac.mdiq.podcini.ui.compose

import ac.mdiq.podcini.R
import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.Rating
import ac.mdiq.podcini.ui.actions.ActionButton
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Exercises real gestures, playlist selection and persistence without starting playback. */
class EpisodeActionSheetTest {
    @Test fun overflowRemovesOnlyTheChosenQueueOccurrenceAndKeepsPlaylistMembership() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("App initialization") { AppConfig.isInitialized.value }
        val episode = runBlocking { upsert(Episode().apply { id = getEntityId(); title = "Queue removal test" }) {} }
        val playlist = runBlocking { createPlaylist("Removal test playlist", listOf(episode)) }
        val queue = ac.mdiq.podcini.playback.actQueueFlow.value
        runBlocking { addToQueue(listOf(episode, episode), queue) }
        val entries = realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1 SORT(position ASC)", LISTENING_QUEUE_ID, episode.id).find().map { it.id }
        fun show(queue: PlayQueue, entryId: Long? = null) = main {
            activity.setContent { PodciniTheme { Surface(Modifier.fillMaxSize()) {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    EpisodeLazyColumn(listOf(episode), curQueue = queue, queueEntryIds = entryId?.let { listOf(it) })
                }
            } } }
        }
        try {
            assertEquals(2, entries.size)
            show(queue, entries.last())
            tap(episode.title!!, longPress = true)
            await("Long press starts selection") { find(activity.getString(R.string.archive_selected_count, 1)) != null }
            tap(activity.getString(R.string.archive_selection_done))
            tap(activity.getString(R.string.archive_episode_actions, episode.title))
            await("Queue removal visible") { find(activity.getString(R.string.remove_from_all_queues)) != null }
            assertNull(find(activity.getString(R.string.episode_add_listening_queue)))
            capture("queue-removal")
            tap(activity.getString(R.string.remove_from_all_queues))
            await("Only the pressed occurrence must be removed") {
                realm.query(QueueEntry::class, "id == $0", entries.last()).count().find() == 0L
            }
            assertEquals(1L, realm.query(QueueEntry::class, "id == $0", entries.first()).count().find())
            assertEquals(1L, realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1", playlist.id, episode.id).count().find())
            await("Queue action sheet dismissed") { find(activity.getString(R.string.remove_from_all_queues)) == null }
            show(playlist)
            instrumentation.waitForIdleSync()
            Thread.sleep(500) // Let the replacement Compose content receive its first layout before pressing it.
            tap(activity.getString(R.string.archive_episode_actions, episode.title))
            tap(activity.getString(R.string.library))
            tap(activity.getString(R.string.playlist_remove_named, playlist.displayName))
            await("Playlist removal must persist") {
                realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1", playlist.id, episode.id).count().find() == 0L
            }
            assertEquals(1L, realm.query(QueueEntry::class, "id == $0", entries.first()).count().find())
        } finally {
            runBlocking { realm.write {
                delete(query(QueueEntry::class, "episodeId == $0", episode.id).find())
                delete(query(Episode::class, "id == $0", episode.id).find())
                delete(query(PlayQueue::class, "id == $0", playlist.id).find())
            } }
            main { activity.finish() }
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(80)
        }
        fail(message)
    }
    private fun find(text: String, node: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
        for (i in 0 until node.childCount) find(text, node.getChild(i))?.let { return it }
        return null
    }
    private fun tap(text: String, longPress: Boolean = false) {
        await("Missing action: $text") { find(text) != null }
        val bounds = Rect().also { find(text)!!.getBoundsInScreen(it) }
        val down = SystemClock.uptimeMillis()
        fun event(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.uiAutomation.injectInputEvent(event, true) } finally { event.recycle() }
        }
        event(MotionEvent.ACTION_DOWN)
        if (longPress) Thread.sleep(700)
        event(MotionEvent.ACTION_UP)
        instrumentation.waitForIdleSync(); Thread.sleep(350)
    }
    private fun capture(name: String) {
        val review = InstrumentationRegistry.getArguments().getString("actionReview") ?: return
        instrumentation.waitForIdleSync(); Thread.sleep(500)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "actions-$review-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun longPressSelectsAndOverflowKeepsQuickAndAdvancedActions() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        await("App initialization") { AppConfig.isInitialized.value }
        val episode = runBlocking { upsert(Episode().apply {
            id = getEntityId(); title = "The art of listening"; parentTitle = "Everyday discoveries"; duration = 1_800_000
        }) {} }
        val playlist = runBlocking { createPlaylist("Weekend listening ${episode.id}") }
        var selected = false
        main { activity.setContent { PodciniTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    ArchiveEpisodeRow(episode, remember { ActionButton(episode) }, playing = false, current = false,
                        selected = false, selecting = false, isExternal = false, statusMode = StatusRowMode.Normal,
                        showActions = true, downloadProgress = null, onOpen = {}, onSelect = { selected = true }, onAction = null)
                }
            }
        } } }
        fun label(id: Int) = activity.getString(id)
        fun open() = tap(activity.getString(R.string.archive_episode_actions, episode.title))
        fun member(queueId: Long) = realm.query(QueueEntry::class, "queueId == $0 AND episodeId == $1", queueId, episode.id).count().find() == 1L
        try {
            tap(episode.title!!, longPress = true)
            await("Long press selects directly") { selected }
            assertNull(find(label(R.string.library)))
            selected = false
            open()
            await("Quick actions visible") { find(label(R.string.library)) != null }
            assertNull(find(label(R.string.episode_favourite)))
            assertNotNull(find(label(R.string.browse_save_later)))
            assertNull(find(label(R.string.playlist_add)))
            assertNotNull(find(label(R.string.episode_add_listening_queue)))
            assertNull(find(label(R.string.remove_from_all_queues)))
            assertNull(find(label(R.string.set_rating_label)))
            assertFalse(selected)
            capture("quick")
            tap(label(R.string.library))
            tap(label(R.string.episode_favourite))
            await("Favourite must persist") { episodeById(episode.id)!!.rating >= Rating.GOOD.code }
            open(); tap(label(R.string.library)); tap(label(R.string.episode_unfavourite))
            await("Unfavourite must persist") { episodeById(episode.id)!!.rating == Rating.UNRATED.code }
            open(); tap(label(R.string.browse_save_later))
            await("Listen later must save to its playlist") { member(0L) }
            assertFalse(member(LISTENING_QUEUE_ID))
            open()
            await("Saved state visible") { find(label(R.string.context_remove_later)) != null }
            tap(label(R.string.context_remove_later))
            await("Listen later removal must persist") { !member(0L) }
            open(); tap(label(R.string.browse_save_later))
            await("Listen later can be saved again") { member(0L) }
            open()
            tap(label(R.string.library))
            tap(label(R.string.playlist_add))
            await("Playlist destination is visible") {
                instrumentation.uiAutomation.clearCache()
                if (find(playlist.name) != null) return@await true
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@await false
                fun reveal(node: AccessibilityNodeInfo): Boolean {
                    if (node.isEditable) return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, episode.id.toString())
                    })
                    if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
                    return (0 until node.childCount).any { node.getChild(it)?.let(::reveal) == true }
                }
                reveal(root)
                false
            }
            capture("playlist")
            tap(playlist.name)
            await("Chosen playlist must receive the item") { member(playlist.id) }
            assertFalse(member(LISTENING_QUEUE_ID))
            tap(activity.getString(R.string.archive_episode_actions, episode.title))
            tap(label(R.string.episode_add_listening_queue))
            await("Listening queue must receive the item") { member(LISTENING_QUEUE_ID) }
            open()
            await("Queued items offer removal instead of add") { find(label(R.string.remove_from_all_queues)) != null }
            assertNull(find(label(R.string.episode_add_listening_queue)))
            capture("queued-library-item")
            tap(label(R.string.remove_from_all_queues))
            await("Removal from library menu must persist") { !member(LISTENING_QUEUE_ID) }
            assertTrue(member(playlist.id))
            open()
            await("Removed items offer add again") { find(label(R.string.episode_add_listening_queue)) != null }
            assertNull(find(label(R.string.remove_from_all_queues)))
            tap(label(R.string.episode_add_listening_queue))
            await("Item can be added again") { member(LISTENING_QUEUE_ID) }
            open()
            capture("saved")
            tap(label(R.string.library)); capture("more")
            repeat(4) {
                if (find(label(R.string.archive_select)) == null) {
                    fun scroll(node: AccessibilityNodeInfo?): Boolean {
                        if (node == null) return false
                        if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
                        for (i in 0 until node.childCount) if (scroll(node.getChild(i))) return true
                        return false
                    }
                    scroll(instrumentation.uiAutomation.rootInActiveWindow); Thread.sleep(400)
                }
            }
            tap(label(R.string.archive_select))
            await("Selection callback must work") { selected }
        } finally {
            runBlocking { realm.write {
                delete(query(QueueEntry::class, "episodeId == $0", episode.id).find())
                delete(query(Episode::class, "id == $0", episode.id).find())
                delete(query(PlayQueue::class, "id == $0", playlist.id).find())
            } }
            main { activity.finish() }
        }
    }
}
