@file:Suppress("FunctionName")

package ac.mdiq.podcini.utils

import ac.mdiq.podcini.BuildConfig
import ac.mdiq.podcini.sourcing.download.DownloadError
import ac.mdiq.podcini.storage.database.runOnIOScope
import ac.mdiq.podcini.storage.model.DownloadResult
import ac.mdiq.podcini.storage.model.DownloadResult.Companion.logDownloadResult
import ac.mdiq.podcini.storage.model.Feed

val sessionLogsFlow = AppDiagnostics.entries

inline fun Logd(t: String, crossinline m: () -> String) {
    if (AppDiagnostics.debugEnabled) AppDiagnostics.record("Debug", t, m())
}

fun Loge(t: String, m: String) = AppDiagnostics.record("Error", t, m)
fun Loge(t: String, e: Throwable, m: String) = AppDiagnostics.record("Error", t, m, e)
fun LogeFor(t: String, episodeId: Long?, m: String) = Loge(t, "$episodeId $m")
fun Logs(t: String, m: String) = AppDiagnostics.record("Error", t, m, Throwable("Call site"))
fun LogsFor(t: String, episodeId: Long?, m: String) = Logs(t, "$episodeId $m")
fun Logs(t: String, e: Throwable, m: String = "") = Loge(t, e, m)
fun LogsFor(t: String, episodeId: Long?, e: Throwable, m: String = "") = Loge(t, e, "$episodeId $m")

// Kept as a source-compatible info logger; this no longer displays a toast.
fun Logt(t: String, m: String) = AppDiagnostics.record("Info", t, m)
fun LogtFor(t: String, episodeId: Long?, m: String) = Logt(t, "$episodeId $m")

fun LogFor(t: String, feed: Feed, success: Boolean, message: String, reason: DownloadError? = null, toastAnyway: Boolean = false, background: Boolean = true) {
    runOnIOScope { logDownloadResult(DownloadResult(feed, reason, success, message)) }
    if (success) Logt(t, "Feed ${feed.id}: $message")
    else UserError.FeedRefresh.report(t, "Feed ${feed.id}: $message", feedId = feed.id, background = background)
}

fun showStackTrace() {
    if (AppDiagnostics.debugEnabled) AppDiagnostics.record("Debug", "CallSite", Throwable().stackTraceToString())
}

fun stackTraceShort() {
    if (AppDiagnostics.debugEnabled) AppDiagnostics.record("Debug", "CallSite", Thread.currentThread().stackTrace.getOrNull(3).toString())
}

var startTime: Long = 0
var nanoTime: Long = 0

fun startTiming() {
    nanoTime = System.nanoTime()
    startTime = nanoTime
}
fun timeIt(msg: String) {
    if (BuildConfig.DEBUG) {
        val time = System.nanoTime()
        val dTime = (time - nanoTime) / 1000000
        val dsTime = (time - startTime) / 1000000
        Logd("TimeIt") { "$msg $time delta: $dTime from Start: $dsTime" }
        nanoTime = time
    }
}