package dev.clavent.sports

import dev.clavent.apivault.ServiceDefinitions
import dev.clavent.chat.SkillTools
import dev.clavent.policy.AutoPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The bundled `spor-kaynagi` skill teaches the agent to connect a public sports API itself
 * (ADR-0076): every JSON example must pass the real service/mapping validators, and the skill
 * must only name registered tools and no specific commercial provider.
 */
class SportsSourceSkillTest {
    private val skillFile = File("src/main/assets/dsh-skills/spor-kaynagi/SKILL.md")

    private fun skillText(): String {
        assertTrue("bundled sports-source skill is missing: ${skillFile.path}", skillFile.isFile)
        return skillFile.readText()
    }

    private fun jsonBlocks(text: String): List<String> =
        Regex("```json\\s+(.*?)\\s+```", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()

    @Test fun `every json example in the bundled sports skill parses`() {
        val blocks = jsonBlocks(skillText())
        assertEquals("json example count", 2, blocks.size)
        blocks.forEach { block ->
            val asMapping = SportsSourceMappings.parse(block)
            val asService = ServiceDefinitions.parse(block)
            val why =
                "mapping: ${asMapping.exceptionOrNull()?.message}\n" +
                    "service: ${asService.exceptionOrNull()?.message}"
            assertTrue(
                "example is neither a valid mapping nor a valid service definition\n$block\n$why",
                asMapping.isSuccess || asService.isSuccess,
            )
        }
        assertTrue("no mapping example", blocks.any { SportsSourceMappings.parse(it).isSuccess })
    }

    @Test fun `the bundled sports skill names only registered tools`() {
        val classified = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED
        val tools = SkillTools.extract(skillText())
        assertTrue("skill declares no tools", tools.isNotEmpty())
        val unknown = tools.filter { it !in classified }
        assertTrue("skill names unregistered tools: $unknown", unknown.isEmpty())
        assertTrue("sports_source_set" in tools)
        assertTrue("sports_source_list" in tools)
        assertTrue("sports_source_remove" in tools)
    }

    @Test fun `the bundled sports skill names no commercial provider and states the terms duty`() {
        val text = skillText()
        listOf("ESPN", "EuroLeague", "TVF", "SofaScore", "Flashscore").forEach { banned ->
            assertFalse("skill names a commercial provider: $banned", text.contains(banned, ignoreCase = true))
        }
        assertTrue("terms responsibility missing", text.contains("responsible for the provider"))
        assertTrue("fictional host missing", text.contains("api.example-hoops.com"))
    }

    @Test fun `the bundled sports skill carries name and description frontmatter`() {
        val lines = skillText().lines()
        assertEquals("---", lines.firstOrNull()?.trim())
        assertTrue("frontmatter name", "name: spor-kaynagi" in lines)
        val description = lines.firstOrNull { it.trimStart().startsWith("description:") }
        assertTrue("frontmatter description missing", description != null)
        assertTrue(
            "frontmatter description is blank",
            description?.substringAfter(':')?.isNotBlank() == true,
        )
    }
}
