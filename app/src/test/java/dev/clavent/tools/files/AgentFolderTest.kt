package dev.clavent.tools.files

import org.junit.Assert.assertEquals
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

    @Test fun `a file still in the old folder is found there`() {
        val old = put("Download/Orion/rapor.pdf", "old")
        put("Download/Clavent/rapor.pdf", "new")
        assertEquals(old, AgentFolder.current(old))
    }

    @Test fun `an old path finds the moved file and other paths stay as they are`() {
        put("Download/Clavent/rapor.pdf")
        assertTrue(AgentFolder.current(File(tmp.root, "Download/Orion/rapor.pdf")).isFile)
        for (other in listOf("Download/Orionid/x.pdf", "Download/x.pdf", "Orion/x.pdf")) {
            val file = File(tmp.root, other)
            assertEquals(file, AgentFolder.current(file))
        }
    }

    @Test fun `an old trash path still restores`() {
        val rules = FileRules(tmp.root)
        put("${FileRules.TRASH}/17/Documents/not.txt", "not")
        val trashed = checkNotNull(rules.resolve("/sdcard/.orion-trash/17/Documents/not.txt"))
        assertTrue(trashed.path.startsWith(rules.trashDir.path))
        assertEquals("not", rules.restore(trashed).readText())
    }

    @Test fun `the file tools read and write an old path in the new folder`() {
        val rules = FileRules(tmp.root)
        put("Download/Clavent/rapor.pdf")
        val new = File(tmp.root.canonicalFile, "Download/Clavent")
        assertEquals(File(new, "rapor.pdf"), rules.resolve("/sdcard/Download/Orion/rapor.pdf"))
        assertEquals(File(new, "yeni.txt"), rules.resolve("Download/Orion/yeni.txt"))
        assertEquals(new, rules.resolve("/sdcard/Download/Orion"))
    }
}
