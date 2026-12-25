package dev.clavent.engine

import dev.clavent.automation.LegacyKill
import dev.clavent.chat.StreamEvent
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.policy.Approvals
import dev.clavent.policy.DshApprovals
import dev.clavent.policy.Refusal
import dev.clavent.policy.TaskCalls
import dev.clavent.trace.TraceRecorder
import dev.clavent.trace.TraceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Task 11: one task run on its own dsh process, against a scripted engine over pipes. */
class TaskEngineTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val signals = CopyOnWriteArrayList<Long>()
    private val auditLines = CopyOnWriteArrayList<String>()
    private val taskCalls = TaskCalls()
    private val procs = CopyOnWriteArrayList<FakeProc>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What an approval center in full mode would do: yes to everything. Must never be reached by a task. */
    private class FullModeApprovals : Approvals {
        val asked = CopyOnWriteArrayList<String>()

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            asked += tool
            return true
        }
    }

    private val center = FullModeApprovals()

    /** A task process: the scripted engine on pipes; exits when the script says so or when it is killed. */
    private class FakeProc(override val pid: Long) : TaskEngine.TaskProcess {
        val engine = FakeEngine()

        @Volatile var alive = true

        @Volatile var destroyed = false

        /**
         * Every engine write goes through one thread that lives as long as the process: a PipedInputStream reports
         * "write end dead" once the last thread that wrote to it has ended.
         */
        private val outbox = LinkedBlockingQueue<String>()
        private val writer =
            Thread {
                while (alive) outbox.poll(20, TimeUnit.MILLISECONDS)?.let { runCatching { engine.send(it) } }
            }.apply {
                isDaemon = true
                start()
            }

        fun send(json: String) = outbox.put(json)

        override val stdin get() = engine.clientOutput
        override val stdout get() = engine.clientInput

        override fun isAlive() = alive

        override fun waitFor(ms: Long): Boolean {
            val end = System.currentTimeMillis() + ms
            while (alive && System.currentTimeMillis() < end) Thread.sleep(5)
            return !alive
        }

        override fun destroyForcibly() {
            destroyed = true
            exit()
        }

        fun exit() {
            val end = System.currentTimeMillis() + 1_000
            while (outbox.isNotEmpty() && System.currentTimeMillis() < end) Thread.sleep(5)
            alive = false
            engine.close()
        }
    }

    /** Answers every request; on session/prompt runs [onPrompt] (on its own thread) with the session id. */
    private class Script(
        val proc: FakeProc,
        val onPrompt: Script.(String) -> Unit,
    ) : Thread() {
        val requests = CopyOnWriteArrayList<JsonObject>()
        val replies = LinkedBlockingQueue<JsonObject>()

        init {
            isDaemon = true
        }

        fun send(json: String) = proc.send(json)

        fun event(
            sid: String,
            type: String,
            data: String,
        ) = send("""{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"$sid","event":{"type":"$type","data":$data}}}""")

        fun assistant(
            sid: String,
            text: String,
        ) = event(sid, "assistant/message", """{"message":{"role":"assistant","content":[{"type":"text","text":"$text"}]}}""")

        fun assistantWithUsage(
            sid: String,
            text: String,
            usage: String,
        ) = event(
            sid,
            "assistant/message",
            """{"message":{"role":"assistant","content":[{"type":"text","text":"$text"}]},"usage":$usage}""",
        )

        fun endTurn(sid: String) = event(sid, "turn/end", """{"reason":{"kind":"stop"}}""")

        override fun run() {
            while (proc.alive) {
                val f = runCatching { proc.engine.readFrame() }.getOrNull() ?: continue
                val method = f["method"]?.jsonPrimitive?.content
                if (method == null) {
                    replies.put(f)
                    continue
                }
                requests += f
                val id = f["id"]
                when (method) {
                    "session/prompt" -> {
                        send("""{"jsonrpc":"2.0","id":$id,"result":{"messageId":"m1"}}""")
                        val sid = f["params"]!!.jsonObject["sessionId"]!!.jsonPrimitive.content
                        Thread { onPrompt(sid) }.apply { isDaemon = true }.start()
                    }
                    "shutdown" -> {
                        send("""{"jsonrpc":"2.0","id":$id,"result":{}}""")
                        proc.exit()
                    }
                    else -> send("""{"jsonrpc":"2.0","id":$id,"result":{}}""")
                }
            }
        }
    }

    @After fun tearDown() {
        procs.forEach { it.exit() }
        scope.cancel()
    }

    private fun engine(
        script: (FakeProc) -> Script,
        pid: Long = 4242,
        descendants: (Long) -> List<Long> = { emptyList() },
        alive: (Long) -> Boolean = { false },
        processSnapshot: () -> Result<Map<Long, Long>> = { Result.success(emptyMap()) },
        taskRoute: ((String) -> DshRoute)? = null,
        onEvent: (String, JsonObject) -> Unit = { _, _ -> },
        trace: TraceRecorder? = null,
        onStream: (String, List<StreamEvent>) -> Unit = { _, _ -> },
    ): TaskEngine =
        TaskEngine(
            launcher = { _ ->
                val p = FakeProc(pid)
                procs += p
                script(p).start()
                p
            },
            approvalsFor = { allowed ->
                DshApprovals(
                    approvals = center,
                    audit = { auditLines += it },
                    taskAllow = { allowed },
                    strings = { res, arg -> "title:$res:${arg ?: ""}" },
                    dshHome = "$files/dsh-home",
                    engineRoot = "$files/engine",
                    taskOnly = true,
                )::answer
            },
            taskCalls = taskCalls,
            cwd = "$files/home",
            texts =
                object : TaskEngine.Texts {
                    override fun timedOut(seconds: Long) = "timed out after $seconds s"

                    override fun engineClosed() = "engine closed"

                    override fun noAnswer() = "no answer"

                    override fun needsCheck(unconfirmed: String?) = listOfNotNull("check action", unconfirmed).joinToString(": ")

                    override fun notificationFailed() = "check notification"
                },
            descendants = descendants,
            signal = { signals += it },
            alive = alive,
            processSnapshot = processSnapshot,
            taskRoute = taskRoute,
            onEvent = onEvent,
            trace = trace,
            onStream = onStream,
            nameOf = { "Adı $it" },
            windowScope = scope,
        )

    private var lastScript: Script? = null

    private fun simple(vararg texts: String): (FakeProc) -> Script =
        { p ->
            Script(p) { sid ->
                event(sid, "turn/start", """{"turn":1}""")
                texts.forEach { assistant(sid, it) }
                endTurn(sid)
            }.also { lastScript = it }
        }

    @Test fun taskSessionIdHasAutoPrefix() =
        runBlocking {
            val r = withTimeout(10_000) { engine(simple("done")).run("t1", "do it", emptySet(), 5_000) }
            val prompt = lastScript!!.requests.first { it["method"]!!.jsonPrimitive.content == "session/prompt" }
            val sid = prompt["params"]!!.jsonObject["sessionId"]!!.jsonPrimitive.content
            assertTrue(sid, Regex("^auto_t1_[0-9a-f-]{36}$").matches(sid))
            assertEquals(sid, r.sessionId)
            assertTrue(r.ok)
            // The preset is always workspace-write, never danger-full-access.
            val presets =
                lastScript!!.requests.filter { it["method"]!!.jsonPrimitive.content == "android/session/permission" }
                    .map { it["params"]!!.jsonObject["preset"]!!.jsonPrimitive.content }
            assertEquals(listOf("workspace-write"), presets)
            // Finished: shutdown was sent, the process exited by itself and nothing was killed.
            assertTrue(lastScript!!.requests.any { it["method"]!!.jsonPrimitive.content == "shutdown" })
            assertTrue(signals.isEmpty())
            assertFalse(procs.single().destroyed)
            // The per-run phone-mcp token is gone once the run ends.
            assertEquals(0, taskCalls.activeGrants())
        }

    @Test fun aTaskSeesOnlyTheAskedToolsItsRuleApproved() =
        runBlocking {
            fun mode() = lastScript!!.requests.last { it["method"]!!.jsonPrimitive.content == "android/session/mode" }["params"]!!.jsonObject["mode"]!!.jsonObject

            fun list(name: String) = mode()[name]!!.jsonArray.map { it.jsonPrimitive.content }
            withTimeout(10_000) { engine(simple("done")).run("t1", "do it", setOf("file_read", "bash"), 5_000) }
            assertEquals(listOf("read", "read_image", "glob", "grep", "write", "edit"), list("hide"))
            assertEquals(listOf("file_read"), list("load"))
            assertTrue(mode()["prompt"]!!.jsonPrimitive.content, "file_read" in mode()["prompt"]!!.jsonPrimitive.content)
            withTimeout(10_000) { engine(simple("done")).run("t2", "do it", (1..30).map { "tool_$it" }.toSet(), 5_000) }
            assertEquals("a long list is loaded as it is needed", emptyList<String>(), list("load"))
        }

    @Test fun taskModelSelectsRouteAndRawEventsReachHistory() =
        runBlocking {
            var selectedModel: String? = null
            val events = CopyOnWriteArrayList<JsonObject>()
            val e =
                engine(
                    simple("done"),
                    taskRoute = {
                        selectedModel = it
                        DshRoute("test", "cheap")
                    },
                    onEvent = { _, event -> events += event },
                )
            val r = withTimeout(10_000) { e.run("t-route", "do it", emptySet(), 5_000, taskModel = "haiku") }
            assertTrue(r.ok)
            assertEquals("haiku", selectedModel)
            assertEquals(
                "test",
                lastScript!!.requests.first {
                    it["method"]!!.jsonPrimitive.content == "initialize"
                }["params"]!!.jsonObject["provider"]!!.jsonPrimitive.content,
            )
            assertTrue(events.any { it["type"]!!.jsonPrimitive.content == "assistant/message" })
        }

    @Test fun taskRunIsRecordedInTheTraceStore() =
        runBlocking {
            val dir = Files.createTempDirectory("task-trace").toFile()
            try {
                val traces = TraceRecorder(TraceStore(dir))
                val withUsage: (FakeProc) -> Script = { p ->
                    Script(p) { sid ->
                        event(sid, "turn/start", """{"turn":1}""")
                        assistantWithUsage(sid, "done", """{"inputTokens":900,"cacheReadTokens":100,"outputTokens":10}""")
                        endTurn(sid)
                    }.also { lastScript = it }
                }
                val spent = CopyOnWriteArrayList<Long>()
                val count = { _: String, events: List<StreamEvent> -> events.filterIsInstance<StreamEvent.Done>().forEach { spent += it.tokens } }
                val r = withTimeout(10_000) { engine(withUsage, trace = traces, onStream = count).run("t-trace", "do it", emptySet(), 5_000) }
                assertTrue(r.ok)
                val trace = traces.runs.value.single()
                assertTrue(trace.endedAt != null)
                assertEquals(1010L, trace.tokens)
                assertEquals("counted once, for the record and for whoever pays", listOf(1010L), spent)
                assertEquals("Adı t-trace", trace.title)
                assertEquals("dsh", trace.engine)
                assertTrue(trace.steps.any { it.kind == "engine" })
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test fun resultTextFromLastAssistantMessage() =
        runBlocking {
            val script: (FakeProc) -> Script = { p ->
                Script(p) { sid ->
                    event(sid, "turn/start", """{"turn":1}""")
                    assistant(sid, "first step")
                    // A subagent's reply is not the task's answer.
                    assistant("$sid/child-1", "subagent text")
                    assistant(sid, "final answer")
                    assistant("$sid/child-1", "late subagent text")
                    endTurn(sid)
                }.also { lastScript = it }
            }
            val r = withTimeout(10_000) { engine(script).run("t2", "do it", emptySet(), 5_000) }
            assertTrue(r.ok)
            assertEquals("final answer", r.text)
        }

    @Test fun timeoutKillsTaskTree() =
        runBlocking {
            // The engine accepts the prompt and never ends the turn.
            val hang: (
                FakeProc,
            ) -> Script = { p -> Script(p) { sid -> event(sid, "turn/start", """{"turn":1}""") }.also { lastScript = it } }
            val t0 = System.currentTimeMillis()
            val r =
                withTimeout(10_000) {
                    engine(hang, pid = 4242, descendants = { if (it == 4242L) listOf(4243L, 4244L) else emptyList() })
                        .run("t3", "do it", emptySet(), 300)
                }
            assertTrue(System.currentTimeMillis() - t0 < 5_000)
            assertFalse(r.ok)
            assertTrue(r.text, r.text.contains("timed out"))
            // Deepest first, the engine itself last; then the process handle is destroyed.
            assertEquals(listOf(4244L, 4243L, 4242L), signals.toList())
            assertTrue(procs.single().destroyed)
            assertEquals(0, taskCalls.activeGrants())
        }

    /** D.14: the user's Stop ends a running task (before, only queued runs could be cancelled). */
    @Test fun userStopEndsARunningTask() =
        runBlocking {
            val hang: (
                FakeProc,
            ) -> Script = { p -> Script(p) { sid -> event(sid, "turn/start", """{"turn":1}""") }.also { lastScript = it } }
            val e = engine(hang)
            val r = async(Dispatchers.Default) { e.run("t9", "do it", emptySet(), 60_000) }
            withTimeout(5_000) {
                while (lastScript?.requests?.any { it["method"]?.jsonPrimitive?.content == "session/prompt" } != true) {
                    delay(10)
                }
            }
            e.stop("another", "not meant")
            assertFalse(r.isCompleted)
            e.stop("t9", "stopped by user")
            val res = withTimeout(5_000) { r.await() }
            assertFalse(res.ok)
            assertTrue(res.text, res.text.contains("stopped by user"))
            assertEquals(0, taskCalls.activeGrants())
        }

    /** The chat engine (`:engine`, one pid) as EngineConnection drives it: stop() kills that pid only. */
    private class ChatEngine(val pid: Long, val kill: (Long) -> Unit) : DshEngine {
        override suspend fun client(): DshClient = error("not used")

        override fun stop() = kill(pid)

        override val current: DshClient? = null
        override val alive: StateFlow<Boolean> = MutableStateFlow(true)
        override val updates: SharedFlow<EngineUpdate> = MutableSharedFlow()
    }

    @Test fun stoppingChatDoesNotKillTask() =
        runBlocking {
            val chatKills = CopyOnWriteArrayList<Long>()
            val chat = ChatEngine(pid = 1111, kill = { chatKills += it })
            val prompted = CountDownLatch(1)
            val release = CountDownLatch(1)
            val script: (FakeProc) -> Script = { p ->
                Script(p) { sid ->
                    event(sid, "turn/start", """{"turn":1}""")
                    prompted.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    assistant(sid, "task survived")
                    endTurn(sid)
                }.also { lastScript = it }
            }
            val run = scope.async { engine(script, pid = 2222).run("t4", "do it", emptySet(), 5_000) }
            assertTrue(prompted.await(5, TimeUnit.SECONDS))
            // Any live task suspends full approval for phone-mcp bearer calls, but not the chat engine's private stdin asks.
            assertTrue(taskCalls.taskRunning)
            assertEquals(
                TaskCalls.Verdict.ASK,
                taskCalls.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
            )
            assertEquals(
                TaskCalls.Verdict.APPROVE,
                taskCalls.verdict("dsh_bash", autoActive = false, fullActive = true, grant = null, phoneMcp = false),
            )
            // The user stops the chat while the task is mid-turn.
            chat.stop()
            assertEquals(listOf(1111L), chatKills.toList())
            val task = procs.single()
            assertTrue(task.alive)
            assertFalse(task.destroyed)
            assertTrue(signals.isEmpty())
            release.countDown()
            val r = withTimeout(10_000) { run.await() }
            assertTrue(r.ok)
            assertEquals("task survived", r.text)
            assertTrue(signals.isEmpty())
        }

    @Test fun dshTaskWindowStaysOpenUntilSurvivorsDieButTokenIsRevoked() =
        runBlocking {
            val survivorAlive = AtomicBoolean(true)
            val e =
                engine(
                    simple("done"),
                    pid = 4242,
                    descendants = { if (it == 4242L) listOf(4243L) else emptyList() },
                    alive = { it == 4243L && survivorAlive.get() },
                    processSnapshot = {
                        if (survivorAlive.get()) Result.success(mapOf(4243L to 1L)) else Result.success(emptyMap())
                    },
                )
            val r = withTimeout(10_000) { e.run("t4b", "do it", emptySet(), 5_000) }
            assertTrue(r.ok)
            // The run is over: its bearer is revoked immediately. The full-mode window remains off while the
            // same-uid child is alive, because that child may still hold a copy of the chat's main token.
            assertTrue(taskCalls.taskRunning)
            assertEquals(0, taskCalls.activeGrants())
            assertEquals(
                TaskCalls.Verdict.ASK,
                taskCalls.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
            )
            survivorAlive.set(false)
            withTimeout(5_000) { while (taskCalls.taskRunning) delay(10) }
            assertEquals(
                TaskCalls.Verdict.APPROVE,
                taskCalls.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
            )
        }

    @Test fun unreadableProcessTreeKeepsTheWindowOpenButRevokesTheToken() =
        runBlocking {
            val e =
                engine(
                    simple("done"),
                    pid = 4242,
                    descendants = { error("no /proc") },
                    processSnapshot = { Result.failure(error("no /proc")) },
                )
            val r = withTimeout(10_000) { e.run("t4c", "do it", emptySet(), 5_000) }
            assertTrue(r.ok)
            assertTrue(taskCalls.taskRunning)
            assertEquals(0, taskCalls.activeGrants())
        }

    @Test fun taskToolOffTheAllowListIsRejectedWithoutAsking() =
        runBlocking {
            val outcomes = LinkedBlockingQueue<String>()
            val script: (FakeProc) -> Script = { p ->
                Script(p) { sid ->
                    event(sid, "turn/start", """{"turn":1}""")
                    // Off the list: a file write. On the list: a plain shell command. Hardline: blocked even when listed.
                    send(
                        """{"jsonrpc":"2.0","id":901,"method":"approval/request",""" +
                            """"params":{"sessionId":"$sid","toolName":"write","callId":"c1","input":{"path":"$files/home/x.txt"}}}""",
                    )
                    send(
                        """{"jsonrpc":"2.0","id":902,"method":"approval/request",""" +
                            """"params":{"sessionId":"$sid","toolName":"bash","callId":"c2","input":{"command":"ls"}}}""",
                    )
                    send(
                        """{"jsonrpc":"2.0","id":903,"method":"approval/request",""" +
                            """"params":{"sessionId":"$sid","toolName":"bash","callId":"c3",""" +
                            """"input":{"command":"cat $files/dsh-home/android/app-layer.patch.yml"}}}""",
                    )
                    // A session id without the auto_ prefix is still a task call on this peer.
                    send(
                        """{"jsonrpc":"2.0","id":904,"method":"approval/request",""" +
                            """"params":{"sessionId":"chat-1","toolName":"write","callId":"c4","input":{"path":"$files/home/y.txt"}}}""",
                    )
                    repeat(4) {
                        val reply = replies.poll(5, TimeUnit.SECONDS) ?: return@repeat
                        outcomes.put("${reply["id"]}=${reply["result"]!!.jsonObject["outcome"]!!.jsonPrimitive.content}")
                    }
                    assistant(sid, "ok")
                    endTurn(sid)
                }.also { lastScript = it }
            }
            val r = withTimeout(10_000) { engine(script).run("t5", "do it", setOf("bash"), 5_000) }
            assertTrue(r.ok)
            assertTrue(r.approvalRequested)
            val got = generateSequence { outcomes.poll() }.toSet()
            assertEquals(setOf("901=rejected", "902=allowed-once", "903=rejected", "904=rejected"), got)
            // The approval center (full mode would say yes) was never consulted: no card, no auto-approve.
            assertTrue(center.asked.toString(), center.asked.isEmpty())
            // Every decision is audited.
            assertEquals(4, auditLines.size)
            assertTrue(auditLines.any { it.contains("tool=write DENY via=task allow-list") })
            assertTrue(auditLines.any { it.contains("tool=bash ALLOW via=task allow-list") })
            assertTrue(auditLines.any { it.contains("tool=bash DENY via=hardline") })
        }

    @Test fun anyTaskWindowSuspendsFullModeAndOverlappingRunsAreCounted() {
        val v = TaskCalls()
        // A chat call in full mode: approved without asking (unchanged).
        assertEquals(
            TaskCalls.Verdict.APPROVE,
            v.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
        )
        v.enterTask()
        v.enterTask()
        // While any task runs, full mode does not approve phone-mcp calls.
        assertEquals(TaskCalls.Verdict.ASK, v.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true))
        assertEquals(TaskCalls.Verdict.ASK, v.verdict("screen_tap", autoActive = false, fullActive = true, grant = null, phoneMcp = true))
        // The chat engine's private stdin channel is not a bearer call and keeps full mode.
        assertEquals(
            TaskCalls.Verdict.APPROVE,
            v.verdict("dsh_bash", autoActive = false, fullActive = true, grant = null, phoneMcp = false),
        )
        // Autonomous/safe-auto cannot approve an ungrants phone-mcp call while any task window is open.
        assertEquals(TaskCalls.Verdict.ASK, v.verdict("contacts_read", autoActive = true, fullActive = true, grant = null, phoneMcp = true))
        assertEquals(TaskCalls.Verdict.ASK, v.verdict("android_shell", autoActive = true, fullActive = true, grant = null, phoneMcp = true))
        v.exitTask()
        assertTrue("one overlapping run is still live", v.taskRunning)
        assertEquals(TaskCalls.Verdict.ASK, v.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true))
        v.exitTask()
        assertFalse(v.taskRunning)
        assertEquals(
            TaskCalls.Verdict.APPROVE,
            v.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
        )
        // An exception inside a simple window still closes it.
        runCatching { v.task { error("boom") } }
        assertFalse(v.taskRunning)
        // A dsh task's phone-mcp call (per-run token): its allow-list only, never asked, never full mode.
        val grant = TaskCalls.Grant("t6", setOf("mcp__phone__notif_read"))
        assertEquals(TaskCalls.Verdict.DENY, v.verdict("notif_reply", autoActive = true, fullActive = true, grant = grant))
        assertEquals(TaskCalls.Verdict.APPROVE, v.verdict("notif_read", autoActive = false, fullActive = false, grant = grant))
    }

    // ── fix round 1 ──

    @Test fun leftoverChildrenAreKilledOnceTheEngineHasExited() =
        runBlocking {
            val alive = ConcurrentHashMap.newKeySet<Long>().apply { addAll(listOf(4243L, 4244L)) }
            val e =
                TaskEngine(
                    launcher = { _ ->
                        val p = FakeProc(4242)
                        procs += p
                        simple("done")(p).start()
                        p
                    },
                    approvalsFor = { _ ->
                        { _ ->
                            ApprovalAnswer.refused(Refusal.USER_DENIED)
                        }
                    },
                    taskCalls = taskCalls,
                    cwd = "$files/home",
                    texts =
                        object : TaskEngine.Texts {
                            override fun timedOut(seconds: Long) = "t"

                            override fun engineClosed() = "c"

                            override fun noAnswer() = "n"

                            override fun needsCheck(unconfirmed: String?) = listOfNotNull("check action", unconfirmed).joinToString(": ")

                            override fun notificationFailed() = "check notification"
                        },
                    descendants = { if (it == 4242L) listOf(4243L, 4244L) else emptyList() },
                    signal = { signals += it },
                    // 4243 already gone by itself
                    alive = { it in alive && it == 4244L },
                    processSnapshot = { Result.success(emptyMap()) },
                    windowScope = scope,
                )
            val r = withTimeout(10_000) { e.run("t7", "do it", emptySet(), 5_000) }
            assertTrue(r.ok)
            // The engine exited after shutdown (not killed); only its surviving child is.
            assertFalse(procs.single().destroyed)
            assertEquals(listOf(4244L), signals.toList())
        }

    @Test fun legacyTimeoutTargetsTheWrapperTreeEvenWithoutAPidFile() {
        val tree = mapOf(500L to listOf(501L, 502L), 501L to listOf(503L))
        val desc: (Long) -> List<Long> = { root ->
            val out = mutableListOf<Long>()
            val q = ArrayDeque(tree[root].orEmpty())
            while (q.isNotEmpty()) {
                val c = q.removeFirst()
                out += c
                q.addAll(tree[c].orEmpty())
            }
            out
        }
        // Pid file never written: the wrapper's tree (snapshotted before the kill) is still the target.
        assertEquals(listOf(503L, 502L, 501L, 500L), LegacyKill.targets(null, 500L, desc))
        // With the engine pid: its tree first, then the wrapper's, no duplicates.
        assertEquals(listOf(503L, 501L, 502L, 500L), LegacyKill.targets(501L, 500L, desc))
    }

    @Test fun legacyWindowStaysOpenUntilTheEngineIsConfirmedDead() =
        runBlocking {
            val v = taskCalls
            val zombie = AtomicBoolean(true)
            val killed = CopyOnWriteArrayList<Long>()
            // The engine ignores the kill for a while (or is unkillable): killAndConfirm reports it as a survivor.
            val left =
                LegacyKill.killAndConfirm(
                    listOf(503L, 500L),
                    signal = { killed += it },
                    alive = { it == 503L && zombie.get() },
                    waitMs = 100,
                )
            assertEquals(listOf(503L, 500L), killed.toList())
            assertEquals(listOf(503L), left)
            v.enterTask()
            val logs = CopyOnWriteArrayList<String>()
            v.exitTaskWhenGone(left, alive = { zombie.get() }, scope = scope, pollMs = 20, log = { logs += it })
            // Still alive: full mode stays off for phone-mcp approvals.
            Thread.sleep(150)
            assertTrue(v.taskRunning)
            assertEquals(
                TaskCalls.Verdict.ASK,
                v.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
            )
            assertEquals(1, logs.size)
            assertFalse(logs.single().contains("Bearer"))
            // Gone: the window closes.
            zombie.set(false)
            withTimeout(5_000) { while (v.taskRunning) delay(10) }
            assertEquals(
                TaskCalls.Verdict.APPROVE,
                v.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
            )
            // Nothing alive at all: the window closes at once; an unreadable pid counts as alive.
            v.enterTask()
            v.exitTaskWhenGone(listOf(1L), alive = { false }, scope = scope)
            assertFalse(v.taskRunning)
            v.enterTask()
            v.exitTaskWhenGone(listOf(1L), alive = { error("no /proc") }, scope = scope, pollMs = 20)
            assertTrue(v.taskRunning)
        }

    /** Hardline fails closed until the own package is set (rename prep); this suite must not depend on test order. */
    @org.junit.Before fun setOwnPackage() {
        dev.clavent.policy.Hardline.ownPackage = "dev.clavent"
    }

    private fun action(
        name: String,
        result: String?,
        failed: Boolean = false,
    ): (FakeProc) -> Script =
        { p ->
            Script(p) { sid ->
                event(sid, "tool/call", """{"callId":"a","name":"mcp__phone__$name"}""")
                if (result != null) {
                    event(sid, "tool/result", """{"message":{"toolCallId":"a","content":"$result","isError":$failed}}""")
                }
                assistant(sid, "all done")
                endTurn(sid)
            }
        }

    @Test fun uncertainAndMissingResultsOverrideOptimisticAnswers() =
        runBlocking {
            for (footer in listOf("effect: UNKNOWN, verification: CONTRADICTED", "effect: CHANGED, verification: UNVERIFIED", "effect: FAILED", null)) {
                val result = engine(action("write", footer)).run("job", "check", setOf("write"), 5_000)
                assertFalse(result.ok)
                assertTrue(result.needsAttention)
                assertEquals("check action", result.text)
            }
            val verified = engine(action("write", "effect: CHANGED, verification: VERIFIED")).run("job", "check", setOf("write"), 5_000)
            assertTrue(verified.ok)
            assertEquals("all done", verified.text)
        }

    @Test fun aScheduledTaskThatCheckedItsOwnResultSucceeds() =
        runBlocking {
            fun checked(answer: String): (FakeProc) -> Script =
                { p ->
                    Script(p) { sid ->
                        event(sid, "tool/call", """{"callId":"a","name":"mcp__phone__write"}""")
                        event(sid, "tool/result", """{"message":{"toolCallId":"a","content":"effect: CHANGED, verification: UNVERIFIED"}}""")
                        event(sid, "tool/call", """{"callId":"d","name":"task_done"}""")
                        event(sid, "tool/result", """{"message":{"toolCallId":"d","content":"Task closed.\n\nself-check: $answer"}}""")
                        assistant(sid, "all done")
                        endTurn(sid)
                    }
                }
            val ok = engine(checked("confirmed")).run("job", "check", setOf("write"), 5_000)
            assertTrue(ok.ok)
            assertEquals("all done", ok.text)
            val open = engine(checked("unconfirmed: the file")).run("job", "check", setOf("write"), 5_000)
            assertFalse(open.ok)
            assertEquals("check action: the file", open.text)
        }

    @Test fun unsuccessfulOrMissingNotificationResultDoesNotSuppressFallback() =
        runBlocking {
            for (footer in listOf("effect: FAILED", "effect: NEEDS_USER", null)) {
                val result = engine(action("notify_user", footer, true)).run("job", "check", setOf("notify_user"), 5_000)
                assertFalse(result.notifyCalled)
                assertFalse(result.ok)
                assertEquals("check notification", result.text)
            }
        }

    @Test fun notificationToolSignalIsLocalToTheRun() =
        runBlocking {
            val script: (FakeProc) -> Script = { p ->
                Script(p) { sid ->
                    event(sid, "tool/call", """{"callId":"n","name":"mcp__phone__notify_user"}""")
                    event(sid, "tool/result", """{"message":{"toolCallId":"n","content":"effect: CHANGED"}}""")
                    assistant(sid, "ok")
                    endTurn(sid)
                }
            }
            val notified = engine(script).run("job", "check", setOf("notify_user"), 5_000)
            assertTrue(notified.notifyCalled)
            assertFalse(engine(simple("notify_user")).run("job", "check", emptySet(), 5_000).needsAttention)
        }
}
