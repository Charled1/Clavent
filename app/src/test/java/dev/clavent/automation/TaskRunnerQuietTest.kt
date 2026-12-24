package dev.clavent.automation

import android.app.NotificationManager
import android.content.Intent
import dev.clavent.chat.ChatHistory
import dev.clavent.engine.DshRoute
import dev.clavent.engine.DshTaskEngine
import dev.clavent.mcp.PauseGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** ADR-0106: a goal's work turn in the queue has exactly its own tools and words, tells nobody and teaches nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class TaskRunnerQuietTest {
    @get:Rule val tmp = TemporaryFolder()

    private val calls = CopyOnWriteArrayList<Triple<String, String, Set<String>>>()
    private val learned = CopyOnWriteArrayList<String>()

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
                calls += Triple(taskId, prompt, allowedTools)
                return RunResult(true, "Fiyata baktım", null)
            }
        }

    private val hook =
        object : TaskMemoryHook {
            override fun recall(query: String) = "Kullanıcı çay içer"

            override suspend fun afterRun(
                taskId: String,
                prompt: String,
                result: String,
                ok: Boolean,
            ) {
                learned += taskId
            }
        }

    @Test
    fun `a goal's turn runs with its own list and leaves no notice, no memory and no retry`() {
        val app = RuntimeEnvironment.getApplication()
        val queue = TaskQueue(tmp.root)
        val runner =
            TaskRunner(
                app,
                TaskStore(tmp.root),
                ChatHistory(File(tmp.root, "meta.properties")),
                templates = TemplateStore(tmp.root),
                taskEngine = engine,
                queue = queue,
                pauseGate = PauseGate(),
                alarmIntent = { ctx, _ -> Intent(ctx, PlainTestApplication::class.java) },
                openIntent = { ctx -> Intent(ctx, PlainTestApplication::class.java) },
            ).also { it.memoryHook = hook }
        runner.start()
        val run = runner.enqueueGoal("goal:a", "Tatil", "Bilete bak", setOf("web_search", "goal_step"), "t1")!!
        val end = System.currentTimeMillis() + WAIT_MS
        while (queue.runs.value.single().state.let { it == TaskRunState.QUEUED || it == TaskRunState.RUNNING } && System.currentTimeMillis() < end) Thread.sleep(POLL_MS)
        Thread.sleep(SETTLE_MS)
        assertEquals(TaskRunState.SUCCEEDED, queue.runs.value.single().state)
        assertEquals(listOf(Triple("goal:a", "Bilete bak", setOf("web_search", "goal_step"))), calls.toList())
        assertTrue(learned.isEmpty())
        assertTrue(Shadows.shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
        assertNull(runner.retryRun(run.id))
    }

    private companion object {
        const val WAIT_MS = 15_000L
        const val POLL_MS = 20L
        const val SETTLE_MS = 300L
    }
}
