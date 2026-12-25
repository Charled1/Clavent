package dev.clavent.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** ADR-0052: the Piper voice is downloaded file by file and each file must match its pinned SHA-256. */
class PiperModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val good = "merhaba".toByteArray()
    private val other = "dünya!".toByteArray()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private val files =
        listOf(
            PiperFile("tokens.txt", good.size.toLong(), sha(good)),
            PiperFile("espeak-ng-data/lang/trk/tr", other.size.toLong(), sha(other)),
        )

    private fun model() = PiperModel(tmp.root, files)

    private val served = mutableListOf<String>()

    private fun server(bodies: Map<String, ByteArray>): (String) -> InputStream =
        { url ->
            served += url
            ByteArrayInputStream(bodies[url.removePrefix(BASE)] ?: throw IOException("404 $url"))
        }

    @Test fun `the shipped catalog pins the CC0 Fahrettin voice and the Turkish espeak subset`() {
        val paths = PiperCatalog.FILES.map { it.path }.toSet()
        assertTrue("tr_TR-fahrettin-medium.onnx" in paths)
        assertTrue("tokens.txt" in paths)
        assertTrue("espeak-ng-data/tr_dict" in paths && "espeak-ng-data/lang/trk/tr" in paths)
        assertTrue(PiperCatalog.FILES.all { it.sha256.matches(Regex("[0-9a-f]{64}")) && it.size > 0 })
        assertTrue(PiperCatalog.BASE_URL.startsWith("https://huggingface.co/") && "/resolve/ec73b891" in PiperCatalog.BASE_URL)
    }

    @Test fun `an empty folder is not ready and needs every file`() {
        assertFalse(model().ready())
        assertEquals(files, model().missing())
    }

    @Test fun `a full download verifies and makes the voice ready`() =
        runBlocking {
            val progress = mutableListOf<Long>()
            val ok = model().download(BASE, server(mapOf("tokens.txt" to good, "espeak-ng-data/lang/trk/tr" to other))) { done, _ -> progress += done }
            assertTrue(ok)
            assertTrue(model().ready())
            assertEquals(good.size.toLong() + other.size, progress.last())
            assertEquals("merhaba", tmp.root.resolve("tokens.txt").readText())
        }

    @Test fun `a file whose hash does not match is deleted and the voice stays not ready`() =
        runBlocking {
            val ok = model().download(BASE, server(mapOf("tokens.txt" to "merhabX".toByteArray(), "espeak-ng-data/lang/trk/tr" to other)))
            assertFalse(ok)
            assertFalse(tmp.root.resolve("tokens.txt").exists())
            assertFalse(tmp.root.resolve("tokens.txt.part").exists())
            assertFalse(model().ready())
        }

    @Test fun `a network failure leaves no partial file`() =
        runBlocking {
            assertFalse(model().download(BASE, server(mapOf("tokens.txt" to good))))
            assertEquals(listOf(files[1]), model().missing())
            assertFalse(tmp.root.resolve("espeak-ng-data/lang/trk/tr.part").exists())
        }

    @Test fun `files already in place are not downloaded again`() =
        runBlocking {
            model().download(BASE, server(mapOf("tokens.txt" to good, "espeak-ng-data/lang/trk/tr" to other)))
            served.clear()
            assertTrue(model().download(BASE, server(emptyMap())))
            assertTrue(served.isEmpty())
        }

    @Test fun `delete removes the voice`() =
        runBlocking {
            model().download(BASE, server(mapOf("tokens.txt" to good, "espeak-ng-data/lang/trk/tr" to other)))
            model().delete()
            assertEquals(files, model().missing())
        }

    @Test fun `a catalog path can never escape the voice folder`() {
        val evil = PiperModel(tmp.root, listOf(PiperFile("../x", 1, "0".repeat(64))))
        assertTrue(runCatching { evil.missing() }.isFailure)
    }

    private companion object {
        const val BASE = "https://example.test/voice/"
    }
}
