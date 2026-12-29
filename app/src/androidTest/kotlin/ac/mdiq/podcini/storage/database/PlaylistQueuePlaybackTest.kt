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

class PlaylistQueuePlaybackTest {
    @Test fun addingWhilePausedPreservesPositionAndPlaysNewItemWithoutRestartingAtEnd() {
        val inst = InstrumentationRegistry.getInstrumentation()
        fun await(message: String, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 20000
            while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(25)
            assertTrue(message, condition())
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        inst.startActivitySync(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("Initialized") { AppConfig.isInitialized.value }
        val saved = realm.copyFromRealm(actQueueFlow.value)
        val savedEntries = saved.entries.map { realm.copyFromRealm(it) }
        val ids = List(4) { getEntityId() }
        val playlist = getEntityId()
        val wave = File(inst.targetContext.cacheDir, "playlist-sync.wav")
        val size = 16000 * 2 * 3
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        wave.outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
        fun session() = realm.query(PlayQueue::class, "id == $0", LISTENING_QUEUE_ID).first().find()!!
        fun queue() = realm.query(QueueEntry::class, "queueId == $0 SORT(position ASC)", LISTENING_QUEUE_ID).find().toList()
        try {
            inst.runOnMainSync { theatres[0].mPlayerFlow.value?.pause(false) }
            realm.writeBlocking {
                copyToRealm(PlayQueue().apply { id = playlist; name = "Live playlist" })
                ids.forEach { copyToRealm(Episode().apply {
                    id = it; title = "Live item $it"; fileUrl = wave.absolutePath; mimeType = "audio/wav"; duration = 3000
                }) }
            }
            val media = ids.map { episodeById(it)!! }
            val source = realm.query(PlayQueue::class, "id == $0", playlist).first().find()!!
            runBlocking(Dispatchers.IO) {
                addToQueue(media.take(2), source, EnqueueLocation.BACK)
                replaceListeningQueue(capturePlaybackSnapshot(media.take(2)), ids.first(), "Live playlist", playlist, confirmSwitch = false)
            }
            inst.runOnMainSync { PlaybackStarter(media.first()).setStartNow(false).start() }
            await("First item prepared") { theatres[0].mPlayerFlow.value?.let { it.isPrepared || it.isPaused } == true }
            val player = theatres[0].mPlayerFlow.value!!
            val currentEntry = player.currentQueueEntryId.value
            inst.runOnMainSync { player.seekTo(1000) }
            Thread.sleep(250)
            var position = 0
            inst.runOnMainSync { position = player.getPosition() }
            runBlocking { addToQueue(listOf(media[2]), source, EnqueueLocation.BACK) }
            await("New item joined upcoming playback") { queue().map { it.episodeId } == ids.take(3) }
            inst.runOnMainSync {
                assertEquals(position, player.getPosition())
                assertFalse(player.isPlaying)
                assertEquals(currentEntry, player.currentQueueEntryId.value)
            }
            runBlocking { removeFromQueue(source, listOf(media[0])) }
            await("Source removal observed") { ids[0] !in session().playlistSourceIds }
            assertEquals(currentEntry, player.currentQueueEntryId.value)
            assertEquals(ids[0], queue().first().episodeId)
            inst.runOnMainSync { player.play() }
            await("Second item plays") { player.curMediaFlow.value?.id == ids[1] }
            await("Removed current item leaves after advancing") { queue().none { it.episodeId == ids[0] } }
            await("Newly added item plays") { player.curMediaFlow.value?.id == ids[2] }
            await("Playback ends normally") { player.isStopped }
            runBlocking { addToQueue(listOf(media[3]), source, EnqueueLocation.BACK) }
            await("Later item joins stopped queue") { queue().any { it.episodeId == ids[3] } }
            assertTrue(player.isStopped)
            assertEquals(0L, session().currentEntryId)
            val addedEntry = queue().first { it.episodeId == ids[3] }
            runBlocking { removeQueueEntry(addedEntry.id); removeFromQueue(source, listOf(media[3])) }
            await("Explicit removal tracked") { ids[3] !in session().playlistSourceIds }
            assertTrue(ids[3] in session().playlistExcludedIds)
            runBlocking { addToQueue(listOf(media[3]), source, EnqueueLocation.BACK) }
            await("Source re-add observed") { ids[3] in session().playlistSourceIds }
            assertTrue("Excluded item stays out of this session", queue().none { it.episodeId == ids[3] })
            runBlocking { persistEntryOrder(queue().map { it.id }.reversed()) }
            assertTrue(session().playlistOrderOverridden)
        } finally {
            inst.runOnMainSync { theatres[0].mPlayerFlow.value?.let { it.pause(false); it.setAsCurMedia(null) } }
            realm.writeBlocking {
                delete(query(QueueEntry::class, "queueId IN $0", listOf(LISTENING_QUEUE_ID, playlist)).find())
                delete(query(PlayQueue::class, "id == $0", playlist).find())
                delete(query(Episode::class, "id IN $0", ids).find())
                copyToRealm(saved, UpdatePolicy.ALL); savedEntries.forEach { copyToRealm(it) }
            }
            refreshListeningQueue(); wave.delete()
        }
    }
}
