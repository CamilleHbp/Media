package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.activity.MainActivity
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.playback.PlaybackStarter
import ac.mdiq.podcini.playback.theatres
import ac.mdiq.podcini.shared.getEntityId
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.model.Episode
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LyricsPlaybackIsolationTest {
    @Test fun stalledAndFailedLyricsNeverHoldUpAudioOrTheNextSong() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val activity = inst.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        AppConfig.awaitInitialized()
        val wave = File(ctx.cacheDir, "lyrics-isolation.wav")
        val size = 16000 * 2 * 60
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        wave.outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
        val items = (1..3).map { number -> upsert(Episode().apply {
            id = getEntityId(); title = "Lyrics isolation $number"; artist = "Fixture"; contentKind = "music"
            duration = 60000; fileUrl = wave.absolutePath; mimeType = "audio/wav"
        }) {} }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var stalled: Job? = null
        suspend fun startAndHear(item: Episode) {
            inst.runOnMainSync { PlaybackStarter(item).setStartNow(true).start() }
            withTimeout(6000) {
                while (true) {
                    var audible = false
                    inst.runOnMainSync {
                        val player = theatres[0].mPlayerFlow.value
                        audible = player?.curMediaFlow?.value?.id == item.id && player.isPlaying && player.getPlayerPosition() >= 200
                    }
                    if (audible) break
                    delay(50)
                }
            }
        }
        try {
            // Hold exactly the same per-recording lock that a slow provider lookup holds.
            stalled = launch(Dispatchers.IO) {
                LyricsRepository.lookup(Song(items[0]), online = false) { entered.complete(Unit); release.await() }
            }
            withTimeout(5000) { entered.await() }
            startAndHear(items[0])
            assertFalse("Audio started before the lookup was released", stalled.isCompleted)
            release.complete(Unit)
            stalled.cancelAndJoin()

            // Exercise a real repository exception, including the automatic playback job's catch boundary.
            LyricsRepository.timingEdit(items[1].id) { it.manual = "{invalid lyrics" }
            assertTrue(runCatching { LyricsRepository.lookup(Song(items[1]), online = false) }.isFailure)
            startAndHear(items[1])

            val recovery = Song(items[2])
            LyricsRepository.save(recovery, Lyrics("manual", recovery.tags, listOf(LyricLine("Recovered", 0))))
            val found = async(start = CoroutineStart.UNDISPATCHED) {
                LyricsRepository.playbackResults.first { (song, value) -> song == recovery && value.selected != null }
            }
            startAndHear(items[2])
            assertEquals("Recovered", withTimeout(5000) { found.await() }.second.selected!!.lines.single().text)
        } finally {
            release.complete(Unit)
            stalled?.cancelAndJoin()
            LyricsRepository.playing(0, Song(-1, Recording("", ""), "", false))
            val player = theatres[0].mPlayerFlow.value
            player?.curMediaScope?.coroutineContext?.get(Job)?.cancelAndJoin()
            inst.runOnMainSync { player?.let { it.pause(false); it.setAsCurMedia(null); it.prevMedia = null }; activity.finish() }
            realm.write {
                delete(query(RecordingLyrics::class, "episodeId IN $0", items.map { it.id }).find())
                delete(query(Episode::class, "id IN $0", items.map { it.id }).find())
            }
            wave.delete()
        }
    }
}
