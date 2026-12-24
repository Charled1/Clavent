package dev.clavent.tools.document

import dev.clavent.chat.SkillTools
import dev.clavent.policy.AutoPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The bundled `belge-olusturucu` skill teaches the agent the `document_create` model: every JSON
 * example must pass the real [DocumentSpecParser], so the docs can never drift from the code.
 */
class BelgeOlusturucuSkillTest {
    private val skillFile = File("src/main/assets/dsh-skills/belge-olusturucu/SKILL.md")

    private fun skillText(): String {
        assertTrue("bundled belge skill is missing: ${skillFile.path}", skillFile.isFile)
        return skillFile.readText()
    }

    private fun jsonBlocks(text: String): List<String> =
        Regex("```json\\s+(.*?)\\s+```", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()

    private fun prose(text: String): String = text.replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), "")

    @Test fun `every json example in the bundled belge skill parses as a document`() {
        val blocks = jsonBlocks(skillText())
        assertEquals("json example count", 3, blocks.size)
        val formats = mutableSetOf<String>()
        blocks.forEach { block ->
            val args = Json.parseToJsonElement(block) as? JsonObject
            assertTrue("example is not a JSON object\n$block", args != null)
            args!!
            val format = (args["format"] as? JsonPrimitive)?.contentOrNull
            assertTrue("example needs a format\n$block", format in setOf("pdf", "docx", "xlsx"))
            formats += format!!
            val title = (args["title"] as? JsonPrimitive)?.contentOrNull
            val body = args["blocks"] as? JsonArray
            assertTrue("example needs blocks\n$block", body != null)
            val spec = DocumentSpecParser.parse(format, title, body!!)
            assertTrue("example has blocks\n$block", spec.blocks.isNotEmpty())
        }
        assertEquals("all three formats covered", setOf("pdf", "docx", "xlsx"), formats)
    }

    @Test fun `the bundled belge skill examples cover page breaks numbers and turkish text`() {
        val compact = jsonBlocks(skillText()).joinToString("\n").replace(Regex("\\s"), "")
        assertTrue("missing page_break", compact.contains("\"type\":\"page_break\""))
        assertTrue("missing numeric cell", compact.contains("25.5"))
        assertTrue("missing turkish text", compact.contains("ğ") && compact.contains("Ş"))
        assertTrue("missing table", compact.contains("\"type\":\"table\""))
    }

    @Test fun `the bundled belge skill prose names only registered tools`() {
        val classified = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED
        val tools = SkillTools.extract(prose(skillText()))
        assertTrue("skill declares no tools", tools.isNotEmpty())
        val unknown = tools.filter { it !in classified }
        assertTrue("skill names unregistered tools: $unknown", unknown.isEmpty())
        assertTrue("skill names document_create", "document_create" in tools)
    }

    @Test fun `the bundled belge skill carries name and a short description frontmatter`() {
        val lines = skillText().lines()
        assertEquals("---", lines.firstOrNull()?.trim())
        assertTrue("frontmatter name", "name: belge-olusturucu" in lines)
        val description = lines.firstOrNull { it.trimStart().startsWith("description:") }
        val value = description?.substringAfter(':')?.trim().orEmpty()
        assertTrue("frontmatter description is blank", value.isNotBlank())
        assertTrue("frontmatter description is ${value.length} chars (max 250)", value.length <= 250)
    }
}
