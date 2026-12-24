package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class EngineKnowledgeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun copiesKnowledgeIntoTheDshHomeAndRewritesChangedFiles() {
        val home = tmp.newFolder("home")
        val files = mutableMapOf("whatsapp.md" to "one")
        EngineKnowledge.install(home, files.keys) { ByteArrayInputStream(files.getValue(it).toByteArray()) }
        assertEquals("one", File(home, "knowledge/whatsapp.md").readText())
        files["whatsapp.md"] = "two"
        EngineKnowledge.install(home, files.keys) { ByteArrayInputStream(files.getValue(it).toByteArray()) }
        assertEquals("two", File(home, "knowledge/whatsapp.md").readText())
        assertTrue(File(home, "knowledge").isDirectory)
    }
}
