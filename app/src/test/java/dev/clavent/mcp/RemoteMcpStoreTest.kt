package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RemoteMcpStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun server(
        id: String = "docs",
        url: String = "https://mcp.example.com/mcp",
    ) = RemoteMcpServer(id, "Docs", url)

    @Test fun roundtripUpsertEnableDeleteAndRestart() {
        val dir = tmp.newFolder("store")
        val store = RemoteMcpStore(dir)
        val saved = store.upsert(server())!!
        assertEquals(saved, store.all().single())
        store.setEnabled(saved.id, false)
        assertFalse(RemoteMcpStore(dir).all().single().enabled)
        assertTrue(store.delete(saved.id))
        assertTrue(RemoteMcpStore(dir).all().isEmpty())
        assertFalse(store.delete(saved.id))
    }

    @Test fun rejectsUnsafeUrlsAndCredentialBearingQueryStrings() {
        val store = RemoteMcpStore(tmp.root)
        listOf(
            "file:///etc/passwd",
            "http://127.0.0.1/mcp",
            "http://localhost/mcp",
            "http://169.254.1.2/mcp",
            "https://user:pass@example.com/mcp",
            "https://example.com/mcp?token=secret",
            "https://example.com/mcp#fragment",
        ).forEach { assertNull("accepted $it", store.upsert(server(url = it))) }
        assertTrue(store.all().isEmpty())
    }

    @Test fun corruptPrimaryRestoresBackupAndBothCorruptFailClosed() {
        val dir = tmp.newFolder("recover")
        val store = RemoteMcpStore(dir)
        val saved = store.upsert(server())!!
        val primary = File(dir, "remote-mcp.json")
        val backup = File(dir, "remote-mcp.json.bak")
        primary.writeText("{broken")
        assertEquals(listOf(saved), RemoteMcpStore(dir).all())
        primary.writeText("{broken primary")
        backup.writeText("{broken backup")
        val before = primary.readText() to backup.readText()
        val reopened = RemoteMcpStore(dir)
        val error = runCatching { reopened.upsert(server("new")) }.exceptionOrNull()
        assertTrue(error != null)
        assertEquals(before, primary.readText() to backup.readText())
    }

    @Test fun lanLiteralServerLoadsUsable() {
        val dir = tmp.newFolder("lan")
        File(dir, "remote-mcp.json").writeText(
            """[{"id":"bridge","name":"Bridge","url":"http://10.0.0.119:8790/mcp","enabled":true}]""",
        )
        val loaded = RemoteMcpStore(dir).all().single()
        assertEquals("http://10.0.0.119:8790/mcp", loaded.url)
        assertTrue(loaded.enabled)
        assertNull(loaded.invalidReason)
        assertTrue(RemoteMcpStore(dir).upsert(server(url = "http://10.0.0.119:8790/mcp")) != null)
    }

    @Test fun invalidSavedServerIsKeptOnDiskAndNotUsable() {
        val dir = tmp.newFolder("invalid")
        File(dir, "remote-mcp.json").writeText(
            """[{"id":"old","name":"Old","url":"http://127.0.0.1/mcp","enabled":true}]""",
        )
        val store = RemoteMcpStore(dir)
        val loaded = store.all().single()
        assertFalse(loaded.enabled)
        assertTrue(loaded.invalidReason != null)
        store.upsert(server())
        assertEquals(2, store.all().size)
        val onDisk = File(dir, "remote-mcp.json").readText()
        assertTrue(onDisk.contains("http://127.0.0.1/mcp"))
        assertTrue(onDisk.contains("\"old\""))
        val reloaded = RemoteMcpStore(dir).all().first { it.id == "old" }
        assertFalse(reloaded.enabled)
        assertTrue(reloaded.invalidReason != null)
    }

    @Test fun boundsEntriesAndNormalizesIds() {
        val store = RemoteMcpStore(tmp.root)
        repeat(55) { store.upsert(server("Server $it")) }
        assertEquals(50, store.all().size)
        assertTrue(store.all().all { it.id.matches(Regex("[a-z0-9_-]+")) })
    }

    @Test fun localTermuxServerRoundTripsUsable() {
        val dir = tmp.newFolder("local")
        val store = RemoteMcpStore(dir)
        val local = RemoteMcpServer("termux", "Termux", "http://127.0.0.1:8800/mcp", kind = RemoteMcpKind.LOCAL)
        assertEquals(local, store.upsert(local))
        val loaded = RemoteMcpStore(dir).all().single()
        assertEquals(RemoteMcpKind.LOCAL, loaded.kind)
        assertTrue(loaded.enabled)
        assertNull(loaded.invalidReason)
    }

    @Test fun localKindRejectsNonLoopbackAndPortlessLoopback() {
        val store = RemoteMcpStore(tmp.root)
        listOf(
            "http://10.0.0.5:8800/mcp",
            "http://127.0.0.1/mcp",
            "http://2130706433:8800/mcp",
        ).forEach { url ->
            assertNull(url, store.upsert(RemoteMcpServer("termux", "Termux", url, kind = RemoteMcpKind.LOCAL)))
        }
        assertTrue(store.all().isEmpty())
        // The remote kind keeps refusing loopback even after local servers exist.
        assertNull(store.upsert(RemoteMcpServer("termux", "Termux", "http://127.0.0.1:8800/mcp")))
    }

    @Test fun invalidSavedLocalServerIsKeptOnDiskAndNotUsable() {
        val dir = tmp.newFolder("local-invalid")
        File(dir, "remote-mcp.json").writeText(
            """[{"id":"termux","name":"Termux","url":"http://10.0.0.5:8800/mcp","enabled":true,"kind":"LOCAL"}]""",
        )
        val loaded = RemoteMcpStore(dir).all().single()
        assertEquals(RemoteMcpKind.LOCAL, loaded.kind)
        assertFalse(loaded.enabled)
        assertTrue(loaded.invalidReason != null)
        assertTrue(File(dir, "remote-mcp.json").readText().contains("termux"))
    }
}
