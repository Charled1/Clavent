package dev.clavent.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The agent's folder in Download took the app's new name; the files made before must stay reachable. */
class AgentFolderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun put(
        path: String,
        text: String = path,
    ) = File(tmp.root, path).apply { parentFile!!.mkdirs() }.also { it.writeText(text) }

    @Test fun `the old folder is emptied into the new one, folders included, and goes away`() {
        put("Download/Orion/rapor.pdf")
        put("Download/Orion/arsiv/a.txt")
        put("Download/baska.pdf")
        assertEquals(2, AgentFolder.moveFormer(tmp.root))
        assertEquals("Download/Orion/rapor.pdf", File(tmp.root, "Download/Clavent/rapor.pdf").readText())
        assertTrue(File(tmp.root, "Download/Clavent/arsiv/a.txt").isFile)
        assertFalse(File(tmp.root, "Download/Orion").exists())
        assertTrue(File(tmp.root, "Download/baska.pdf").isFile)
    }

    @Test fun `a taken name is never overwritten and its old file stays reachable`() {
        val old = put("Download/Orion/rapor.pdf", "old")
        put("Download/Clavent/rapor.pdf", "new")
        assertEquals(0, AgentFolder.moveFormer(tmp.root))
        assertEquals("old", old.readText())
        assertEquals("new", File(tmp.root, "Download/Clavent/rapor.pdf").readText())
        assertEquals(old, AgentFolder.current(old))
    }

    @Test fun `nothing is made on a phone that never had the old folder`() {
        assertEquals(0, AgentFolder.moveFormer(tmp.root))
        assertFalse(File(tmp.root, "Download/Clavent").exists())
    }

    @Test fun `an old path finds the moved file and other paths stay as they are`() {
        val old = put("Download/Orion/rapor.pdf")
        AgentFolder.moveFormer(tmp.root)
        assertTrue(AgentFolder.current(old).isFile)
        for (other in listOf("Download/Orionid/x.pdf", "Download/x.pdf", "Orion/x.pdf")) {
            val file = File(tmp.root, other)
            assertEquals(file, AgentFolder.current(file))
        }
    }

    @Test fun `the old trash takes the new name and an old trash path still restores`() {
        val rules = FileRules(tmp.root)
        put(".orion-trash/17/Documents/not.txt", "not")
        assertEquals(1, AgentFolder.moveFormer(tmp.root))
        val trashed = checkNotNull(rules.resolve("/sdcard/.orion-trash/17/Documents/not.txt"))
        assertTrue(trashed.path.startsWith(rules.trashDir.path))
        assertEquals("not", rules.restore(trashed).readText())
        assertFalse(File(tmp.root, ".orion-trash").exists())
    }

    @Test fun `the file tools read and write an old path in the new folder`() {
        val rules = FileRules(tmp.root)
        put("Download/Orion/rapor.pdf")
        AgentFolder.moveFormer(tmp.root)
        val new = File(tmp.root.canonicalFile, "Download/Clavent")
        assertEquals(File(new, "rapor.pdf"), rules.resolve("/sdcard/Download/Orion/rapor.pdf"))
        assertEquals(File(new, "yeni.txt"), rules.resolve("Download/Orion/yeni.txt"))
        assertEquals(new, rules.resolve("/sdcard/Download/Orion"))
    }
}
