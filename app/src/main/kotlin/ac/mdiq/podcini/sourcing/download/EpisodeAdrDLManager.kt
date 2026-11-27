package ac.mdiq.podcini.sourcing.download

import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import ac.mdiq.podcini.R
import ac.mdiq.podcini.config.NotificationIds
import ac.mdiq.podcini.sourcing.download.DownloadRequest.Companion.requestFor
import ac.mdiq.podcini.sourcing.download.EpisodeAdrDLManager.Companion.WORK_DATA_PROGRESS
import ac.mdiq.podcini.sourcing.download.EpisodeDLManager.Companion.updateDB
import ac.mdiq.podcini.utils.NetworkUtils.mobileAllowEpisodeDownload
import ac.mdiq.podcini.playback.actQueueFlow
import ac.mdiq.podcini.storage.database.addToAssQueue
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.deleteMedia
import ac.mdiq.podcini.storage.database.realm
import ac.mdiq.podcini.storage.database.removeFromAllQueues
import ac.mdiq.podcini.storage.database.removeFromQueue
import ac.mdiq.podcini.storage.database.upsert
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.storage.model.DownloadResult.Companion.logDownloadResult
import ac.mdiq.podcini.storage.model.Episode
import ac.mdiq.podcini.storage.model.SubscriptionLog.Companion.takeCodePoints
import ac.mdiq.podcini.storage.specs.EpisodeState
import ac.mdiq.podcini.storage.utils.quietlyDeleteFile
import ac.mdiq.podcini.storage.utils.toSafeUri
import ac.mdiq.podcini.utils.EventFlow
import ac.mdiq.podcini.utils.FlowEvent
import ac.mdiq.podcini.utils.Logd
import ac.mdiq.podcini.utils.Loge
import ac.mdiq.podcini.utils.Logs
import android.app.Notification
import android.content.Context
import androidx.work.Constraints
import androidx.work.Constraints.Builder
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

class EpisodeAdrDLManager: EpisodeDLManager() {
    private val constraints: Constraints
        get() = Builder()
            .setRequiresCharging(!appPrefsFlow!!.value.enableAutoDownloadOnBattery)
            .setRequiredNetworkType(if (mobileAllowEpisodeDownload) NetworkType.CONNECTED else NetworkType.UNMETERED).build()

    override fun downloadNow(episodes: List<Episode>, ignoreConstraints: Boolean) {
        Logd(TAG) { "starting downloadNow" }
        val workRequest: OneTimeWorkRequest.Builder = requestBuilderFor(episodes)
        workRequest.setInputData(Data.Builder().putLongArray("userRequestedEpisodes", episodes.map { it.id }.toLongArray()).build())
        workRequest.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        if (ignoreConstraints) workRequest.setConstraints(Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        else workRequest.setConstraints(constraints)
        WorkManager.getInstance(getAppContext()).enqueueUniqueWork("DownloadEpisodesNow", ExistingWorkPolicy.APPEND_OR_REPLACE, workRequest.build())
    }

    override fun download(episodes: List<Episode>) {
        if (episodes.isEmpty()) return
        Logd(TAG) { "starting download" }
        val workRequest: OneTimeWorkRequest.Builder = requestBuilderFor(episodes)
        workRequest.setConstraints(constraints)
        WorkManager.getInstance(getAppContext()).enqueueUniqueWork("DownloadEpisodes", ExistingWorkPolicy.APPEND_OR_REPLACE, workRequest.build())
    }

    override suspend fun cancel(media: Episode) {
        Logd(TAG) { "starting cancel" }
        upsert(appAttribsFlow!!.value) { it.episodeIdsToDownload.remove(media.id) }
        DownloadQueue.cancel(media.id)
        val episode_ = deleteMedia(media)
        if (appPrefsFlow!!.value.deleteRemovesFromQueue) removeFromAllQueues(listOf(episode_))
    }

    private fun requestBuilderFor(episodes: List<Episode>): OneTimeWorkRequest.Builder {
        Logd(TAG) { "starting getRequest" }
        val workRequest: OneTimeWorkRequest.Builder = OneTimeWorkRequest.Builder(EpisodesDownloadWorker::class.java)
            .setInitialDelay(0L, TimeUnit.MILLISECONDS)
            .addTag(EpisodesDownload)
        upsertBlk(appAttribsFlow!!.value) {
            episodes.forEach { episode ->
                if (episode.suitableForDownload()) {
                    workRequest.addTag(WORK_TAG_EPISODE_URL + episode.downloadUrl)
                    it.episodeIdsToDownload.add(episode.id)
                }
            }
        }
        if (appPrefsFlow!!.value.enqueueDownloaded) runBlocking { addToAssQueue(episodes) }
        DownloadQueue.refresh()
        return workRequest
    }

    override fun cancelAll() {
        upsertBlk(appAttribsFlow!!.value) { it.episodeIdsToDownload.clear() }
        DownloadQueue.cancelAll()
        WorkManager.getInstance(getAppContext()).cancelAllWorkByTag(WORK_TAG)
        WorkManager.getInstance(getAppContext()).cancelAllWorkByTag(EpisodesDownload)
    }

    companion object {
        private const val TAG = "DownloadService"

        const val WORK_TAG: String = "episodeDownload"
        const val EpisodesDownload: String = "episodesDownload"

        const val WORK_TAG_EPISODE_URL: String = "episodeUrl:"
        const val WORK_DATA_PROGRESS: String = "progress"
        const val WORK_DATA_WAS_QUEUED: String = "was_queued"

        val manager: EpisodeAdrDLManager by lazy { EpisodeAdrDLManager() }
    }
}

class EpisodesDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private var downloader: Downloader? = null
    private val isLastRunAttempt: Boolean
        get() = runAttemptCount >= 2

    override suspend fun doWork(): Result = queueLock.withLock { runQueue() }

    private suspend fun runQueue(): Result = coroutineScope {
        ac.mdiq.podcini.config.AppConfig.awaitInitialized()
        getForegroundInfo()
        val ids = appAttribsFlow!!.value.episodeIdsToDownload.toList()
        if (ids.isEmpty()) return@coroutineScope Result.success()
        val medias = realm.query(Episode::class).query("id IN $0", ids).find()
        var retryPending = false
        var failed = false
        for (media in medias) {
            if (media.id !in DownloadQueue.pendingIds()) continue
            try {
                val destination = ac.mdiq.podcini.storage.utils.mediaDir
                if (!destination.isDirectory()) return@coroutineScope Result.retry()
            } catch (e: Exception) {
                ac.mdiq.podcini.utils.UserError.Storage.report(TAG, applicationContext.getString(ac.mdiq.podcini.R.string.folders_download_unavailable), e, background = true)
                return@coroutineScope Result.retry()
            }
            val request = requestFor(media).build()
            if (request.destination.isBlank()) return@coroutineScope Result.retry()
            val progressUpdaterJob = launch(Dispatchers.IO) {
                while (isActive) {
                    setProgress(Data.Builder().putInt(WORK_DATA_PROGRESS, request.progressPercent).build())
                    DownloadQueue.refresh()
                    delay(1000)
                }
            }

            var outcome: Result? = null
            try {
                outcome = performTasks(request)
                when (outcome) {
                    Result.retry() -> retryPending = true
                    Result.failure() -> failed = true
                    else -> {}
                }
                // Leave retryable episodes pending for WorkManager's next attempt.
                if (outcome != Result.retry()) upsert(appAttribsFlow!!.value) { it.episodeIdsToDownload.remove(media.id) }
            } catch (e: CancellationException) {
                throw e
            } finally {
                progressUpdaterJob.cancel()
                if (outcome == Result.failure()) quietlyDeleteFile(request.destination.toSafeUri())
                downloader?.cancel()
                DownloadQueue.finish(media.id)
            }
        }
        when {
            retryPending -> Result.retry()
            failed -> Result.failure()
            else -> { ac.mdiq.podcini.storage.library.LibraryFolders.refresh(); Result.success() }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return withContext(Dispatchers.Main) { ForegroundInfo(NotificationIds.downloading, generateProgressNotification()) }
    }

    private suspend fun performTasks(request: DownloadRequest): Result {
        if (request.destination.isBlank()) {
            ac.mdiq.podcini.utils.UserError.Download.report(TAG, "Download destination missing", episodeId = request.feedfileId, background = inputData.getLongArray("userRequestedEpisodes")?.contains(request.feedfileId) != true)
            return Result.failure()
        }
        request.ensureMediaFileExists()
        val episodeDownloader = Downloader.downloaderFor(request)
        if (episodeDownloader == null) {
            ac.mdiq.podcini.utils.UserError.Download.report(TAG, "No downloader for request", episodeId = request.feedfileId, background = inputData.getLongArray("userRequestedEpisodes")?.contains(request.feedfileId) != true)
            return Result.failure()
        }
        downloader = episodeDownloader
        if (!DownloadQueue.begin(request.feedfileId, episodeDownloader)) return Result.success()
        try {
            episodeDownloader.download()
        } catch (e: CancellationException) {
            if (episodeDownloader.cancelled && currentCoroutineContext().isActive) return Result.success()
            throw e
        } catch (e: Exception) {
            ac.mdiq.podcini.utils.Loge(TAG, e, "Episode download failed")
            episodeDownloader.result.reason = DownloadError.ERROR_IO_ERROR
            episodeDownloader.result.addDetail(e.message ?: e.javaClass.simpleName)
        }
        if (episodeDownloader.cancelled) return Result.success()
        val status = episodeDownloader.result
        if (status.isSuccessful) {
            updateDB(request)
            logDownloadResult(status)
            return Result.success()
        }
        val restart = status.reason == DownloadError.ERROR_HTTP_DATA_ERROR && status.reasonDetailed.trim() == "416"
        if (restart) quietlyDeleteFile(request.destination.toSafeUri())
        logDownloadResult(status)
        val immediateFailure = status.reason in listOf(
            DownloadError.ERROR_FORBIDDEN, DownloadError.ERROR_NOT_FOUND, DownloadError.ERROR_UNAUTHORIZED,
            DownloadError.ERROR_IO_BLOCKED, DownloadError.ERROR_FILE_TYPE, DownloadError.ERROR_MALFORMED_URL,
            DownloadError.ERROR_NOT_ENOUGH_SPACE, DownloadError.ERROR_CERTIFICATE
        )
        val retrying = !isLastRunAttempt && !immediateFailure
        if (retrying) ac.mdiq.podcini.utils.LogtFor(TAG, request.feedfileId, "Download will retry: ${status.reason} ${status.reasonDetailed}")
        else ac.mdiq.podcini.utils.UserError.Download.report(TAG, "${status.reason}: ${status.reasonDetailed}",
            episodeId = request.feedfileId, background = inputData.getLongArray("userRequestedEpisodes")?.contains(request.feedfileId) != true)
        return if (retrying) Result.retry() else Result.failure()
    }
    private fun generateProgressNotification(): Notification = DownloadQueue.notification()

    companion object {
        private const val TAG = "EpisodesDownloadWorker"
        private val queueLock = Mutex()
    }
}
