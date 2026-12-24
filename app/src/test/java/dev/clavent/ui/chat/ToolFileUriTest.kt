package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Device bug 2026-12-14: Aç / Paylaş did nothing for a report the agent wrote to Download/ (outside the
 * FileProvider's Download/Orion root): getUriForFile threw and runCatching swallowed it. Files on shared
 * storage are now handed out as a private cache copy; app-internal files never are.
 */
class ToolFileUriTest {
    private val root = Files.createTempDirectory("shared").toFile()

    private fun written(
        file: File,
        text: String,
    ): File {
        file.parentFile?.mkdirs()
        file.writeText(text)
        return file
    }

    @Test fun `a file on shared storage may be copied for sharing`() {
        val report = written(File(root, "Download/orion-motor-testi.md"), "x")
        assertTrue(isOnSharedStorage(report, root))
    }

    @Test fun `files outside shared storage, missing files and folders are never copied`() {
        val private = Files.createTempDirectory("app-private").toFile()
        val secret = written(File(private, "secrets.json"), "x")
        assertFalse(isOnSharedStorage(secret, root))
        assertFalse(isOnSharedStorage(File(root, "missing.md"), root))
        assertFalse(isOnSharedStorage(File(root, "Download").also { it.mkdirs() }, root))
        assertFalse(isOnSharedStorage(root, root))
    }

    @Test fun `a path climbing out of shared storage is judged by where it really points`() {
        val private = Files.createTempDirectory("app-private").toFile()
        File(private, "token.txt").writeText("x")
        val escape = File(root, "../${private.name}/token.txt")
        assertFalse(isOnSharedStorage(escape, root))
    }

    @Test fun `the share copy replaces older copies and keeps the file name and bytes`() {
        val cache = Files.createTempDirectory("cache").toFile()
        val old = written(File(cache, "share/eski.pdf"), "old")
        val report = written(File(root, "Download/rapor.md"), "tablo")
        val copy = copyForSharing(report, cache)
        assertEquals("rapor.md", copy.name)
        assertEquals("tablo", copy.readText())
        assertEquals(File(cache, "share"), copy.parentFile)
        assertFalse(old.exists())
    }
}
