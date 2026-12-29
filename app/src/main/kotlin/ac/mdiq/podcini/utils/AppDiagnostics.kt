package ac.mdiq.podcini.utils

import ac.mdiq.podcini.BuildConfig
import ac.mdiq.podcini.PodciniApp.Companion.getAppContext
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** Logging has no UI side effects. Files live in private, non-backed-up app storage. */
object AppDiagnostics {
    @Volatile var debugEnabled: Boolean = BuildConfig.DEBUG
        private set

    fun initialize() {
        debugEnabled = BuildConfig.DEBUG || getAppContext().getSharedPreferences("diagnostics", 0).getBoolean("detailed", false)
        record("Info", "Application", "Started ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})")
    }

    fun setDetailed(enabled: Boolean) {
        getAppContext().getSharedPreferences("diagnostics", 0).edit().putBoolean("detailed", enabled).apply()
        debugEnabled = BuildConfig.DEBUG || enabled
    }

    suspend fun snapshot(): File {
        val done = CompletableDeferred<File>()
        commands.send {
            runCatching {
                val directory = File(getAppContext().cacheDir, "diagnostics").apply { mkdirs() }
                directory.listFiles()?.sortedByDescending { it.lastModified() }?.forEachIndexed { index, file ->
                    if (index >= 9 || System.currentTimeMillis() - file.lastModified() > 24 * 60 * 60 * 1000L) file.delete()
                }
                val snapshot = File.createTempFile("podcini-logs-", ".txt", directory)
                snapshot.outputStream().use {
                    writeReport(it)
                }
                snapshot
            }.fold({ done.complete(it) }, { done.completeExceptionally(it) })
        }
        return done.await()
    }

    private val recent = MutableStateFlow<List<String>>(emptyList())
    val entries = recent.asStateFlow()
    private val files by lazy { DiagnosticFiles(File(getAppContext().noBackupFilesDir, "diagnostics")) }
    private val commands = Channel<() -> Unit>(capacity = 512)
    private val dropped = AtomicInteger()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (command in commands) {
                try { command() } catch (_: Exception) {
                    // Logging must never recursively log or break the operation being diagnosed.
                    if (BuildConfig.DEBUG) Log.e("AppDiagnostics", "Unable to write diagnostic file")
                }
            }
        }
    }

    fun record(level: String, tag: String, message: String, cause: Throwable? = null) {
        val entry = redactDiagnostics(("${Instant.now()} $level $tag: $message" + (cause?.let { "\n${it.stackTraceToString()}" } ?: "")).take(32 * 1024))
        if (BuildConfig.DEBUG) Log.println(if (level == "Error") Log.ERROR else Log.DEBUG, tag, entry)
        // Backpressure drops diagnostics, never blocks playback or the main thread.
        val queued = commands.trySend {
            val skipped = dropped.getAndSet(0)
            if (skipped > 0) files.append("${Instant.now()} Warning AppDiagnostics: $skipped entries dropped during a logging burst")
            if (level != "Debug") recent.value = (recent.value + entry).takeLast(200)
            files.append(entry)
        }
        if (queued.isFailure) dropped.incrementAndGet()
    }

    suspend fun export(uri: Uri) {
        val done = CompletableDeferred<Unit>()
        commands.send {
            runCatching {
                val output = checkNotNull(getAppContext().contentResolver.openOutputStream(uri, "wt"))
                output.use {
                    writeReport(it)
                }
            }.fold({ done.complete(Unit) }, { done.completeExceptionally(it) })
        }
        done.await()
    }

    private fun writeReport(output: java.io.OutputStream) {
        output.write("Sonobulle ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})\nAndroid ${android.os.Build.VERSION.RELEASE} / ${android.os.Build.MODEL}\n".toByteArray())
        files.export(output)
        val crash = File(CrashReportWriter.crashLogFile.absPath)
        if (crash.isFile) {
            output.write("\nLast recorded crash\n".toByteArray())
            output.write(redactDiagnostics(crash.readText().takeLast(64 * 1024)).toByteArray())
        }
    }

    suspend fun preview(): String {
        val done = CompletableDeferred<String>()
        commands.send {
            runCatching {
                val output = java.io.ByteArrayOutputStream()
                writeReport(output)
                output.toString("UTF-8").takeLast(24 * 1024)
            }.fold({ done.complete(it) }, { done.completeExceptionally(it) })
        }
        return done.await()
    }

    suspend fun clear() {
        val done = CompletableDeferred<Unit>()
        commands.send {
            runCatching { files.clear()
                val crash = File(CrashReportWriter.crashLogFile.absPath)
                check(!crash.exists() || crash.delete()) { "Unable to delete crash report" }
                File(getAppContext().cacheDir, "diagnostics").listFiles()?.forEach { check(it.delete()) }
                recent.value = emptyList() }
                .fold({ done.complete(Unit) }, { done.completeExceptionally(it) })
        }
        done.await()
    }
}
