package ac.mdiq.podcini.storage.database

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.playback.*
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.model.*
import ac.mdiq.podcini.storage.specs.EnqueueLocation
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xilinjia.krdb.UpdatePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DuplicateListeningQueueTest {
    @Test fun appendShuffleUndoAndPlaybackPreserveEveryOccurrence() {
        val inst = InstrumentationRegistry.getInstrumentation()
        fun await(message: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 20000
            while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(50)
            assertTrue(message, condition())
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        inst.startActivitySync(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("App initialized") { AppConfig.isInitialized.value }
        val saved = realm.copyFromRealm(actQueueFlow.value)
        val savedEntries = saved.entries.map { realm.copyFromRealm(it) }
        val ids = List(2) { getEntityId() }
        val wave = File(inst.targetContext.cacheDir, "duplicate-listening-test.wav")
        val size = 16000 * 2 * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        wave.outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
        fun entries() = realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().toList()
        fun session() = realm.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
        try {
            inst.runOnMainSync { theatres[0].mPlayerFlow.value?.pause(false) }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find())
                ids.mapIndexed { index, id -> copyToRealm(Episode().apply {
                    this.id = id; title = "Duplicate test $index"; contentKind = if (index == 0) "podcast" else "music"
                    fileUrl = wave.absolutePath; mimeType = "audio/wav"; duration = 2000
                }) }
            }
            val media = ids.map { episodeById(it)!! }
            runBlocking { addToQueue(media, session(), EnqueueLocation.BACK) }
            val original = entries().map { it.id }
            runBlocking { addToQueue(listOf(media[0], media[0], media[1]), session(), EnqueueLocation.BACK) }
            val order = entries().map { it.id }
            assertEquals(original, order.take(2))
            assertEquals(5, order.toSet().size)
            assertEquals(listOf(ids[0], ids[1], ids[0], ids[0], ids[1]), entries().map { it.episodeId })
            refreshListeningQueue()
            // The row predates the latest save, and its new queue entry has a different ID.
            upsertBlk(media[0]) { it.position = 800 }
            inst.runOnMainSync { PlaybackStarter(media[0], order[2]).setStartNow(false).start() }
            await("Explicit repeated occurrence selected") { theatres[0].mPlayerFlow.value?.currentQueueEntryId?.value == order[2] }
            val player = theatres[0].mPlayerFlow.value!!
            await("Prepared without autoplay") { player.isPrepared }
            inst.runOnMainSync { assertEquals(800, player.getPosition()) }
            assertEquals(800, episodeById(ids[0])!!.position)
            runBlocking { shuffleListeningQueue(); shuffleListeningQueue() }
            assertEquals(order, entries().map { it.id })
            runBlocking(Dispatchers.IO) {
                replaceListeningQueue(capturePlaybackSnapshot(listOf(media[1])), ids[1], "Replacement", confirmSwitch = false)
                undoListeningQueue()
            }
            assertEquals(listOf(ids[0], ids[1], ids[0], ids[0], ids[1]), entries().map { it.episodeId })
            val restoredOrder = entries().map { it.id }
            assertEquals(restoredOrder[2], session().currentEntryId)
            inst.runOnMainSync { player.refreshPlaylistOrigin() }
            assertEquals(restoredOrder[2], player.currentQueueEntryId.value)

            // Jump to a repeated podcast occurrence, then let real ExoPlayer completion
            // advance through the adjacent repeat and music and stop at the queue end.
            inst.runOnMainSync { PlaybackStarter(media[0], restoredOrder[0]).start() }
            await("Playback started") { player.isPlaying }
            await("First music occurrence plays") { player.currentQueueEntryId.value == restoredOrder[1] }
            await("Non-adjacent podcast repeat plays") { player.currentQueueEntryId.value == restoredOrder[2] }
            await("Adjacent podcast occurrence plays") { player.currentQueueEntryId.value == restoredOrder[3] }
            inst.runOnMainSync { assertTrue("Repeated podcast restarts near zero", player.getPosition() < 1500) }
            await("Final music occurrence plays") { player.currentQueueEntryId.value == restoredOrder[4] }
            await("Duplicate queue stops rather than cycling to the first occurrence") { player.isStopped }
            assertEquals(restoredOrder, entries().map { it.id })

            // Removing or moving one copy leaves the other copies intact.
            runBlocking { removeQueueEntry(restoredOrder[2]) }
            assertEquals(4, entries().size)
            assertTrue(entries().any { it.id == restoredOrder[3] })
            val reordered = entries().map { it.id }.reversed()
            runBlocking { persistEntryOrder(reordered) }
            assertEquals(reordered, entries().map { it.id })
        } finally {
            inst.runOnMainSync { theatres[0].mPlayerFlow.value?.pause(false) }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId == $0", LISTENING_QUEUE_ID).find())
                delete(query(Episode::class, "id IN $0", ids).find())
                copyToRealm(saved, UpdatePolicy.ALL); savedEntries.forEach { copyToRealm(it) }
            }
            refreshListeningQueue(); wave.delete()
        }
    }
}
