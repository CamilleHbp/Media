package ac.mdiq.podcini.utils

import java.io.File
import java.io.OutputStream

/** A small, bounded log archive. Call from the diagnostics worker, never the UI thread. */
internal class DiagnosticFiles(private val directory: File, private val maxBytes: Int = 512 * 1024) {
    private fun file(index: Int) = File(directory, "app-$index.log")

    fun append(entry: String) {
        directory.mkdirs()
        val bytes = (redactDiagnostics(entry).take(maxBytes / 4 - 1) + "\n").toByteArray(Charsets.UTF_8)
        if (file(0).length() + bytes.size > maxBytes) {
            file(2).delete()
            if (file(1).exists()) check(file(1).renameTo(file(2)))
            if (file(0).exists()) check(file(0).renameTo(file(1)))
        }
        file(0).appendBytes(bytes)
    }

    fun export(output: OutputStream) {
        for (index in 2 downTo 0) if (file(index).exists()) file(index).inputStream().use { it.copyTo(output) }
    }

    fun clear() { for (index in 0..2) check(!file(index).exists() || file(index).delete()) { "Unable to delete log file" } }
}

private val diagnosticUrls = Regex("(?i)https?://[^\\s<>\\\"]+")
private val diagnosticSecrets = Regex("(?i)(authorization|cookie|password|passwd|token|api[_-]?key|secret)([\\\"']?\\s*[:=]\\s*)([^\\r\\n,}]+)")
private val diagnosticEmails = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

internal fun redactDiagnostics(value: String): String {
    // Keep only the host: feed URLs can contain credentials in their path as well as query.
    val urlsMasked = diagnosticUrls.replace(value) { match ->
        runCatching {
            val authority = match.value.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
            val uri = java.net.URI(match.value.substringBefore("://") + "://" + authority + "/")
            "${uri.scheme}://${uri.host ?: "[host]"}/[redacted]"
        }.getOrDefault("[redacted URL]")
    }
    return diagnosticEmails.replace(diagnosticSecrets.replace(urlsMasked) { "${it.groupValues[1]}${it.groupValues[2]}[redacted]" }, "[redacted email]")
}
