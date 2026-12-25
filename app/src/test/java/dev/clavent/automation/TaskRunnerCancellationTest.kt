package dev.clavent.automation

import android.app.Application
import android.content.Intent
import dev.clavent.chat.ChatHistory
import dev.clavent.engine.DshRoute
import dev.clavent.engine.DshTaskEngine
import dev.clavent.mcp.PauseGate
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** A plain Application so Robolectric never boots the real ClaventApp graph. */
class PlainTestApplication : Application()

/**
 * Report B: a cancelled queued run must end CANCELLED, never FAILED. The fake engine throws
 * CancellationException the way a dying engine peer does; the runner must rethrow it after
 * recording the cancellation, and the rest of a template chain must cancel with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class TaskRunnerCancellationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val cancellingEngine =
        object : DshTaskEngine {
            override suspend fun run(
                taskId: String,
                prompt: String,
                allowedTools: Set<String>,
                timeoutMs: Long,
                taskModel: String,
                routeOverride: DshRoute?,
                onProcessStarted: (Long, String) -> Unit,
            ): RunResult = throw CancellationException("engine gone")
        }

    /** First call dies with CancellationException (engine death); later calls succeed. */
    private val flakyEngine =
        object : DshTaskEngine {
            private val calls = AtomicInteger(0)

            override suspend fun run(
                taskId: String,
                prompt: String,
                allowedTools: Set<String>,
                timeoutMs: Long,
                taskModel: String,
                routeOverride: DshRoute?,
                onProcessStarted: (Long, String) -> Unit,
            ): RunResult =
                if (calls.incrementAndGet() == 1) {
                    throw CancellationException("engine gone")
                } else {
                    RunResult(true, "ok", null)
                }
        }

    private fun runner(
        queue: TaskQueue,
        engine: DshTaskEngine = cancellingEngine,
    ): TaskRunner =
        TaskRunner(
            RuntimeEnvironment.getApplication(),
            TaskStore(tmp.root),
            ChatHistory(File(tmp.root, "meta.properties")),
            templates = TemplateStore(tmp.root),
            taskEngine = engine,
            queue = queue,
            pauseGate = PauseGate(),
            alarmIntent = { ctx, _ -> Intent(ctx, PlainTestApplication::class.java) },
            openIntent = { ctx -> Intent(ctx, PlainTestApplication::class.java) },
        )

    /** Polls until [id] reaches a terminal state (the runner loop ticks every 250 ms). */
    private fun awaitTerminal(
        queue: TaskQueue,
        id: String,
    ): TaskRunState? {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val run = queue.runs.value.firstOrNull { it.id == id }
            if (run != null && run.state != TaskRunState.QUEUED && run.state != TaskRunState.RUNNING) return run.state
            Thread.sleep(POLL_MS)
        }
        return queue.runs.value.firstOrNull { it.id == id }?.state
    }

    @Test fun cancelledBatchRunEndsCancelledNotFailed() {
        val queue = TaskQueue(tmp.root)
        val queued =
            queue.enqueue(
                TaskRunRequest(
                    id = "batch:b1:0",
                    name = "Batch",
                    prompt = "p",
                    model = "",
                    engine = "dsh",
                    batchId = "b1",
                ),
            )
        runner(queue).start()
        assertEquals(TaskRunState.CANCELLED, awaitTerminal(queue, queued.id))
    }

    @Test fun theFullStopEmptiesTheQueue() {
        val queue = TaskQueue(tmp.root)

        fun waiting(id: String) = queue.enqueue(TaskRunRequest(id = id, name = id, prompt = "p", model = "", engine = "dsh"))
        val running = waiting("now")
        queue.markRunning(running.id)
        waiting("next")
        waiting("later")
        assertEquals(2, runner(queue).cancelQueued())
        assertEquals(
            mapOf("now" to TaskRunState.RUNNING, "next" to TaskRunState.CANCELLED, "later" to TaskRunState.CANCELLED),
            queue.runs.value.associate { it.taskId to it.state },
        )
    }

    @Test fun cancelledChainStepCancelsTheRunAndItsChain() {
        val queue = TaskQueue(tmp.root)
        val template =
            TaskTemplate(
                id = "t1",
                name = "Chain",
                steps = listOf(TaskStep("one", "first"), TaskStep("two", "second")),
            )
        val first =
            queue.enqueue(
                TaskRunRequest(
                    id = "template:t1",
                    name = "Chain",
                    prompt = "p1",
                    model = "m",
                    engine = "dsh",
                    stepIndex = 0,
                    chainId = "chain-1",
                    templateSnapshot = template,
                ),
            )
        val second =
            queue.enqueue(
                TaskRunRequest(
                    id = "template:t1",
                    name = "Chain",
                    prompt = "p2",
                    model = "m",
                    engine = "dsh",
                    stepIndex = 1,
                    chainId = "chain-1",
                    templateSnapshot = template,
                ),
            )
        runner(queue).start()
        assertEquals(TaskRunState.CANCELLED, awaitTerminal(queue, first.id))
        assertEquals(TaskRunState.CANCELLED, queue.runs.value.first { it.id == second.id }.state)
    }

    /**
     * Review 1: an engine-death CancellationException must not kill the runner loop — the run after the
     * cancelled one still executes (the loop coroutine is not itself cancelled).
     */
    @Test fun runAfterACancelledRunStillExecutes() {
        val queue = TaskQueue(tmp.root)
        val first =
            queue.enqueue(
                TaskRunRequest(
                    id = "batch:b2:0",
                    name = "Batch",
                    prompt = "p",
                    model = "",
                    engine = "dsh",
                    batchId = "b2",
                    itemIndex = 0,
                ),
            )
        val second =
            queue.enqueue(
                TaskRunRequest(
                    id = "batch:b2:1",
                    name = "Batch",
                    prompt = "p",
                    model = "",
                    engine = "dsh",
                    batchId = "b2",
                    itemIndex = 1,
                ),
            )
        runner(queue, flakyEngine).start()
        assertEquals(TaskRunState.CANCELLED, awaitTerminal(queue, first.id))
        assertEquals(TaskRunState.SUCCEEDED, awaitTerminal(queue, second.id))
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
