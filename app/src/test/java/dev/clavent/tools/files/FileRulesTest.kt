package dev.clavent.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileRulesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rules() = FileRules(tmp.root)

    @Test fun `relative and sdcard paths resolve inside shared storage`() {
        val r = rules()
        assertEquals(File(tmp.root, "Download/a.txt").canonicalFile, r.resolve("Download/a.txt"))
        assertEquals(File(tmp.root, "Download/a.txt").canonicalFile, r.resolve("/sdcard/Download/a.txt"))
        assertEquals(tmp.root.canonicalFile, r.resolve("/"))
    }

    @Test fun `paths outside shared storage or into app private folders are refused`() {
        val r = rules()
        assertNull(r.resolve("../../etc/passwd"))
        assertNull(r.resolve("/data/data/dev.clavent/files"))
        assertNull(r.resolve("Android/data/com.whatsapp/x"))
        assertNull(r.resolve("Android/obb/x"))
    }

    @Test fun `delete refuses the root and the standard top folders but allows a file in them`() {
        val r = rules()
        File(tmp.root, "DCIM").mkdirs()
        File(tmp.root, "DCIM/p.jpg").writeText("x")
        assertNotNull(r.deleteRefusal(r.resolve("/")!!))
        assertNotNull(r.deleteRefusal(r.resolve("DCIM")!!))
        assertNull(r.deleteRefusal(r.resolve("DCIM/p.jpg")!!))
    }

    @Test fun `delete moves to the trash and restore brings it back`() {
        val r = rules()
        File(tmp.root, "Download").mkdirs()
        val f = File(tmp.root, "Download/old.pdf").apply { writeText("pdf") }
        val trashed = r.trash(f, now = 1_000L)
        assertTrue(!f.exists() && trashed.exists())
        assertTrue(trashed.path.contains(".clavent-trash"))
        val back = r.restore(trashed)
        assertEquals(f.canonicalFile, back.canonicalFile)
        assertEquals("pdf", back.readText())
    }

    @Test fun `search finds names case-insensitively and stops at the limit`() {
        val r = rules()
        File(tmp.root, "Documents/x").mkdirs()
        repeat(5) { File(tmp.root, "Documents/x/Fatura-$it.pdf").writeText("") }
        File(tmp.root, "Documents/notes.txt").writeText("")
        val hits = r.search(r.resolve("/")!!, "fatura", limit = 3)
        assertEquals(3, hits.size)
        assertTrue(hits.all { it.name.startsWith("Fatura") })
    }
}
