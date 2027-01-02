package dev.clavent.engine

import dev.clavent.automation.RunResult
import dev.clavent.brain.BrainDesk
import dev.clavent.brain.BrainEnd
import dev.clavent.brain.BrainJob
import dev.clavent.brain.ModelPlace
import dev.clavent.brain.SentFiles
import dev.clavent.brain.ToolCard
import dev.clavent.brain.ToolShelf
import dev.clavent.chat.DshEventMapper
import dev.clavent.chat.StreamEvent
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.TurnResources
import dev.clavent.policy.TaskCalls
import dev.clavent.trace.TraceRecorder
import dev.clavent.trace.TraceStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** An engine for background work that the user's Stop can reach. */
interface StoppableTaskEngine : DshTaskEngine {
    fun stopAll(reason: String)

    fun stop(
        taskId: String,
        reason: String,
    )
}

/** Background work on Clavent's own brain. It goes on until it is done or the user stops it. */
class BrainTaskEngine(
    private val desk: () -> BrainDesk,
    /** Where a route is served; null without a key for it. */
    private val placeOf: (DshRoute) -> ModelPlace?,
    private val route: () -> DshRoute,
    /** The phone's tools as they are now; empty until they are ready. */
    private val phone: () -> List<PhoneTool>,
    /** The one door every call goes through; it judges the call again by the grant in the context. */
    private val call: suspend (String, JsonObject) -> ToolResult,
    private val system: (Set<String>) -> String,
    private val taskCalls: TaskCalls,
    private val texts: TaskTexts,
    private val onEvent: (String, JsonObject) -> Unit = { _, _ -> },
    private val onStream: (String, List<StreamEvent>) -> Unit = { _, _ -> },
    private val trace: TraceRecorder? = null,
    private val nameOf: (String) -> String = { it },
    private val log: (String) -> Unit = {},
    private val runs: () -> Boolean = { true },
    private val books: AgentBooks? = null,
    private val cool: suspend () -> Unit = {},
    private val prepare: suspend () -> Unit = {},
    private val files: (DshRoute) -> SentFiles = { SentFiles({ null }) },
) : StoppableTaskEngine {
    private val running = ConcurrentHashMap<CompletableDeferred<String>, String>()

    override fun stopAll(reason: String) {
        running.keys.forEach { it.complete(reason) }
    }

    override fun stop(
        taskId: String,
        reason: String,
    ) {
        running.filterValues { it == taskId }.keys.forEach { it.complete(reason) }
    }

    override suspend fun run(
        taskId: String,
        prompt: String,
        allowedTools: Set<String>,
        taskModel: String,
        routeOverride: DshRoute?,
        onProcessStarted: (Long, String) -> Unit,
    ): RunResult {
        val r = routeOverride ?: route()
        if (!runs()) return RunResult(false, texts.trouble(ChatTrouble.NO_BRAIN), null)
        val place = placeOf(r) ?: return RunResult(false, texts.trouble(ChatTrouble.NO_KEY), null)
        val tools = toolsNow() ?: return RunResult(false, texts.trouble(ChatTrouble.NO_TOOLS), null)
        return own(taskId, prompt, allowedTools, r, place, tools, onProcessStarted)
    }

    /** An alarm can wake the app: its tools need a moment then. */
    private suspend fun toolsNow(): List<PhoneTool>? {
        repeat(TOOLS_TRIES) {
            if (phone().isNotEmpty()) {
                prepare()
                return phone()
            }
            delay(TOOLS_WAIT_MS)
        }
        return null
    }

    private suspend fun own(
        taskId: String,
        prompt: String,
        allowed: Set<String>,
        route: DshRoute,
        place: ModelPlace,
        tools: List<PhoneTool>,
        onStarted: (Long, String) -> Unit,
    ): RunResult {
        val session = "auto_${taskId.replace(UNSAFE_ID, "-").take(NAME_MOST)}_${UUID.randomUUID().toString().take(ID_LENGTH)}"
        val traceId = trace?.start("clavent", nameOf(taskId))
        val reading = RunReading(trace, traceId, texts)
        val stopped = CompletableDeferred<String>()
        val grant = TaskCalls.Grant(taskId, allowed)
        val token = taskCalls.register(grant)
        taskCalls.enterTask()
        running[stopped] = taskId
        val blocked = AtomicBoolean()
        var end: RunEnd? = null
        try {
            onStarted(0, session)
            traceId?.let { trace?.step(it, TraceStep(System.currentTimeMillis(), "engine", "clavent", session)) }
            val byName = tools.associateBy { it.name }
            val pace = BrainPace()

            fun tell(raw: JsonObject) {
                onEvent(session, raw)
                val events = DshEventMapper.map(session, raw)
                onStream(session, events)
                events.forEach { s -> reading.take(s)?.let { end = it } }
            }
            val mine =
                TurnWork(session, if (taskId.startsWith(EXAM_TASK)) TurnWork.EXAM else "task", route, prompt, books, has = {
                    it in byName
                }, reads = { byName[it]?.risk == Risk.READ }, emit = ::tell) { c -> call(c.tool, c.arguments) }
            val job =
                BrainJob(
                    place, route.model, system(allowed),
                    ToolShelf(
                        tools.map(::card) + mine.cards,
                        near(tools, allowed) +
                            mine.cards.map {
                                it.name
                            },
                    ),
                    files(route), route.effort, onStep = mine::step, retained = mine::retained, beforeRequest = cool,
                ) { c ->
                    cool()
                    withContext(grant) { mine.did(c) }.also { if (it.effect == Effect.NEEDS_USER.name) blocked.set(true) }
                }
            val notes = mine.before()
            var done: Any? = null
            try {
                done =
                    first(stopped) {
                        desk().work(session, job, if (notes.isEmpty()) prompt else "$prompt\n\n$notes") { e ->
                            BrainEvents.of(mine.checked(e, texts.needsCheck(null))).forEach(::tell)
                            pace.of(e)?.let(::tell)
                        }
                    }
            } finally {
                mine.end(done as? BrainEnd)
            }
            val text =
                when (done) {
                    is String -> listOfNotNull(reading.lastText, done).joinToString("\n")
                    else -> (end ?: RunEnd(false, null, closed = true)).text(reading.lastText, texts)
                }
            return RunResult(
                done is BrainEnd && end?.ok == true && !mine.unproven(),
                if (mine.unproven()) texts.needsCheck(null) else text,
                session,
                notifyCalled = reading.notified,
                approvalRequested = blocked.get(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("brain run failed: ${e.javaClass.simpleName}")
            return RunResult(false, listOfNotNull(reading.lastText, texts.engineClosed()).joinToString("\n"), session)
        } finally {
            running.remove(stopped)
            taskCalls.unregister(token)
            TurnResources.shared.releaseTurn(taskId)
            taskCalls.exitTask()
            if (!reading.traceFinished) traceId?.let { trace?.finish(it, isError = true) }
        }
    }

    /** The work's own end, or the reason the user stopped it with; the work is let go then. */
    private suspend fun first(
        stopped: CompletableDeferred<String>,
        work: suspend () -> BrainEnd,
    ): Any =
        coroutineScope {
            val end = async { work() }
            select<Any> {
                stopped.onAwait { it }
                end.onAwait { it }
            }.also { end.cancel() }
        }

    private fun near(
        tools: List<PhoneTool>,
        allowed: Set<String>,
    ): Set<String> = (if (allowed.size <= NEAR_MOST) allowed else emptySet()) + tools.filter { it.entry || it.name in ALWAYS }.map { it.name }

    companion object {
        private val UNSAFE_ID = Regex("[^A-Za-z0-9-]")
        private const val NAME_MOST = 60
        private const val ID_LENGTH = 8
        private const val NEAR_MOST = 12
        private const val TOOLS_TRIES = 60
        private const val TOOLS_WAIT_MS = 250L

        /** Jobs of the exam are measured on their own page and teach nothing. */
        private const val EXAM_TASK = "exam"
        private val ALWAYS = setOf("notify_user")

        internal fun card(t: PhoneTool) = ToolCard(t.name, t.description, t.inputSchema, write = t.risk != Risk.READ, resource = if (t.group == "screen") "screen" else t.name)
    }
}
