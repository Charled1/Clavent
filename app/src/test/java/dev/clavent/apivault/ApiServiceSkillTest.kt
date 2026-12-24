package dev.clavent.apivault

import dev.clavent.chat.SkillTools
import dev.clavent.policy.AutoPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The bundled `api-servis-tanimi` skill teaches the agent the ADR-0067 definition schema: every
 * JSON example in it must pass the real validator, so the docs can never drift from the code.
 */
class ApiServiceSkillTest {
    private val skillFile = File("src/main/assets/dsh-skills/api-servis-tanimi/SKILL.md")

    private fun skillText(): String {
        assertTrue("bundled api skill is missing: ${skillFile.path}", skillFile.isFile)
        return skillFile.readText()
    }

    private fun jsonBlocks(text: String): List<String> =
        Regex("```json\\s+(.*?)\\s+```", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()

    @Test fun `every json example in the bundled api skill parses as a service definition`() {
        val blocks = jsonBlocks(skillText())
        assertEquals("json example count", 5, blocks.size)
        blocks.forEach { block ->
            val result = ServiceDefinitions.parse(block)
            assertTrue(
                "example rejected: ${result.exceptionOrNull()?.message}\n$block",
                result.isSuccess,
            )
        }
    }

    @Test fun `the bundled api skill examples cover the required auth and param shapes`() {
        val compact = jsonBlocks(skillText()).joinToString("\n").replace(Regex("\\s"), "")
        assertTrue("missing query-key auth", compact.contains("\"type\":\"query\""))
        assertTrue("missing header-key auth", compact.contains("\"type\":\"header\""))
        assertTrue("missing keyless auth", compact.contains("\"type\":\"none\""))
        assertTrue("missing X-Api-Key header", compact.contains("\"name\":\"X-Api-Key\""))
        assertTrue("missing path placeholder", compact.contains("/teams/{team_id}"))
        assertTrue("missing enum param", compact.contains("\"type\":\"enum\""))
        assertTrue("missing keyless POST", compact.contains("\"method\":\"POST\"") && compact.contains("\"body\":["))
        assertTrue("missing integer param", compact.contains("\"type\":\"integer\""))
        assertTrue("missing integer bounds", compact.contains("\"min\":") && compact.contains("\"max\":"))
    }

    @Test fun `the bundled api skill names only registered tools`() {
        val classified = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED
        val tools = SkillTools.extract(skillText())
        assertTrue("skill declares no tools", tools.isNotEmpty())
        val unknown = tools.filter { it !in classified }
        assertTrue("skill names unregistered tools: $unknown", unknown.isEmpty())
    }

    @Test fun `the bundled api skill carries name and description frontmatter`() {
        val lines = skillText().lines()
        assertEquals("---", lines.firstOrNull()?.trim())
        assertTrue("frontmatter name", "name: api-servis-tanimi" in lines)
        val description = lines.firstOrNull { it.trimStart().startsWith("description:") }
        assertTrue("frontmatter description missing", description != null)
        assertTrue(
            "frontmatter description is blank",
            description?.substringAfter(':')?.isNotBlank() == true,
        )
    }
}
