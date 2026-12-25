package dev.clavent.automation

import android.content.Intent
import dev.clavent.chat.ChatHistory
import dev.clavent.engine.DshRoute
import dev.clavent.engine.DshTaskEngine
import dev.clavent.mcp.PauseGate
import dev.clavent.memory.MemoryAuto
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.MemorySaveResult
import dev.clavent.memory.UserMemoryStore
import dev.clavent.settings.ProviderSecrets
import dev.clavent.taskMemoryHook
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Öğrenen hafıza görev turları wiring'i: koşunun prompt'una hatırlama girer; bitmiş başarılı
 * koşular 4 turda 1 çıkarım yapar (kaynak task:<id>); başarısız/iptal koşu ve autoLearn kapalı
 * hiçbir şey öğretmez.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class TaskRunnerMemoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeSecrets : ProviderSecrets {
        val values = mutableMapOf<String, String>()

        override fun get(name: String) = values[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) values.remove(name) else values[name] = value
        }

        override fun has(name: String) = values.containsKey(name)
    }

    private val prompts = CopyOnWriteArrayList<String>()
    private var engineBehaviour: suspend () -> RunResult = { RunResult(true, RESULT, null) }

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
                return engineBehaviour()
            }
        }

    private fun store(): UserMemoryStore {
        var tick = 1_000_000L
        return UserMemoryStore(FakeSecrets()) { tick++ }
    }

    private fun runner(
        queue: TaskQueue,
        taskStore: TaskStore,
        hook: TaskMemoryHook,
    ): TaskRunner =
        TaskRunner(
            RuntimeEnvironment.getApplication(),
            taskStore,
            ChatHistory(File(tmp.root, "meta.properties")),
            templates = TemplateStore(tmp.root),
            taskEngine = engine,
            queue = queue,
            pauseGate = PauseGate(),
            alarmIntent = { ctx, _ -> Intent(ctx, PlainTestApplication::class.java) },
            openIntent = { ctx -> Intent(ctx, PlainTestApplication::class.java) },
        ).also { it.memoryHook = hook }

    private fun task(): AgentTask =
        AgentTask(
            name = "Sabah rutini",
            prompt = "Her sabah kahvaltıda ne içtiğimi söyle ve çay kahve tercihlerimi göz önünde bulundur",
            trigger = Trigger("manual"),
        )

    private fun awaitRuns(
        queue: TaskQueue,
        count: Int,
    ) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val done =
                queue.runs.value.count {
                    it.state == TaskRunState.SUCCEEDED || it.state == TaskRunState.FAILED ||
                        it.state == TaskRunState.CANCELLED
                }
            if (done >= count) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("only ${queue.runs.value.size} runs, states ${queue.runs.value.map { it.state }}")
    }

    private fun awaitTrue(
        what: String,
        check: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("timed out waiting for: $what")
    }

    @Test fun `recall rides in and fourth good run learns`() {
        val memory = store()
        memory.save(MemoryKind.PREFERENCE, "Kahvaltıda çay içer, kahve sevmez", provenance = MemoryProvenance.MODEL)
        val completeCalls = AtomicInteger(0)
        val hook =
            taskMemoryHook(
                MemoryAuto(memory, complete = {
                    completeCalls.incrementAndGet()
                    """[{"kind":"preference","text":"Prefers tea at breakfast"}]"""
                }, silently = { true }),
            ) {}
        val queue = TaskQueue(tmp.root)
        val taskStore = TaskStore(tmp.root)
        val task = task()
        taskStore.upsert(task)
        val runner = runner(queue, taskStore, hook)
        runner.start()

        repeat(3) { i ->
            runner.run(task.id)
            awaitRuns(queue, i + 1)
        }
        assertEquals(0, completeCalls.get())
        runner.run(task.id)
        awaitRuns(queue, 4)

        assertTrue("recall must ride into the task prompt", prompts.first().contains("Kahvaltıda çay içer"))
        awaitTrue("the learned task memory") { memory.all().any { it.source == "task:${task.id}" } }
        assertEquals(1, completeCalls.get())
    }

    @Test fun `failed and cancelled runs never extract`() {
        val memory = store()
        val completeCalls = AtomicInteger(0)
        val hook =
            taskMemoryHook(
                MemoryAuto(memory, complete = {
                    completeCalls.incrementAndGet()
                    """[{"kind":"preference","text":"Prefers tea at breakfast"}]"""
                }, silently = { true }),
            ) {}
        val queue = TaskQueue(tmp.root)
        val taskStore = TaskStore(tmp.root)
        val task = task()
        taskStore.upsert(task)
        val runner = runner(queue, taskStore, hook)
        runner.start()

        engineBehaviour = { RunResult(false, "motor hatası", null) }
        repeat(4) { i ->
            runner.run(task.id)
            awaitRuns(queue, i + 1)
        }
        engineBehaviour = { throw CancellationException("stop") }
        runner.run(task.id)
        awaitRuns(queue, 5)
        Thread.sleep(SETTLE_MS)

        assertEquals(0, completeCalls.get())
        assertTrue(memory.all().isEmpty())
    }

    @Test fun `auto-learn off means no recall or extraction`() {
        val memory = store()
        val seeded =
            memory.save(
                MemoryKind.PREFERENCE,
                "Kahvaltıda çay içer, kahve sevmez",
                provenance = MemoryProvenance.MODEL,
            )
        assertTrue(seeded is MemorySaveResult.Saved)
        val completeCalls = AtomicInteger(0)
        val hook =
            taskMemoryHook(
                MemoryAuto(memory, complete = {
                    completeCalls.incrementAndGet()
                    """[{"kind":"preference","text":"Prefers tea at breakfast"}]"""
                }, autoLearn = { false }, silently = { true }),
            ) {}
        val queue = TaskQueue(tmp.root)
        val taskStore = TaskStore(tmp.root)
        val task = task()
        taskStore.upsert(task)
        val runner = runner(queue, taskStore, hook)
        runner.start()

        repeat(4) { i ->
            runner.run(task.id)
            awaitRuns(queue, i + 1)
        }

        assertTrue(prompts.none { it.contains("Kahvaltıda çay içer") })
        assertFalse(prompts.none { it.contains("Her sabah kahvaltıda") })
        assertEquals(0, completeCalls.get())
        assertEquals(1, memory.all().size)
        assertEquals(0L, memory.all().single().lastRecalledAt)
    }

    private companion object {
        const val WAIT_MS = 15_000L
        const val POLL_MS = 50L
        const val SETTLE_MS = 300L
        const val RESULT = "Kahvaltıda çay tercih ettiğinizi not ettim, sabahları kahve içmiyorsunuz."
    }
}
