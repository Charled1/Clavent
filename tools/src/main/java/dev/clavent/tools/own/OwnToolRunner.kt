package dev.clavent.tools.own

import dev.clavent.mcp.DryRun
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What the sandbox is given: the tool's text and the caller's input. Nothing about the phone. */
data class OwnJob(
    val code: String,
    val check: String,
    val input: JsonObject,
)

/** How a run ended, as the sandbox tells it: an output its own check accepted, or a reason. */
sealed interface OwnEnd {
    data class Done(val output: JsonElement) : OwnEnd

    data class Failed(val why: String) : OwnEnd
}

/** A phone call the code asked for. A write is only noted while the code runs. */
data class OwnAsk(
    val write: Boolean,
    val tool: String,
    val args: JsonObject,
)

/** Answer to a read: text for the code, or null with [why] when it did not happen. */
data class OwnAnswer(
    val text: String?,
    val why: String = "",
)

/** Runs a tool's code where it has no network, no files and no phone: only [ask] leads out. */
interface OwnSandbox {
    suspend fun run(
        job: OwnJob,
        ask: suspend (OwnAsk) -> OwnAnswer,
    ): OwnEnd
}

/** The phone tools behind the policy engine (the live handler). */
interface OwnPhone {
    fun risk(tool: String): Risk?

    suspend fun call(
        tool: String,
        args: JsonObject,
    ): ToolResult
}

/** One trial: the input, and what each reading tool is pretended to answer. */
@Serializable
data class OwnSample(
    val name: String,
    val input: JsonObject,
    val answers: Map<String, String> = emptyMap(),
)

/** What a run gave back. [wrote] names the records really made, also when a later one failed. */
data class OwnOutcome(
    val output: JsonElement?,
    val why: String,
    val ms: Long,
    val wrote: List<String> = emptyList(),
    val unsure: Boolean = false,
) {
    val ok: Boolean get() = output != null
}

private const val MAX_READS = 20
private const val MAX_WRITES = 5
private const val MAX_READ_CHARS = 100_000
private const val MAX_WHY = 300
private const val LIMIT_MS = 60_000L

/**
 * Runs the agent's own tools (ADR-0109). Two rules live here. The permission list decides what is reachable, and a call
 * outside it ends the run. And nothing is written before the tool's own check has accepted the result, so a split that
 * does not add up leaves no record behind.
 */
class OwnToolRunner(
    private val store: OwnToolStore,
    private val sandbox: OwnSandbox,
    private val phone: OwnPhone,
    private val now: () -> Long = System::currentTimeMillis,
    private val limitMs: Long = LIMIT_MS,
) {
    private val turn = Mutex()

    /** Runs the approved version of [tool]'s shelf and keeps how it went. */
    suspend fun run(
        tool: OwnTool,
        input: JsonObject,
    ): OwnOutcome =
        turn.withLock {
            val from = now()
            val desk = Desk(tool) { ask -> read(tool, ask) }
            val end = work(tool, input, desk)
            val outcome =
                when (end) {
                    is OwnEnd.Failed -> OwnOutcome(null, end.why, now() - from)
                    is OwnEnd.Done -> write(tool, desk.writes, end.output, from)
                }
            store.record(tool.id, OwnRun(from, tool.version, outcome.ms, outcome.ok, outcome.why, outcome.wrote))
            outcome
        }

    /** Tries [tool] on [samples]: reads answer from the sample, writes go nowhere, the phone is not touched. */
    suspend fun tryOut(
        tool: OwnTool,
        samples: List<OwnSample>,
    ): List<OwnTry> = trials(tool, samples).map { it.first }

    /** [tryOut] with what each sample gave back, or null where it failed. */
    internal suspend fun trials(
        tool: OwnTool,
        samples: List<OwnSample>,
    ): List<Pair<OwnTry, JsonElement?>> =
        samples.map { sample ->
            val misfit = OwnToolRules.misfit(tool.inputs, sample.input)
            if (misfit != null) return@map OwnTry(sample.name, false, misfit) to null
            val desk =
                Desk(tool) { ask ->
                    sample.answers[ask.tool]?.let { OwnAnswer(it) } ?: OwnAnswer(null, "this sample has no answer for ${ask.tool}")
                }
            when (val end = turn.withLock { work(tool, sample.input, desk) }) {
                is OwnEnd.Done -> OwnTry(sample.name, true) to end.output
                is OwnEnd.Failed -> OwnTry(sample.name, false, end.why) to null
            }
        }

    /**
     * How often [tool]'s check accepted the result of another job, and of how many tries. The model writes the code and
     * the check together, so a check that says yes to everything would let every trial pass.
     */
    internal suspend fun blindSpots(
        tool: OwnTool,
        samples: List<OwnSample>,
        outputs: List<JsonElement>,
    ): Pair<Int, Int> {
        val pairs = samples.indices.mapNotNull { i -> outputs.firstOrNull { it != outputs[i] }?.let { samples[i] to it } }
        val accepted =
            pairs.count { (sample, wrong) ->
                val swapped = tool.copy(code = "async function run() { return ($wrong) }", may = emptyList())
                turn.withLock { work(swapped, sample.input, Desk(swapped) { OwnAnswer(null, "") }) } is OwnEnd.Done
            }
        return accepted to pairs.size
    }

    private suspend fun work(
        tool: OwnTool,
        input: JsonObject,
        desk: Desk,
    ): OwnEnd {
        val end =
            try {
                withTimeout(limitMs) { sandbox.run(OwnJob(tool.code, tool.check, input), desk::answer) }
            } catch (_: TimeoutCancellationException) {
                OwnEnd.Failed("it did not finish in ${limitMs / 1_000} seconds")
            }
        val broke = desk.broke
        return when {
            broke != null -> OwnEnd.Failed(broke)
            end is OwnEnd.Failed -> OwnEnd.Failed(end.why.replace(Regex("\\s+"), " ").trim().take(MAX_WHY).ifEmpty { "it stopped without a reason" })
            else -> end
        }
    }

    private suspend fun read(
        tool: OwnTool,
        ask: OwnAsk,
    ): OwnAnswer {
        val result = call(tool, ask)
        val good = result.effect == Effect.NO_CHANGE
        val text = OwnToolFormats.plain(result.text)
        return if (good) OwnAnswer(text.take(MAX_READ_CHARS)) else OwnAnswer(null, "${ask.tool}: ${text.take(MAX_WHY)}")
    }

    /** The noted records, in order; the first one that fails ends it and is said, with what was already made. */
    private suspend fun write(
        tool: OwnTool,
        writes: List<OwnAsk>,
        output: JsonElement,
        from: Long,
    ): OwnOutcome {
        val wrote = mutableListOf<String>()
        for (ask in writes) {
            val result = call(tool, ask)
            if (result.effect != Effect.CHANGED) {
                val why = "the result was right, but ${ask.tool} did not write it: ${OwnToolFormats.plain(result.text).take(MAX_WHY)}"
                return OwnOutcome(null, why, now() - from, wrote, unsure = result.effect == Effect.UNKNOWN)
            }
            wrote += ask.tool
        }
        return OwnOutcome(output, "", now() - from, wrote)
    }

    private suspend fun call(
        tool: OwnTool,
        ask: OwnAsk,
    ): ToolResult = withContext(Dispatchers.IO + TaskCalls.OwnTool(tool.id, tool.may.toSet())) { phone.call(ask.tool, ask.args) }

    /** The code's only way out: counts, sorts reads from writes, and remembers the first step over the line. */
    private inner class Desk(
        private val tool: OwnTool,
        private val read: suspend (OwnAsk) -> OwnAnswer,
    ) {
        val writes = mutableListOf<OwnAsk>()
        var broke: String? = null
            private set
        private var reads = 0

        suspend fun answer(ask: OwnAsk): OwnAnswer {
            val problem = broke ?: problem(ask)
            if (problem != null) {
                broke = problem
                return OwnAnswer(null, problem)
            }
            if (!ask.write) {
                reads++
                return read(ask)
            }
            writes += ask
            return OwnAnswer("")
        }

        private fun problem(ask: OwnAsk): String? {
            val list = if (ask.write) tool.writes else tool.reads
            val risk = phone.risk(ask.tool)
            return when {
                ask.tool !in list -> "it asked for '${ask.tool}', which is not on its approved list"
                risk == null || risk == Risk.DANGEROUS || (!ask.write && risk != Risk.READ) -> "'${ask.tool}' is not available"
                DryRun.requested(ask.args) -> "a tool cannot ask for a dry run"
                ask.write && writes.size >= MAX_WRITES -> "it wanted more than $MAX_WRITES records"
                !ask.write && reads >= MAX_READS -> "it read more than $MAX_READS times"
                else -> null
            }
        }
    }
}
