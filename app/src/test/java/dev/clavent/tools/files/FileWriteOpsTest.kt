package dev.clavent.tools.files

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ADR-0047: file_write, its preview and its undo. */
class FileWriteOpsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rules() = FileRules(tmp.root)

    private fun ok(r: FileWriteOps.Outcome) = r as FileWriteOps.Outcome.Written

    @Test fun `a new file is created, and its undo deletes it`() {
        val w = ok(FileWriteOps.write(rules(), "Documents/not.txt", "merhaba", "replace", null, false))
        assertEquals("merhaba", File(tmp.root, "Documents/not.txt").readText())
        assertNull(w.previous)
        val (tool, args) = FileWriteOps.inverse(w, "/sdcard/Documents/not.txt")!!
        assertEquals("file_delete", tool)
        assertEquals(JsonPrimitive("/sdcard/Documents/not.txt"), args["path"])
    }

    @Test fun `replacing an existing file needs overwrite, and its undo writes the old text back`() {
        File(tmp.root, "a.txt").writeText("eski")
        val refused = FileWriteOps.write(rules(), "a.txt", "yeni", "replace", null, false)
        assertTrue(refused is FileWriteOps.Outcome.Refused && refused.code == "ALREADY_EXISTS")
        assertEquals("eski", File(tmp.root, "a.txt").readText())
        val w = ok(FileWriteOps.write(rules(), "a.txt", "yeni", "replace", null, true))
        assertEquals("yeni", File(tmp.root, "a.txt").readText())
        val (tool, args) = FileWriteOps.inverse(w, "/sdcard/a.txt")!!
        assertEquals("file_write", tool)
        assertEquals(JsonPrimitive("eski"), args["text"])
        assertEquals(JsonPrimitive(true), args["overwrite"])
    }

    @Test fun `append and insert_at change an existing file without overwrite`() {
        File(tmp.root, "list.md").writeText("a\nc")
        ok(FileWriteOps.write(rules(), "list.md", "b", "insert_at", 2, false))
        ok(FileWriteOps.write(rules(), "list.md", "d", "append", null, false))
        assertEquals("a\nb\nc\nd", File(tmp.root, "list.md").readText())
    }

    @Test fun `binary files, folders and paths outside are refused`() {
        File(tmp.root, "p.jpg").writeBytes(byteArrayOf(1, 0, 2))
        assertEquals("REFUSED", (FileWriteOps.write(rules(), "p.jpg", "x", "append", null, false) as FileWriteOps.Outcome.Refused).code)
        File(tmp.root, "Dir").mkdirs()
        assertEquals("REFUSED", (FileWriteOps.write(rules(), "Dir", "x", "replace", null, true) as FileWriteOps.Outcome.Refused).code)
        assertEquals("REFUSED", (FileWriteOps.write(rules(), "Android/data/x/y.txt", "x", "replace", null, false) as FileWriteOps.Outcome.Refused).code)
    }

    @Test fun `a bad line is an argument error and writes nothing`() {
        File(tmp.root, "a.txt").writeText("a")
        assertEquals("INVALID_ARGUMENT", (FileWriteOps.write(rules(), "a.txt", "x", "insert_at", 9, false) as FileWriteOps.Outcome.Refused).code)
        assertEquals("a", File(tmp.root, "a.txt").readText())
    }

    @Test fun `the preview says what would happen and changes nothing`() {
        File(tmp.root, "a.txt").writeText("eski")
        assertTrue(FileWriteOps.preview(rules(), "a.txt", "yeni", "replace", null, true).contains("replace"))
        assertTrue(FileWriteOps.preview(rules(), "b.txt", "yeni", "replace", null, false).contains("create"))
        assertTrue(FileWriteOps.preview(rules(), "a.txt", "yeni", "replace", null, false).startsWith("ALREADY_EXISTS"))
        assertEquals("eski", File(tmp.root, "a.txt").readText())
        assertTrue(!File(tmp.root, "b.txt").exists())
    }
}
