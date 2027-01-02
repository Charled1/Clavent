package dev.clavent.tools.miniapp

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.runtime.McpUrls
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.nio.file.Files

/** Installed layout under files/apps/<id>/ (ADR-0061 Karar 1-2, 7): versions, kv, log, quotas, rollback. */
class MiniAppStoreTest {
    private val base = Files.createTempDirectory("miniapp-store").toFile()
    private val appsRoot = File(base, "apps")
    private val workspaceApps = File(base, "home/workspace/apps")
    private val resolver = McpUrls.HostResolver { listOf(InetAddress.getByName("93.184.215.14")) }
    private val store = MiniAppStore(appsRoot, workspaceApps, resolver)

    private fun fakeTool(
        name: String,
        risk: Risk,
        group: String = "fake",
    ): PhoneTool = object : SimpleTool(name = name, group = group, risk = risk, description = "fake") {}

    private val registry =
        mapOf(
            "notif_read" to fakeTool("notif_read", Risk.READ, "notify"),
            "notify" to fakeTool("notify", Risk.WRITE, "notify"),
        )
    private val lookup: (String) -> PhoneTool? = { registry[it] }

    @Before fun setUp() {
        workspaceApps.mkdirs()
    }

    private fun manifestJson(
        id: String = "fatura",
        name: String = "Fatura Takip",
        version: String = "1.0.0",
        tools: List<String> = listOf("notif_read"),
        hosts: List<String> = emptyList(),
    ): String =
        buildJsonObject {
            put("id", id)
            put("name", name)
            put("version", version)
            putJsonArray("tools") {
                tools.forEach { add(JsonPrimitive(it)) }
            }
            if (hosts.isNotEmpty()) {
                put(
                    "network",
                    buildJsonObject {
                        putJsonArray("hosts") {
                            hosts.forEach { add(JsonPrimitive(it)) }
                        }
                    },
                )
            }
        }.toString()

    private fun writeSource(
        folder: String = "fatura",
        manifest: String = manifestJson(),
        indexHtml: String? = "<html>fatura</html>",
        extraFiles: Map<String, String> = emptyMap(),
    ): File {
        val dir = File(workspaceApps, folder)
        dir.mkdirs()
        File(dir, "manifest.json").writeText(manifest)
        indexHtml?.let { File(dir, "index.html").writeText(it) }
        extraFiles.forEach { (path, text) ->
            val f = File(dir, path)
            f.parentFile?.mkdirs()
            f.writeText(text)
        }
        return dir
    }

    private fun install(
        name: String = "fatura",
        source: String = name,
        expectedVersion: String? = null,
        manifest: String = manifestJson(id = name),
    ) {
        writeSource(folder = source, manifest = manifest)
        store.installer.commitInstall(store.installer.prepareInstall(name, source, expectedVersion, lookup))
    }

    private fun rejectionOf(block: () -> Unit): String {
        try {
            block()
        } catch (e: MiniAppRejection) {
            return e.message.orEmpty()
        }
        fail("expected a MiniAppRejection")
        return ""
    }

    private fun appDir(id: String = "fatura") = File(appsRoot, id)

    private fun installedVersion(id: String = "fatura"): String? =
        File(appDir(id), "manifest.json").takeIf { it.isFile }?.let {
            MiniAppManifests.parse(it.readText()).version
        }

    @Test fun `install copies the source files and creates kv and log`() {
        writeSource(extraFiles = mapOf("assets/app.js" to "console.log(1)"))
        val prepared = store.installer.prepareInstall("fatura", "fatura", null, lookup)
        val installed = store.installer.commitInstall(prepared)
        assertEquals("fatura", installed.id)
        assertEquals("1.0.0", installed.manifest.version)
        assertTrue(File(appDir(), "index.html").isFile)
        assertEquals("console.log(1)", File(appDir(), "assets/app.js").readText())
        assertTrue(File(appDir(), "manifest.json").isFile)
        assertTrue(File(appDir(), "kv.json").isFile)
        assertTrue(File(appDir(), "log.txt").isFile)
        assertTrue(File(appDir(), "versions").isDirectory)
    }

    @Test fun `a light app needs only its own source, and not both kinds`() {
        writeSource(indexHtml = null)
        val source = File(workspaceApps, "fatura/app.mini").apply { writeText("function view() { text(1) }") }
        store.installer.commitInstall(store.installer.prepareInstall("fatura", "fatura", null, lookup))
        assertTrue(File(appDir(), "app.mini").isFile)
        File(source.parentFile, "index.html").writeText("<html></html>")
        assertTrue(rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }.contains("either app.mini or index.html"))
    }

    @Test fun `a source without index html is refused and nothing is installed`() {
        writeSource(indexHtml = null)
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("index.html"))
        assertFalse(appDir().exists())
    }

    @Test fun `a source without a manifest is refused`() {
        val dir = File(workspaceApps, "fatura").apply { mkdirs() }
        File(dir, "index.html").writeText("<html></html>")
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("manifest"))
        assertFalse(appDir().exists())
    }

    @Test fun `the manifest id must match the install name`() {
        writeSource(manifest = manifestJson(id = "baska"))
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("baska"))
        assertFalse(appDir().exists())
    }

    @Test fun `an invalid manifest tool refuses the install`() {
        writeSource(manifest = manifestJson(tools = listOf("no_such_tool")))
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("no_such_tool"))
        assertFalse(appDir().exists())
    }

    @Test fun `sources escaping the workspace apps folder are refused`() {
        val outside = File(base, "outside").apply { mkdirs() }
        File(outside, "index.html").writeText("<html></html>")
        File(outside, "manifest.json").writeText(manifestJson())
        assertNotNull(rejectionOf { store.installer.prepareInstall("fatura", "../outside", null, lookup) })
        assertNotNull(rejectionOf { store.installer.prepareInstall("fatura", outside.absolutePath, null, lookup) })
        assertNotNull(rejectionOf { store.installer.prepareInstall("fatura", "fatura/../../outside", null, lookup) })
        assertFalse(appDir().exists())
    }

    @Test fun `names that are not valid ids are refused before any path use`() {
        assertNotNull(rejectionOf { store.installer.prepareInstall("../escape", "fatura", null, lookup) })
        assertNotNull(rejectionOf { store.entry("../escape") })
        assertNotNull(rejectionOf { store.data.kvGet("..", "k") })
    }

    @Test fun `a symlinked source file is refused`() {
        val dir = writeSource()
        val target = File(base, "secret.txt").apply { writeText("secret") }
        val link = File(dir, "assets-link.txt")
        val created =
            runCatching { Files.createSymbolicLink(link.toPath(), target.toPath()) }.isSuccess
        Assume.assumeTrue("symbolic links need privilege on this host", created)
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("symbolic"))
        assertFalse(appDir().exists())
    }

    @Test fun `a source folder linked outside the workspace never leaks into the install`() {
        val dir = writeSource()
        val outsideDir = File(base, "outside-assets").apply { mkdirs() }
        File(outsideDir, "secret.txt").writeText("secret")
        val link = File(dir, "linked-assets")
        val linked =
            runCatching { Files.createSymbolicLink(link.toPath(), outsideDir.toPath()) }.isSuccess ||
                runCatching {
                    val builder =
                        ProcessBuilder(
                            "cmd",
                            "/c",
                            "mklink",
                            "/J",
                            link.absolutePath,
                            outsideDir.absolutePath,
                        )
                    builder.redirectErrorStream(true)
                    builder.start().waitFor() == 0
                }.getOrDefault(false)
        Assume.assumeTrue("link creation is unavailable on this host", linked)
        // A real symlink rejects the install; a Windows junction is not descended and its
        // content is simply absent. Either way the outside file must never be installed.
        val outcome =
            runCatching {
                val prepared = store.installer.prepareInstall("fatura", "fatura", null, lookup)
                store.installer.commitInstall(prepared)
            }
        outcome.onFailure { assertTrue(it.message.orEmpty().contains("linked-assets")) }
        assertFalse(File(appDir(), "linked-assets/secret.txt").exists())
    }

    @Test fun `more than two hundred files refuse the install`() {
        val many = (1..201).associate { "f$it.txt" to "x" }
        writeSource(extraFiles = many)
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("200"))
        assertFalse(appDir().exists())
    }

    @Test fun `more than two megabytes refuse the install`() {
        val big = "x".repeat(TOO_BIG)
        writeSource(extraFiles = mapOf("big.bin" to big))
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("MB") || reason.contains("byte"))
        assertFalse(appDir().exists())
    }

    @Test fun `exactly at the file quota installs`() {
        val many = (1..198).associate { "f$it.txt" to "x" }
        writeSource(extraFiles = many)
        store.installer.commitInstall(store.installer.prepareInstall("fatura", "fatura", null, lookup))
        assertTrue(appDir().exists())
    }

    @Test fun `expectedVersion guards updates`() {
        install()
        writeSource(manifest = manifestJson(version = "1.1.0"))
        assertNotNull(rejectionOf { store.installer.prepareInstall("fatura", "fatura", "9.9.9", lookup) })
        store.installer.commitInstall(store.installer.prepareInstall("fatura", "fatura", "1.0.0", lookup))
        assertEquals("1.1.0", installedVersion())
    }

    @Test fun `expectedVersion on a fresh install is a conflict`() {
        writeSource()
        assertNotNull(rejectionOf { store.installer.prepareInstall("fatura", "fatura", "1.0.0", lookup) })
        assertFalse(appDir().exists())
    }

    @Test fun `reinstalling the same version is refused`() {
        install()
        writeSource()
        val reason = rejectionOf { store.installer.prepareInstall("fatura", "fatura", null, lookup) }
        assertTrue(reason.contains("1.0.0"))
        assertEquals("1.0.0", installedVersion())
    }

    @Test fun `updates archive the previous version and keep only the last three`() {
        install(version = "1.0.0")
        install(version = "1.1.0")
        install(version = "1.2.0")
        install(version = "1.3.0")
        install(version = "1.4.0")
        assertEquals("1.4.0", installedVersion())
        assertEquals(listOf("1.3.0", "1.2.0", "1.1.0"), store.versions("fatura"))
        assertFalse(File(appDir(), "versions/1.0.0").exists())
        assertEquals("1.3.0", MiniAppManifests.parse(File(appDir(), "versions/1.3.0/manifest.json").readText()).version)
    }

    @Test fun `rollback swaps the archived version back in`() {
        install(version = "1.0.0")
        install(version = "1.1.0")
        store.installer.rollback("fatura", "1.0.0")
        assertEquals("1.0.0", installedVersion())
        assertEquals(listOf("1.1.0"), store.versions("fatura"))
    }

    @Test fun `rollback refusals name the problem`() {
        install()
        assertNotNull(rejectionOf { store.installer.rollback("fatura", "9.9.9") })
        assertNotNull(rejectionOf { store.installer.rollback("fatura", "1.0.0") })
        assertNotNull(rejectionOf { store.installer.rollback("yok-app", "1.0.0") })
        assertNotNull(rejectionOf { store.installer.rollback("fatura", "../kv.json") })
        assertEquals("1.0.0", installedVersion())
    }

    @Test fun `kv survives updates and rollback but not a clear`() {
        install(version = "1.0.0")
        store.data.kvSet("fatura", "anahtar", "deger")
        install(version = "1.1.0")
        assertEquals("deger", store.data.kvGet("fatura", "anahtar"))
        store.installer.rollback("fatura", "1.0.0")
        assertEquals("deger", store.data.kvGet("fatura", "anahtar"))
        store.data.clearStorage("fatura")
        assertNull(store.data.kvGet("fatura", "anahtar"))
    }

    @Test fun `an oversized kv write is refused and the old value stays`() {
        install()
        store.data.kvSet("fatura", "kucuk", "ok")
        val big = "y".repeat(TOO_BIG_KV)
        val reason = rejectionOf { store.data.kvSet("fatura", "buyuk", big) }
        assertTrue(reason.contains("KB") || reason.contains("byte"))
        assertEquals("ok", store.data.kvGet("fatura", "kucuk"))
        assertNull(store.data.kvGet("fatura", "buyuk"))
        assertTrue(File(appDir(), "kv.json").length() <= MAX_KV)
    }

    @Test fun `logs keep the newest lines and rotate under the cap`() {
        install()
        repeat(20) { store.data.appendLog("fatura", "satir-$it") }
        assertEquals(listOf("satir-18", "satir-19"), store.data.logLines("fatura", 2))
        val filler = "z".repeat(FILLER)
        repeat(40) { store.data.appendLog("fatura", filler) }
        store.data.appendLog("fatura", "son-sira")
        val log = File(appDir(), "log.txt")
        assertTrue(log.length() <= MAX_LOG)
        assertEquals(listOf("son-sira"), store.data.logLines("fatura", 1))
    }

    @Test fun `delete removes the whole app folder`() {
        install()
        assertTrue(store.installer.delete("fatura"))
        assertFalse(appDir().exists())
        assertFalse(store.installer.delete("fatura"))
    }

    @Test fun `listing shows entries and names broken folders as errors`() {
        install()
        val (entries, errors) = store.listing()
        assertEquals(listOf("fatura"), entries.map { it.id })
        assertTrue(errors.isEmpty())
        val broken = File(appsRoot, "bozuk").apply { mkdirs() }
        File(broken, "manifest.json").writeText("{oops")
        val (after, brokenErrors) = store.listing()
        assertEquals(1, after.size)
        assertTrue(brokenErrors.any { it.contains("bozuk") })
    }

    @Test fun `inspection reports versions sizes and storage`() {
        install(version = "1.0.0")
        store.data.kvSet("fatura", "k", "v")
        install(version = "1.1.0")
        val info = store.inspection("fatura")
        assertEquals("1.1.0", info.entry.manifest.version)
        assertEquals(listOf("1.0.0"), info.versions)
        assertTrue(info.fileCount >= 2)
        assertTrue(info.kvBytes > 0)
    }

    @Test fun `operations on a missing app are refusals`() {
        assertNotNull(rejectionOf { store.inspection("yok-app") })
        assertNotNull(rejectionOf { store.data.kvGet("yok-app", "k") })
        assertNotNull(rejectionOf { store.data.kvSet("yok-app", "k", "v") })
        assertNotNull(rejectionOf { store.data.logLines("yok-app", 5) })
        assertNull(store.entry("yok-app"))
    }

    private fun install(version: String) {
        writeSource(manifest = manifestJson(version = version))
        store.installer.commitInstall(store.installer.prepareInstall("fatura", "fatura", null, lookup))
    }

    private companion object {
        const val TOO_BIG = 2 * 1024 * 1024 + 1
        const val TOO_BIG_KV = 300 * 1024
        const val MAX_KV = 256 * 1024
        const val MAX_LOG = 64 * 1024
        const val FILLER = 4096
    }
}
