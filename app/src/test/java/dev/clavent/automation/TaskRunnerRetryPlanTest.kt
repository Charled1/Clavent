package dev.clavent.automation

import android.content.Intent
import dev.clavent.chat.ChatHistory
import dev.clavent.chat.DshHistory
import dev.clavent.engine.DshRoute
import dev.clavent.engine.DshTaskEngine
import dev.clavent.mcp.PauseGate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Harness item 3 (ADR-0081): a retried task run starts a new engine session, so the list its last attempt
 * wrote has to reach it through the prompt — also when that attempt died without reporting a result.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class TaskRunnerRetryPlanTest {
    @get:Rule val tmp = TemporaryFolder()

    private val prompts = CopyOnWriteArrayList<String>()
    private val dsh by lazy { DshHistory(File(tmp.root, "log")) }

    /** The first run writes a list and dies; later runs succeed. */
    private val engine =
        object : DshTaskEngine {
            override suspend fun run(
                taskId: String,
                prompt: String,
                allowedTools: Set<String>,
                timeoutMs: Long,
                taskModel: String,
                routeOverride: DshRoute?,
                onProcessStarted: (Long, String) -> Unit,
            ): RunResult {
                prompts += prompt
                if (prompts.size > 1) return RunResult(true, "ok", "auto_second")
                onProcessStarted(0L, "auto_first")
                writeList("auto_first")
                error("engine died")
            }
        }

    private fun writeList(session: String) =
        dsh.append(
            session,
            Json.parseToJsonElement(
                """{"type":"todo/write","seq":1,"data":{"todos":[{"content":"dosyayı bul","status":"completed"},""" +
                    """{"content":"gönder","status":"in_progress"}]}}""",
            ).jsonObject,
        )

    private fun runner(queue: TaskQueue): TaskRunner =
        TaskRunner(
            RuntimeEnvironment.getApplication(),
            TaskStore(tmp.root),
            ChatHistory(File(tmp.root, "meta.properties"), dsh),
            templates = TemplateStore(tmp.root),
            taskEngine = engine,
            queue = queue,
            pauseGate = PauseGate(),
            alarmIntent = { ctx, _ -> Intent(ctx, PlainTestApplication::class.java) },
            openIntent = { ctx -> Intent(ctx, PlainTestApplication::class.java) },
        )

    private fun request() =
        TaskRunRequest(id = "batch:r:0", name = "Gönder", prompt = "raporu gönder", model = "", batchId = "r")

    private fun awaitEnd(
        queue: TaskQueue,
        id: String,
    ): QueuedTaskRun {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            queue.runs.value.firstOrNull { it.id == id && it.endedAt != null }?.let { return it }
            Thread.sleep(POLL_MS)
        }
        error("run $id did not end: ${queue.runs.value}")
    }

    @Test fun aRetryGetsTheListOfTheAttemptThatDied() {
        val queue = TaskQueue(tmp.root)
        val first = queue.enqueue(request())
        val runner = runner(queue)
        runner.start()
        val failed = awaitEnd(queue, first.id)
        assertEquals(TaskRunState.FAILED, failed.state)
        assertEquals("the session of a run that threw is kept", "auto_first", failed.sessionId)

        val retried = checkNotNull(runner.retryRun(first.id))
        assertEquals(TaskRunState.SUCCEEDED, awaitEnd(queue, retried.id).state)
        assertFalse(prompts[0].contains("dosyayı bul"))
        assertTrue(prompts[1], prompts[1].contains("1. [tamam] dosyayı bul\n2. [yarım] gönder"))
    }

    @Test fun theSessionOfARunTheAppDiedInSurvivesTheRestart() {
        val before = TaskQueue(tmp.root)
        val run = before.enqueue(request())
        before.markRunning(run.id)
        before.attachSession(run.id, "auto_first")

        val after = TaskQueue(tmp.root)
        assertEquals(1, after.recoverInterrupted())
        val interrupted = after.runs.value.single()
        assertEquals(TaskRunState.FAILED, interrupted.state)
        assertEquals("auto_first", interrupted.sessionId)
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
