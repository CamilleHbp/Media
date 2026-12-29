package ac.mdiq.podcini.lyrics

import ac.mdiq.podcini.R
import ac.mdiq.podcini.config.AppConfig
import ac.mdiq.podcini.config.CHANNEL_ID
import ac.mdiq.podcini.storage.model.libraryJson
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import ac.mdiq.podcini.storage.database.episodeById
import ac.mdiq.podcini.storage.database.availableLocalLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LyricsTimingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID.library_scans.name)
            .setSmallIcon(R.drawable.ic_notification_sync)
            .setContentTitle(applicationContext.getString(R.string.lyrics_analyzing))
            .setContentText(inputData.getString("title")).setProgress(0, 0, true)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).build()
        return ForegroundInfo(0x60000000 or (id.hashCode() and 0x0fffffff), notification,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
    }

    override suspend fun doWork(): Result {
        AppConfig.awaitInitialized()
        val recording = inputData.getLong("recording", 0)
        val row = LyricsRepository.timingRow(recording) ?: return Result.success()
        if (row.timingId != id.toString() || row.timingInput.isEmpty()) return Result.success()
        return try {
            setForeground(getForegroundInfo())
            val lyrics = libraryJson.decodeFromString<Lyrics>(row.timingInput)
            val location = episodeById(recording)?.availableLocalLocation ?: row.timingLocation
            val lines = AudioTiming.suggest(location, lyrics.lines, inputData.getBoolean("download", false))
            val proposal = timingProposal(lyrics, lines, LyricsRepository.cachedCandidates(row))
            val matched = proposal != null
            LyricsRepository.timingEdit(recording) {
                if (it.timingId == id.toString()) {
                    it.timingProposal = proposal?.let { value -> libraryJson.encodeToString(value) }.orEmpty()
                    it.timingInput = ""
                    it.timingLocation = ""
                }
            }
            Result.success(workDataOf("matched" to matched))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            android.util.Log.w("Lyrics", "Could not analyze recording", e)
            Result.failure()
        }
    }

    companion object {
        private fun name(id: Long) = "lyrics-timing-$id"
        internal suspend fun start(context: Context, song: Song, lyrics: Lyrics, download: Boolean) = withContext(Dispatchers.IO + NonCancellable) {
            val request = OneTimeWorkRequestBuilder<LyricsTimingWorker>().setInputData(workDataOf(
                "recording" to song.id, "title" to song.tags.title.take(200), "download" to download)).build()
            LyricsRepository.timingEdit(song.id) {
                it.timingId = request.id.toString()
                it.timingInput = libraryJson.encodeToString(lyrics)
                it.timingLocation = song.location
                it.timingProposal = ""
            }
            try {
                WorkManager.getInstance(context).enqueueUniqueWork(name(song.id), ExistingWorkPolicy.REPLACE, request).result.get()
            } catch (e: Exception) { clear(song.id, request.id.toString()); throw e }
            Unit
        }

        internal suspend fun clear(recording: Long, expected: String) {
            LyricsRepository.timingEdit(recording) {
                if (it.timingId == expected) {
                    it.timingId = ""
                    it.timingInput = ""
                    it.timingLocation = ""
                    it.timingProposal = ""
                }
            }
        }
    }
}
