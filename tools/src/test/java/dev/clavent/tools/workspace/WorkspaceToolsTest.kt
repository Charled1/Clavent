package dev.clavent.tools.workspace

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * G3/U5 workspace tools (host-side archives): snapshot zips the workspace, rollback restores it
 * (zip-slip guarded), release archives under releases/. No shell, no proot needed.
 */
class WorkspaceToolsTest {
    // In a folder of its own: the tests look beside the workspace for leftovers, and the shared temp folder holds other people's files.
    private val root = File(Files.createTempDirectory("ws").toFile(), "workspace").apply { mkdirs() }

    private fun tools() = workspaceTools(root).associateBy { it.name }

    private fun argsJson(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }

    private fun ctx() =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun write(
        rel: String,
        text: String,
    ) {
        File(root, rel).apply {
            parentFile?.mkdirs()
            writeText(text)
        }
    }

    @Test fun `guard keeps paths inside the workspace`() {
        assertEquals(File(root, "src/Main.kt").canonicalFile, resolveInWorkspace(root, "src/Main.kt"))
        assertNull(resolveInWorkspace(root, "../escape.txt"))
        // An absolute-looking child must never land outside the root (null, or clamped inside it).
        val abs = resolveInWorkspace(root, "/etc/passwd")
        assertTrue(abs == null || abs.path.startsWith(root.canonicalPath))
        assertNull(resolveInWorkspace(root, ""))
        assertNull(resolveInWorkspace(root, "a/../../escape"))
    }

    @Test fun `snapshot archives the workspace and rollback restores it`() {
        write("src/Main.kt", "v1")
        val snapshot = tools()["workspace_snapshot"]!!
        val taken = runBlocking { snapshot.execute(JsonObject(emptyMap()), ctx()) }
        assertEquals(Effect.CHANGED, taken.effect)
        val archives = File(root, "snapshots").listFiles().orEmpty().toList()
        assertEquals(1, archives.size)
        val archive = archives.single()

        write("src/Main.kt", "v2")
        write("notes.txt", "new")
        val rollback = tools()["workspace_rollback"]!!
        val restored = runBlocking { rollback.execute(argsJson("snapshot" to archive.name), ctx()) }
        assertEquals(Effect.CHANGED, restored.effect)
        assertEquals("v1", File(root, "src/Main.kt").readText())
        assertFalse(File(root, "notes.txt").exists())
    }

    @Test fun `rollback refuses names outside the snapshots directory`() {
        write("src/Main.kt", "v1")
        val rollback = tools()["workspace_rollback"]!!
        for (bad in listOf("../escape.zip", "/etc/passwd", "a/b.zip", "nope.zip")) {
            val outcome = runCatching { runBlocking { rollback.execute(argsJson("snapshot" to bad), ctx()) } }
            assertTrue("bad=$bad", outcome.isFailure || outcome.getOrNull()?.effect == Effect.FAILED)
        }
        assertEquals("v1", File(root, "src/Main.kt").readText())
    }

    @Test fun `a snapshot with a zip-slip entry cannot escape on rollback`() {
        write("src/Main.kt", "v1")
        val snapshots = File(root, "snapshots").apply { mkdirs() }
        val evil = File(snapshots, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("../evil.txt"))
            zip.write("pwned".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("src/Main.kt"))
            zip.write("v2".toByteArray())
            zip.closeEntry()
        }
        val rollback = tools()["workspace_rollback"]!!
        val result = runBlocking { rollback.execute(argsJson("snapshot" to "evil.zip"), ctx()) }
        assertEquals(Effect.FAILED, result.effect)
        assertFalse(File(root.parentFile, "evil.txt").exists())
        assertEquals("v1", File(root, "src/Main.kt").readText())
    }

    @Test fun `corrupt archive mid-entry fails and leaves workspace unchanged`() {
        write("src/Main.kt", "v1")
        write("keep.txt", "keep")
        val snapshots = File(root, "snapshots").apply { mkdirs() }
        val corrupt = File(snapshots, "corrupt.zip")
        val payload = ByteArray(8192) { (it * 31 % 251).toByte() }
        ZipOutputStream(corrupt.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("src/Main.kt"))
            zip.write(payload)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("keep.txt"))
            zip.write("changed".toByteArray())
            zip.closeEntry()
        }
        // Corrupt bytes inside the first entry's data region (mid-entry): inflate/CRC must fail.
        val bytes = corrupt.readBytes()
        val mid = bytes.size / 3
        for (i in mid until minOf(bytes.size, mid + 64)) bytes[i] = (bytes[i].toInt() xor 0xFF).toByte()
        corrupt.writeBytes(bytes)

        val rollback = tools()["workspace_rollback"]!!
        val result = runBlocking { rollback.execute(argsJson("snapshot" to "corrupt.zip"), ctx()) }
        assertEquals(Effect.FAILED, result.effect)
        assertEquals("v1", File(root, "src/Main.kt").readText())
        assertEquals("keep", File(root, "keep.txt").readText())
        // No staging leftovers next to the workspace root.
        val leftovers =
            root.parentFile!!.listFiles().orEmpty().map { it.name }
                .filter { it.contains("restore") || it.contains("staging") }
        assertTrue("staging leftovers: $leftovers", leftovers.isEmpty())
    }

    @Test fun `rollback refuses entries under dot-git at any depth`() {
        write("src/Main.kt", "v1")
        val snapshots = File(root, "snapshots").apply { mkdirs() }
        for ((archiveName, entry) in listOf("git.zip" to ".git/config", "nested-git.zip" to "sub/.git/config")) {
            val archive = File(snapshots, archiveName)
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(entry))
                zip.write("pwned".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("src/Main.kt"))
                zip.write("v2".toByteArray())
                zip.closeEntry()
            }
            val rollback = tools()["workspace_rollback"]!!
            val result = runBlocking { rollback.execute(argsJson("snapshot" to archiveName), ctx()) }
            assertEquals("$entry should be refused: ${result.text}", Effect.FAILED, result.effect)
            assertEquals("v1", File(root, "src/Main.kt").readText())
            assertFalse(File(root, ".git").exists())
        }
    }

    @Test fun `rollback refuses entries under tool-owned snapshot and release dirs`() {
        write("src/Main.kt", "v1")
        val snapshots = File(root, "snapshots").apply { mkdirs() }
        val archives =
            listOf(
                "owned-snap.zip" to "snapshots/x.zip",
                "owned-rel.zip" to "releases/x.zip",
            )
        for ((archiveName, entry) in archives) {
            val archive = File(snapshots, archiveName)
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(entry))
                zip.write("pwned".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("src/Main.kt"))
                zip.write("v2".toByteArray())
                zip.closeEntry()
            }
            val rollback = tools()["workspace_rollback"]!!
            val result = runBlocking { rollback.execute(argsJson("snapshot" to archiveName), ctx()) }
            assertEquals("$entry should be refused: ${result.text}", Effect.FAILED, result.effect)
            assertEquals("v1", File(root, "src/Main.kt").readText())
            assertFalse(File(root, "snapshots/x.zip").exists())
            assertFalse(File(root, "releases/x.zip").exists())
        }
    }

    @Test fun `rollback refuses an archive with too many entries`() {
        write("src/Main.kt", "v1")
        val snapshots = File(root, "snapshots").apply { mkdirs() }
        ZipOutputStream(File(snapshots, "many.zip").outputStream()).use { zip ->
            for (i in 0 until 5) {
                zip.putNextEntry(ZipEntry("file$i.txt"))
                zip.write("x$i".toByteArray())
                zip.closeEntry()
            }
        }
        val rollback = workspaceTools(root, maxEntries = 2).associateBy { it.name }["workspace_rollback"]!!
        val result = runBlocking { rollback.execute(argsJson("snapshot" to "many.zip"), ctx()) }
        assertEquals(Effect.FAILED, result.effect)
        assertEquals("v1", File(root, "src/Main.kt").readText())
        assertFalse(File(root, "file0.txt").exists())
    }

    @Test fun `rollback refuses an archive exceeding the total uncompressed size cap`() {
        write("src/Main.kt", "v1")
        val snapshots = File(root, "snapshots").apply { mkdirs() }
        ZipOutputStream(File(snapshots, "big.zip").outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("src/Main.kt"))
            zip.write(ByteArray(4096) { 'a'.code.toByte() })
            zip.closeEntry()
        }
        val rollback = workspaceTools(root, maxTotalBytes = 1024L).associateBy { it.name }["workspace_rollback"]!!
        val result = runBlocking { rollback.execute(argsJson("snapshot" to "big.zip"), ctx()) }
        assertEquals(Effect.FAILED, result.effect)
        assertEquals("v1", File(root, "src/Main.kt").readText())
    }

    @Test fun `status lists snapshots and releases`() {
        write("a.txt", "x")
        runBlocking { tools()["workspace_snapshot"]!!.execute(JsonObject(emptyMap()), ctx()) }
        runBlocking { tools()["workspace_release"]!!.execute(JsonObject(emptyMap()), ctx()) }
        val status = runBlocking { tools()["workspace_status"]!!.execute(JsonObject(emptyMap()), ctx()) }
        assertEquals(Effect.NO_CHANGE, status.effect)
        assertTrue(status.text, "snapshot" in status.text)
        assertTrue(status.text, "release" in status.text)
    }

    @Test fun `release keeps only the newest five archives`() {
        write("a.txt", "x")
        val release = tools()["workspace_release"]!!
        repeat(7) { runBlocking { release.execute(JsonObject(emptyMap()), ctx()) } }
        val archives = File(root, "releases").listFiles().orEmpty()
        assertEquals(5, archives.size)
    }
}
