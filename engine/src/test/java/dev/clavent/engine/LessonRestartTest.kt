package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LessonRestartTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedToolLessonSurvivesRestartAndHonoursForgetting() {
        val request = "inspect weekly archive reports"
        val books = AgentBooks(tmp.root)
        val args = JsonObject(emptyMap())
        val turn =
            Lessons.Turn(
                listOf(
                    Attempt.of("old_search", args, "FAILED", "There is no such tool here", true, ""),
                    Attempt.of("archive_search", args, "NO_CHANGE", "found", true, ""),
                ),
                Topics.of(request),
                told = "Use archive_search for weekly reports.",
                done = true,
            )
        books.lessons.update { Lessons.learn(it, turn, books.now()) }

        fun reopen() =
            TurnWork(
                "new",
                "chat",
                DshRoute.DEFAULT,
                "inspect weekly archive reports again",
                AgentBooks(tmp.root),
                has = { true },
                reads = { true },
                emit = {},
            ) { ToolResult("", Effect.NO_CHANGE) }.before()
        assertTrue("archive_search" in reopen())
        val ids = books.lessons.all().joinToString { it.getValue("id").toString() }
        tmp.root.resolve("lessons-control.json").writeText("""{"forgotten":[$ids]}""")
        assertTrue(reopen().isEmpty())
    }

    @Test fun similarRequestsRankAvailableMethodsOncePerTurn() {
        val request = "inspect weekly archive reports"
        var rows = emptyList<JsonObject>()
        repeat(4) { i ->
            for (tool in listOf("archive_search", "old_search")) {
                val ok = tool == "archive_search" || i == 0
                val attempt = Attempt(tool, "", read = true, ok = ok, failed = !ok)
                rows = Lessons.learn(rows, Lessons.Turn(listOf(attempt, attempt), Topics.of(request), done = ok), 100L + i)
            }
        }

        fun recall(
            text: String,
            has: (String) -> Boolean = { true },
        ) = Lessons.recall(rows, text, 200L, has).filter { it.word("kind") == "method" }
        val best = recall("$request again").single()
        assertTrue(best.word("tool") == "archive_search" && "4/4" in Lessons.line(best))
        assertTrue(recall("book railway tickets").isEmpty())
        assertTrue(recall(request) { it != "archive_search" }.isEmpty())
        assertTrue(rows.none { "weekly" in it.toString() })
    }

    @Test fun repeatedQueriesProduceOneInactiveDraftWithoutInputValues() {
        val drafts = dev.clavent.chat.SkillDrafts(tmp.root)
        val books = AgentBooks(tmp.root.resolve("books"), drafts = drafts)
        repeat(5) { i ->
            val args = JsonObject(mapOf("query" to kotlinx.serialization.json.JsonPrimitive("private-$i")))
            val call = Attempt.of("web_search", args, "NO_CHANGE", "private result", true, "")
            val turn = Lessons.Turn(listOf(call), Topics.of("check weekly archive reports"), done = true)
            books.lessons.update { Lessons.learn(it, turn, 10L + i) }
            books.suggest(turn)
            if (i < 2) assertTrue(drafts.list().isEmpty())
        }
        val draft = drafts.list().single()
        assertTrue("{{query}}" in draft.body && "private" !in draft.body)
        assertTrue(!tmp.root.resolve("dsh-home/skills").exists())
    }
}
