package ac.mdiq.podcini.utils

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rotatesAtTheByteLimitAndExportsOldestFirst() {
        val directory = temporary.newFolder()
        val files = DiagnosticFiles(directory, maxBytes = 256)
        repeat(40) { files.append("entry-$it " + "é".repeat(40)) }
        assertTrue(directory.listFiles()!!.size <= 3)
        assertTrue(directory.listFiles()!!.all { it.length() <= 256 })
        val output = ByteArrayOutputStream()
        DiagnosticFiles(directory, maxBytes = 256).export(output)
        val report = output.toString("UTF-8")
        assertTrue(report.contains("entry-39"))
        assertFalse(report.contains("entry-0 "))
        val numbers = Regex("entry-(\\d+)").findAll(report).map { it.groupValues[1].toInt() }.toList()
        assertEquals(numbers.sorted(), numbers)
        files.clear()
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun removesCredentialsPathsQueriesAndEmailsBeforePersisting() {
        val value = "https://user:pass@example.com/private-feed/token?key=topsecret\nAuthorization: Bearer abc123\npassword=secret\ncontact alice@example.com"
        val redacted = redactDiagnostics(value)
        listOf("user:pass", "private-feed", "topsecret", "abc123", "=secret", "alice@").forEach { assertFalse(it, redacted.contains(it)) }
        assertTrue(redacted.contains("https://example.com/[redacted]"))
        assertEquals(redacted, redactDiagnostics(redacted))
        val files = DiagnosticFiles(temporary.newFolder())
        files.append(value)
        val output = ByteArrayOutputStream()
        files.export(output)
        assertEquals(redacted + "\n", output.toString("UTF-8"))
    }

    @Test fun largeEntriesRemainBoundedWithUnicode() {
        val directory = temporary.newFolder()
        val files = DiagnosticFiles(directory, maxBytes = 256)
        files.append("🎧".repeat(1000))
        assertTrue(directory.listFiles()!!.sumOf { it.length() } <= 256)
    }
}
