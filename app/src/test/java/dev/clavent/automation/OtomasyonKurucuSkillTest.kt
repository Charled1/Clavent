package dev.clavent.automation

import dev.clavent.chat.SkillTools
import dev.clavent.policy.AutoPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/**
 * The bundled `otomasyon-kurucu` skill teaches the agent the automation schemas: every YAML
 * connector example must parse with the real [ConnectorParser] and name only dispatched triggers
 * and real step tools, and every JSON task example must pass the real [Trigger.validate] that
 * `task_create` uses — so the docs can never drift from the code.
 */
class OtomasyonKurucuSkillTest {
    private val skillFile = File("src/main/assets/dsh-skills/otomasyon-kurucu/SKILL.md")

    /** Triggers the connector engine actually dispatches on save (ConnectorSaveTool). */
    private val dispatched = setOf("notification", "once", "daily")

    /** Steps a connector may never run (ConnectorSaveTool forbids rewriting the automation set). */
    private val forbiddenSteps = setOf("connector_save", "connector_delete")

    private fun skillText(): String {
        assertTrue("bundled otomasyon skill is missing: ${skillFile.path}", skillFile.isFile)
        return skillFile.readText()
    }

    private fun fenced(
        text: String,
        lang: String,
    ): List<String> =
        Regex("```$lang\\s+(.*?)\\s+```", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()

    private fun prose(text: String): String = text.replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), "")

    @Test fun `every yaml example in the bundled otomasyon skill parses as a connector`() {
        val blocks = fenced(skillText(), "yaml")
        assertEquals("yaml example count", 4, blocks.size)
        val classified = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED
        blocks.forEach { block ->
            val connector =
                runCatching { ConnectorParser.parse(block) }.getOrElse {
                    throw AssertionError("example rejected: ${it.message}\n$block", it)
                }
            assertTrue(
                "trigger '${connector.trigger.type}' is not dispatched by the connector engine\n$block",
                connector.trigger.type in dispatched,
            )
            assertTrue("connector needs at least one step\n$block", connector.steps.isNotEmpty())
            connector.steps.forEach { step ->
                assertTrue("step tool '${step.tool}' is not a registered tool\n$block", step.tool in classified)
                assertTrue(
                    "step tool '${step.tool}' may not run as a connector step\n$block",
                    step.tool !in forbiddenSteps,
                )
            }
        }
    }

    @Test fun `every json example in the bundled otomasyon skill passes the real trigger validator`() {
        val blocks = fenced(skillText(), "json")
        assertEquals("json example count", 2, blocks.size)
        val now = LocalDateTime.of(2026, 1, 1, 0, 0)
        blocks.forEach { block ->
            val args = Json.parseToJsonElement(block) as? JsonObject
            assertTrue("task example is not a JSON object\n$block", args != null)
            args!!
            assertTrue("task example needs a name\n$block", !args.str("name").isNullOrBlank())
            assertTrue("task example needs a prompt\n$block", !args.str("prompt").isNullOrBlank())
            val trigger =
                Trigger(
                    type = args.str("trigger").orEmpty(),
                    time = args.str("time"),
                    minutes = args.int("minutes"),
                    packageName = args.str("packageName"),
                    contains = args.str("contains"),
                    at = args.str("at"),
                    days = args.str("days")?.split(',')?.mapNotNull { it.trim().toIntOrNull() },
                    eventKind = args.str("event_kind"),
                )
            val problem = trigger.validate(now)
            assertTrue("trigger rejected: $problem\n$block", problem == null)
            if (args.bool("remind_only") == true) {
                assertEquals("remind_only is only allowed with the once trigger\n$block", "once", trigger.type)
            }
        }
    }

    @Test fun `the bundled otomasyon skill examples cover the required triggers and variables`() {
        val text = skillText()
        val compact = (fenced(text, "yaml") + fenced(text, "json")).joinToString("\n").replace(Regex("\\s"), "")
        listOf(
            "type:notification",
            "type:daily",
            "type:once",
            "\"trigger\":\"notification\"",
            "\"trigger\":\"interval\"",
            "notify_user",
            "\${body}",
            "\${date+3d}",
            "on_error:ask_user",
            "\"condition\"",
        ).forEach { needle -> assertTrue("missing example shape: $needle", compact.contains(needle)) }
    }

    @Test fun `the bundled otomasyon skill prose names only registered tools`() {
        val classified = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED
        val tools = SkillTools.extract(prose(skillText()))
        assertTrue("skill declares no tools", tools.isNotEmpty())
        val unknown = tools.filter { it !in classified }
        assertTrue("skill names unregistered tools: $unknown", unknown.isEmpty())
    }

    @Test fun `the bundled otomasyon skill carries name and a short description frontmatter`() {
        val lines = skillText().lines()
        assertEquals("---", lines.firstOrNull()?.trim())
        assertTrue("frontmatter name", "name: otomasyon-kurucu" in lines)
        val description = lines.firstOrNull { it.trimStart().startsWith("description:") }
        val value = description?.substringAfter(':')?.trim().orEmpty()
        assertTrue("frontmatter description is blank", value.isNotBlank())
        assertTrue("frontmatter description is ${value.length} chars (max 250)", value.length <= 250)
    }

    private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(name: String): Int? = str(name)?.toIntOrNull()

    private fun JsonObject.bool(name: String): Boolean? =
        (this[name] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.jsonPrimitive
            ?.content
            ?.toBooleanStrictOrNull()
}
