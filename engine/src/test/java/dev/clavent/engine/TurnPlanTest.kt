package dev.clavent.engine

import dev.clavent.brain.BrainCall
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnPlanTest {
    private val ran = mutableListOf<String>()
    private val reviews = mutableListOf<String>()

    private fun work(
        run: String = "chat",
        approve: suspend (String, String) -> Boolean = { _, _ -> true },
    ) = TurnWork(
        "session", run, DshRoute.DEFAULT, "test", null,
        has = { true },
        reads = { it == "read" || it.startsWith("screen_") },
        emit = {},
        approveChange = { name, step ->
            reviews += "$name $step"
            approve(name, step)
        },
    ) { c ->
        ran += c.tool
        when (c.tool) {
            "blocked" -> ToolResult("offline", Effect.FAILED)
            "uncertain" -> ToolResult("timeout", Effect.UNKNOWN)
            "read" -> ToolResult("result", Effect.NO_CHANGE)
            else -> ToolResult("saved", Effect.CHANGED)
        }
    }

    private fun action(
        name: String,
        json: String = "{}",
    ) = BrainCall(name, name, Json.parseToJsonElement(json).jsonObject, true)

    private fun plan(
        second: String,
        first: String = "Collect",
        status: String = "in_progress",
    ) = action(
        TurnWork.TODO,
        """{"todos":[{"content":"$first","status":"completed"},{"content":"$second","status":"$status"},{"content":"Report","status":"pending"}]}""",
    )

    @Test fun failedStepCannotEraseHistoryRepeatOrClaimCompletion() =
        runBlocking {
            val work = work()
            work.did(plan("Send"))
            work.did(action("blocked"))
            assertEquals("FAILED", work.did(plan("Send")).effect)
            assertEquals("FAILED", work.did(plan("Save", first = "Different")).effect)
            assertEquals("FAILED", work.did(plan("Save", status = "completed")).effect)
            assertEquals("FAILED", work.did(action("save")).effect)
            assertEquals("NO_CHANGE", work.did(plan("Save")).effect)
            assertEquals("FAILED", work.did(plan("Save", status = "completed")).effect)
            assertEquals("FAILED", work.did(action(TurnWork.DONE, """{"summary":"done"}""")).effect)
            assertEquals("CHANGED", work.did(action("save")).effect)
            assertEquals("NO_CHANGE", work.did(plan("Save", status = "completed")).effect)
            assertEquals(listOf("blocked", "save"), ran)
            assertEquals(listOf("save Save"), reviews)
        }

    @Test fun throwingWriteBlocksUntilReplanned() =
        runBlocking {
            val work = work()
            work.did(plan("Send"))
            assertEquals("UNKNOWN", work.watched(action("send")) { error("interrupted") }.effect)
            assertEquals("FAILED", work.did(action("save")).effect)
            assertTrue(ran.isEmpty())
            assertEquals("NO_CHANGE", work.did(plan("Verify")).effect)
            assertEquals("NO_CHANGE", work.did(action("read")).effect)
            assertEquals(listOf("read Verify"), reviews)
        }

    @Test fun backgroundCannotExpandTheOriginalGrant() =
        runBlocking {
            val work = work("task")
            withContext(TaskCalls.Grant("job", setOf("blocked", "read"))) {
                work.did(plan("Send"))
                work.did(action("blocked"))
                work.did(plan("Check"))
                assertEquals("NEEDS_USER", work.did(action("save")).effect)
                assertEquals("NO_CHANGE", work.did(action("read")).effect)
            }
            assertTrue(reviews.isEmpty())
            assertEquals(listOf("blocked", "read"), ran)
        }

    @Test fun changedPlanInvalidatesAnApprovalAlreadyInFlight() =
        runBlocking {
            lateinit var work: TurnWork
            work =
                this@TurnPlanTest.work { _, _ ->
                    work.did(plan("Alternative"))
                    true
                }
            work.did(plan("Send"))
            work.did(action("uncertain"))
            work.did(plan("Check"))
            assertEquals("FAILED", work.did(action("read")).effect)
            assertEquals(listOf("uncertain"), ran)
        }

    @Test fun unrelatedReadCannotConfirmAContradictedWrite() =
        runBlocking {
            val work = work()
            work.watched(action("save")) { ToolResult("saved", Effect.CHANGED, verification = dev.clavent.mcp.Verification.CONTRADICTED) }
            work.did(action("read"))
            assertTrue(work.unproven())
            assertEquals("FAILED", work.did(action(TurnWork.DONE, """{"summary":"saved"}""")).effect)
            val event = dev.clavent.brain.BrainEvent("s", 1, "message/completed", null, Json.parseToJsonElement("""{"text":"saved"}""").jsonObject)
            assertEquals("check", work.checked(event, "check").data.word("text"))
        }

    @Test fun alternatingScreenToolsStopOnlyOnUnchangedResults() =
        runBlocking {
            for (unchanged in listOf(true, false)) {
                val work = work()
                repeat(6) { i ->
                    work.watched(action(if (i % 2 == 0) "screen_read" else "screen_ocr")) {
                        ToolResult(if (unchanged) "same ${i % 2}" else "page $i", Effect.NO_CHANGE)
                    }
                }
                assertEquals(if (unchanged) "FAILED" else "CHANGED", work.did(action("save")).effect)
                assertEquals(unchanged, work.unproven())
            }
        }

    @Test fun compactionKeepsCorrectionsPendingWorkAndVerifiedActions() =
        runBlocking {
            val work = work()
            work.did(plan("Check"))
            work.corrected("Do not send. Read only.")
            work.watched(action("read")) { ToolResult("record", Effect.NO_CHANGE, verification = dev.clavent.mcp.Verification.VERIFIED) }
            repeat(4) {
                val saved = work.retained()
                assertTrue("Do not send" in saved && "Check" in saved && "Report" in saved && "read" in saved)
            }
        }
}
