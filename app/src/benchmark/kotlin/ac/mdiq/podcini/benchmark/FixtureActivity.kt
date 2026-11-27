package ac.mdiq.podcini.benchmark

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.storage.database.*
import ac.mdiq.podcini.storage.model.*
import kotlinx.coroutines.*

/** Exists only in the isolated .benchmark application; never in distributable variants. */
class FixtureActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = TextView(this); setContentView(status)
        scope.launch {
            val count = intent.getIntExtra("episodes", 100_000)
            require(count in setOf(1_000, 10_000, 100_000, 300_000))
            status.text = "Preparing fixture"
            AppConfig.awaitInitialized()
            withContext(Dispatchers.IO) {
                val marker = java.io.File(filesDir, "performance-fixture-v3")
                if (marker.takeIf { it.exists() }?.readText() != count.toString()) {
                    realm.write { delete(query(PlayQueue::class, "id == -200 OR id == -201").find()); delete(query(QueueEntry::class).find()); delete(query(Episode::class).find()); delete(query(Feed::class).find()) }
                    val feeds = minOf(1000, count / 2)
                    realm.write {
                        repeat(feeds) { i -> copyToRealm(Feed().apply { id = 10000L + i; title = "Podcast $i"; author = "Creator ${i % 100}"; tags.add("Tags/Fixture"); keepUpdated = false }) }
                    }
                    val audio = java.io.File(filesDir, "fixture.wav")
                    java.io.DataOutputStream(audio.outputStream()).use { out ->
                        val size = 16000 * 2 * 180
                        val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        h.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
                        out.write(h.array()); out.write(ByteArray(size))
                    }
                    val descriptionText = "Deterministic English and French description. Épisode musique histoire. ".repeat(30)
                    for (start in 0 until count step 250) {
                        ensureActive()
                        realm.write {
                            for (i in start until minOf(count, start + 250)) copyToRealm(Episode().apply {
                                id = 100000L + i; title = "Episode ${i / 2}"; contentKind = "podcast"
                                feedId = if (i < minOf(20000, count / 2)) 10000 else 10001L + i % (feeds - 1)
                                description = descriptionText; duration = 180000; pubDate = 1700000000000L + i / 4 * 60000L
                                downloadUrl = "https://example.invalid/$i.wav"; mimeType = "audio/wav"
                                if (i % 3 == 0) { position = 1000; playedPosition = 1000; lastPlayedTime = pubDate }
                                if (i % 7 == 0 || i in (minOf(20000, count / 2) - 20) until minOf(20000, count / 2)) { fileUrl = audio.absolutePath; tags.add("Tags/Fixture/Local") }
                                if (i % 10 == 0) { contentKind = "music"; artist = "Artist ${i % 20}"; album = "Album ${i % 50}" }
                            })
                        }
                    }
                    realm.write {
                        copyToRealm(PlayQueue().apply { id = -200; name = "Fixture manual" })
                        copyToRealm(PlayQueue().apply { id = -201; name = "Fixture smart"; smart = true; ruleUnfinished = true })
                        repeat(100) { i -> copyToRealm(QueueEntry().apply { id = 1000000L + i; queueId = -200; episodeId = 100000L + i; position = i * 10000L }) }
                    }
                    marker.writeText(count.toString())
                }
            }
            status.text = "Fixture ready: $count"
        }
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
