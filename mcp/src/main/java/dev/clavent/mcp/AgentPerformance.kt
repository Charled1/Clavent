package dev.clavent.mcp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How a piece of work ended, judged by the engine from the evidence in its log (plugin-guard/performance.js). */
@Serializable
enum class WorkOutcome {
    /** It ended and nothing in it is open. */
    @SerialName("ok")
    OK,

    /** It was called done, but an action was never proven or a failed step never made good. */
    @SerialName("doubt")
    DOUBT,

    /** It ended without being done. */
    @SerialName("failed")
    FAILED,

    /** The user stopped it, said no or still has to answer: neither a success nor a failure. */
    @SerialName("user")
    USER,
}

/** One piece of the agent's work: a conversation turn with tools, or a scheduled run. Times are null when cut off. */
data class AgentWork(
    val id: String,
    val at: Long,
    val task: Boolean,
    val provider: String,
    val model: String,
    val outcome: WorkOutcome,
    /** Why it was not finished: gave_up, unfinished, loop, limit, error or cut. */
    val why: String? = null,
    val ms: Long? = null,
    val thinkMs: Long = 0,
    val toolMs: Long = 0,
    val userMs: Long = 0,
    val calls: Int = 0,
    val failed: Int = 0,
    val repeated: Int = 0,
    val tokens: Long? = null,
    /** Requests to the model; 0 when unknown. */
    val steps: Int = 0,
    /** Of [tokens]: what the model wrote, and what it read from its cache. */
    val outTokens: Long = 0,
    val cachedTokens: Long = 0,
)

/**
 * The app's view of the record the engines append to in [dir] (`dsh-home/android`, ADR-0084). Only the engines write
 * it: one line when a piece of work starts and one with the same id when it ends. It holds times, counts and the model,
 * no content.
 */
class AgentPerformanceStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Tokens(
        @SerialName("in") val input: Long = 0,
        val cached: Long = 0,
        val out: Long = 0,
    )

    @Serializable
    private data class Line(
        val v: Int,
        val id: String,
        val at: Long,
        val run: String = "",
        val specialist: String = "",
        val costUsd: Double? = null,
        val area: String = "",
        val provider: String = "",
        val model: String = "",
        val outcome: WorkOutcome? = null,
        val why: String? = null,
        val ms: Long = 0,
        val think: Long = 0,
        val tools: Long = 0,
        val user: Long = 0,
        val calls: Int = 0,
        val failed: Int = 0,
        val repeated: Int = 0,
        val steps: Int = 0,
        val resumed: Boolean = false,
        val tokens: Tokens? = null,
    ) {
        val session get() = id.substringBeforeLast('-')
        val turn get() = id.substringAfterLast('-').toIntOrNull() ?: 0
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Everything on record, oldest first. Reads files: not for the main thread. */
    fun work(): List<AgentWork> {
        val lines = listOf(OLDER, CURRENT).flatMap(::read).filterNot { it.run == EXAM || it.run == "specialist" }
        val ended = lines.filter { it.outcome != null }.associateBy { it.id }
        val cut =
            lines
                .filter { it.outcome == null && it.id !in ended }
                .distinctBy { it.id }
                .filter { start ->
                    val later = lines.filter { it.session == start.session && it.turn > start.turn }
                    val takenUp = later.filter { it.outcome != null }.minByOrNull { it.turn }?.resumed == true
                    !takenUp && (later.isNotEmpty() || now() - start.at > STILL_RUNNING_MS)
                }
        return (ended.values.map(::finished) + cut.map(::cutOff)).sortedBy { it.at }
    }

    data class Specialist(val id: String, val area: String, val verified: Int, val observations: Int, val lastAt: Long, val costUsd: Double?) {
        val limited get() = observations < 5
    }

    fun specialists(): List<Specialist> =
        listOf(OLDER, CURRENT).flatMap(::read)
            .filter { it.run == "specialist" && it.specialist.isNotBlank() && it.outcome != null && it.outcome != WorkOutcome.USER }
            .distinctBy { it.id }
            .groupBy { it.specialist to it.area }
            .map { (key, rows) ->
                val costs = rows.mapNotNull { it.costUsd?.takeIf { value -> value.isFinite() && value >= 0 } }
                val total = costs.sum().takeIf { it.isFinite() && costs.size == rows.size }
                Specialist(key.first, key.second, rows.count { it.outcome == WorkOutcome.OK }, rows.size, rows.maxOf { it.at }, total)
            }
            .sortedByDescending { it.observations }

    private fun read(name: String): List<Line> =
        runCatching { File(dir, name).readLines() }.getOrDefault(emptyList()).mapNotNull { text ->
            runCatching { json.decodeFromString<Line>(text) }.getOrNull()?.takeIf { it.v == VERSION }
        }

    private fun finished(line: Line) =
        cutOff(line).copy(
            outcome = line.outcome ?: WorkOutcome.FAILED,
            why = line.why,
            ms = line.ms,
            thinkMs = line.think,
            toolMs = line.tools,
            userMs = line.user,
            calls = line.calls,
            failed = line.failed,
            repeated = line.repeated,
            tokens = line.tokens?.let { it.input + it.cached + it.out },
            steps = line.steps,
            outTokens = line.tokens?.out ?: 0,
            cachedTokens = line.tokens?.cached ?: 0,
        )

    private fun cutOff(line: Line) = AgentWork(line.id, line.at, line.run == "task", line.provider, line.model, WorkOutcome.FAILED, why = "cut")

    private companion object {
        const val VERSION = 1
        const val CURRENT = "performance.jsonl"
        const val OLDER = "performance.old.jsonl"

        /** Jobs of the exam (ADR-0115) are no work the user asked for and have their own page. */
        const val EXAM = "exam"

        /** Longer than any run lasts: a start this old without an end was killed with its engine. */
        const val STILL_RUNNING_MS = 6 * 60 * 60 * 1000L
    }
}

/** Who took the time, in percent. [app] is what the app and the engine themselves needed. */
data class TimeSplit(
    val think: Int,
    val tools: Int,
    val user: Int,
    val app: Int,
)

/** Where the thinking time goes: [perWork] requests to the model in a typical job, each taking [ms] and writing [written] tokens. */
data class ModelTurns(
    val perWork: Int,
    val ms: Long,
    val written: Long,
    /** Of what the model read, the part that came from its cache. */
    val cachedPercent: Int?,
)

data class ModelRow(
    val provider: String,
    val model: String,
    val total: Int,
    val okPercent: Int,
    val medianMs: Long?,
    /** The same work counted: finished, doubtful, failed. */
    val ok: Int = 0,
    val doubt: Int = 0,
    val failed: Int = 0,
)

/** This week against the four weeks before it, with the same models on both sides. */
sealed interface AgentTrend {
    data object TooLittle : AgentTrend

    /** No difference that could not be chance. */
    data object Same : AgentTrend

    /** So many more (or fewer) of 100 pieces of work end finished. */
    data class Changed(val points: Int) : AgentTrend
}

/** The last [DAYS] days of the agent's work, by one yardstick for every model (ADR-0084). */
data class AgentReport(
    /** Finished, doubtful and failed work together. */
    val total: Int,
    val ok: Int,
    val doubt: Int,
    val failed: Int,
    val user: Int,
    val okPercent: Int?,
    /** Why work failed, most frequent first. */
    val reasons: List<Pair<String, Int>>,
    /** Work in which a step failed, and how much of it was finished all the same. */
    val troubled: Int,
    val recovered: Int,
    val medianMs: Long?,
    val time: TimeSplit,
    /** Null while no work says how often it asked the model. */
    val turns: ModelTurns?,
    val medianTokens: Long?,
    /** Calls that failed or asked again for what was known, of 100. */
    val wastedPerHundred: Int?,
    val models: List<ModelRow>,
    val trend: AgentTrend,
) {
    companion object {
        const val DAYS = 30
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val TREND_DAYS = 7
        private const val BEFORE_DAYS = 28

        /** Pieces of work each side of the comparison needs. */
        const val TREND_MIN = 10

        /** Standard errors a difference must exceed: one in ten would be chance. */
        private const val TREND_SURE = 1.64
        private const val HUNDRED = 100.0

        fun of(
            work: List<AgentWork>,
            now: Long,
        ): AgentReport {
            val recent = work.filter { it.at > now - DAYS * DAY_MS }
            val judged = recent.filter { it.outcome != WorkOutcome.USER }
            val ok = judged.count { it.outcome == WorkOutcome.OK }
            val timed = judged.filter { it.ms != null }
            val calls = judged.sumOf { it.calls }
            return AgentReport(
                total = judged.size,
                ok = ok,
                doubt = judged.count { it.outcome == WorkOutcome.DOUBT },
                failed = judged.count { it.outcome == WorkOutcome.FAILED },
                user = recent.size - judged.size,
                okPercent = percent(ok, judged.size),
                reasons =
                    judged.filter { it.outcome == WorkOutcome.FAILED }.groupingBy { it.why.orEmpty() }.eachCount()
                        .toList().sortedByDescending { it.second },
                troubled = judged.count { it.failed > 0 },
                recovered = judged.count { it.failed > 0 && it.outcome == WorkOutcome.OK },
                medianMs = median(timed.mapNotNull { it.ms }),
                time = split(timed),
                turns = turns(timed.filter { it.steps > 0 }),
                medianTokens = median(judged.mapNotNull { it.tokens }),
                wastedPerHundred = percent(judged.sumOf { it.failed + it.repeated }, calls),
                models = byModel(judged).map { (route, of) -> row(route, of) }.sortedByDescending { it.total },
                trend = trend(work.filter { it.outcome != WorkOutcome.USER }, now),
            )
        }

        private fun byModel(work: List<AgentWork>) = work.groupBy { it.provider to it.model }

        private fun row(
            route: Pair<String, String>,
            of: List<AgentWork>,
        ) = ModelRow(
            route.first,
            route.second,
            of.size,
            percent(of.count { it.outcome == WorkOutcome.OK }, of.size) ?: 0,
            median(of.mapNotNull { it.ms }),
            ok = of.count { it.outcome == WorkOutcome.OK },
            doubt = of.count { it.outcome == WorkOutcome.DOUBT },
            failed = of.count { it.outcome == WorkOutcome.FAILED },
        )

        private fun percent(
            part: Int,
            whole: Int,
        ): Int? = if (whole <= 0) null else (part * HUNDRED / whole).roundToInt()

        private fun median(values: List<Long>): Long? = values.sorted().getOrNull((values.size - 1) / 2)

        private fun turns(work: List<AgentWork>): ModelTurns? {
            val steps = work.sumOf { it.steps }
            if (steps == 0) return null
            val read = work.sumOf { (it.tokens ?: 0) - it.outTokens }
            return ModelTurns(
                perWork = median(work.map { it.steps.toLong() })?.toInt() ?: 0,
                ms = work.sumOf { it.thinkMs } / steps,
                written = work.sumOf { it.outTokens } / steps,
                cachedPercent = if (read <= 0) null else (work.sumOf { it.cachedTokens } * HUNDRED / read).roundToInt(),
            )
        }

        private fun split(timed: List<AgentWork>): TimeSplit {
            val all = timed.sumOf { it.ms ?: 0 }.coerceAtLeast(1)

            fun share(of: (AgentWork) -> Long) = (timed.sumOf(of) * HUNDRED / all).roundToInt()
            val (think, tools, user) = Triple(share { it.thinkMs }, share { it.toolMs }, share { it.userMs })
            val rest = if (timed.isEmpty()) 0 else (HUNDRED.toInt() - think - tools - user).coerceAtLeast(0)
            return TimeSplit(think, tools, user, rest)
        }

        /**
         * The week's own share of finished work, against what the same models would have reached before: their earlier
         * shares, weighted by this week's use. A switch to a weaker or stronger model therefore moves nothing here.
         */
        private fun trend(
            judged: List<AgentWork>,
            now: Long,
        ): AgentTrend {
            val weekStart = now - TREND_DAYS * DAY_MS
            val week = byModel(judged.filter { it.at > weekStart })
            val before = byModel(judged.filter { it.at <= weekStart && it.at > weekStart - BEFORE_DAYS * DAY_MS })
            val shared = week.keys intersect before.keys
            val count = shared.sumOf { week.getValue(it).size }
            if (count < TREND_MIN || shared.sumOf { before.getValue(it).size } < TREND_MIN) return AgentTrend.TooLittle

            fun finished(of: List<AgentWork>) = of.count { it.outcome == WorkOutcome.OK }
            var expected = 0.0
            var spread = 0.0
            for (route in shared) {
                val weight = week.getValue(route).size.toDouble() / count
                val earlier = before.getValue(route)
                expected += weight * finished(earlier) / earlier.size
                spread += weight * weight * variance(finished(earlier), earlier.size)
            }
            val done = shared.sumOf { finished(week.getValue(it)) }
            val change = done.toDouble() / count - expected
            val sure = abs(change) > TREND_SURE * sqrt(spread + variance(done, count))
            return if (sure) AgentTrend.Changed((change * HUNDRED).roundToInt()) else AgentTrend.Same
        }

        /** Of a share seen in [size] pieces of work; a few that all went well do not make it certain. */
        private fun variance(
            hits: Int,
            size: Int,
        ): Double {
            val share = (hits + 1.0) / (size + 2.0)
            return share * (1 - share) / size
        }
    }
}
