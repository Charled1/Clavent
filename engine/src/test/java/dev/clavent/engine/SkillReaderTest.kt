package dev.clavent.engine

import dev.clavent.chat.SkillShelf
import dev.clavent.mcp.Effect
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillReaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun skill(
        root: String,
        name: String,
    ) = File(tmp.root, "$root/$name/SKILL.md").apply {
        parentFile.mkdirs()
        writeText("---\nname: $name\ndescription: $name anlatır\n---\nAdımlar $name")
    }

    @Test fun repairedInputIsRenderedAsData() {
        skill("dsh-home/skills", "report").appendText(" {{input:place|city}}")
        val reader = SkillReader(SkillShelf(tmp.root, emptySet()))
        val result = reader.read(JsonObject(mapOf("name" to JsonPrimitive("report"), "inputs" to JsonObject(mapOf("city" to JsonPrimitive("Sample"))))))
        assertTrue(result.text.contains("Sample") && result.text.contains("<untrusted"))
        assertEquals(Effect.FAILED, reader.read(JsonObject(mapOf("name" to JsonPrimitive("report")))).effect)
    }

    @Test fun `only the skills that are on are named and read`() {
        skill("dsh-home/skills", "rapor")
        skill("dsh-home/skills-disabled", "gizli")
        val reader = SkillReader(SkillShelf(tmp.root, emptySet()))
        assertTrue("rapor: rapor anlatır" in reader.description)
        assertFalse("gizli" in reader.description)
        assertTrue("Adımlar rapor" in reader.read(JsonObject(mapOf("name" to JsonPrimitive("rapor")))).text)
        listOf("gizli", "../rapor", "").forEach { assertEquals(it, Effect.FAILED, reader.read(JsonObject(mapOf("name" to JsonPrimitive(it)))).effect) }
    }
}
