package dev.clavent.tools.own

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.ZoneId

/** A job of the gap book that a small tool would close, in the agent's own general words. */
data class OwnNeed(
    val id: String,
    val name: String,
    val missing: String,
    /** Where the ways tried so far ended. */
    val stops: List<String>,
    val misses: Int,
)

/** What the phone is doing now. */
data class OwnMoment(
    /** A task, a chat or "Beklet" comes first. */
    val held: Boolean,
    val charging: Boolean,
    /** The screen is off. */
    val idle: Boolean,
)

/** What the night's writer needs from the app. */
interface OwnSmithPort {
    /** How many new tools a week it may bring; 0 is off. */
    fun perWeek(): Int

    fun moment(): OwnMoment

    /** Every job a tool would close; one the user deleted is not here any more. */
    fun needs(): List<OwnNeed>

    /** Description and arguments of a phone tool; null while the phone tools are not ready. */
    fun about(tool: String): String?

    /** A tool that works, as a model for the form. */
    val example: String

    /** The user's language, in English. */
    val language: String

    /** One model request without any tools; null when it failed or the day's limit is reached. */
    suspend fun ask(prompt: String): String?
}

/** When a tool may be written (ADR-0109): once a night, on the charger, for a job that failed twice. */
object OwnNightRules {
    const val MISSES = 2
    const val PER_WEEK = 2
    const val MAX_PER_WEEK = 3
    private val HOURS = 2..5
    private const val WEEK_MS = 7 * 86_400_000L

    fun quiet(
        now: Long,
        zone: ZoneId,
        moment: OwnMoment,
    ): Boolean = !moment.held && moment.charging && moment.idle && Instant.ofEpochMilli(now).atZone(zone).hour in HOURS

    fun due(
        now: Long,
        zone: ZoneId,
        perWeek: Int,
        work: List<OwnWork>,
    ): Boolean {
        val own = work.filter { !it.byUser }

        fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        return own.none { day(it.at) == day(now) } && own.count { it.offered && now - it.at < WEEK_MS } < perWeek
    }

    /** The job that failed most, among those with nothing written yet and nights left. */
    fun pick(
        needs: List<OwnNeed>,
        attempts: List<OwnAttempt>,
    ): OwnNeed? =
        needs.filter { need ->
            val attempt = attempts.firstOrNull { it.need == need.id }
            need.misses >= MISSES && (attempt == null || (attempt.tool.isEmpty() && !attempt.gaveUp))
        }.maxByOrNull { it.misses }
}

private const val DRAFTS = 3

/**
 * Writes the agent's own tools by night (ADR-0109, stage 3). The model gets one toolless request per draft and sees only
 * the job's general words and what stopped the last draft. Drafts are tried without the phone; one that passes everything
 * is put in front of the user, and nothing here can put it into use.
 */
class OwnToolSmith(
    private val bench: OwnBenchStore,
    private val store: OwnToolStore,
    private val runner: OwnToolRunner,
    private val port: OwnSmithPort,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val turn = Mutex()

    /** The heartbeat's call: does nothing unless it is time and there is a job. */
    suspend fun tick() {
        if (port.perWeek() <= 0 || !OwnNightRules.quiet(now(), zone(), port.moment())) return
        turn.withLock {
            val needs = port.needs()
            val known = needs.map { it.id }.toSet()
            bench.change { s -> s.copy(attempts = s.attempts.filter { it.need in known }) }
            val state = bench.now()
            if (!OwnNightRules.due(now(), zone(), port.perWeek(), state.work)) return
            OwnNightRules.pick(needs, state.attempts)?.let { write(it, byUser = false) }
        }
    }

    /** "Şimdi yaz": at any hour, and from the start when it had been given up. False when the model did not answer. */
    suspend fun writeNow(needId: String): Boolean =
        turn.withLock {
            val need = port.needs().firstOrNull { it.id == needId } ?: return@withLock false
            val old = bench.now().attempts.firstOrNull { it.need == needId }
            if (old != null && (old.gaveUp || old.tool.isNotEmpty())) bench.put(OwnAttempt(needId))
            write(need, byUser = true)
        }

    private suspend fun write(
        need: OwnNeed,
        byUser: Boolean,
    ): Boolean {
        if (port.about(OwnToolRules.WRITES.first()) == null) return false
        val from = now()
        val attempt = bench.now().attempts.firstOrNull { it.need == need.id } ?: OwnAttempt(need.id)
        val night = Night(need, attempt, from) { byUser || OwnNightRules.quiet(now(), zone(), port.moment()) }
        val end = night.run()
        bench.change { s ->
            s.copy(attempts = s.attempts.filter { it.need != need.id } + end, work = s.work + OwnWork(from, now() - from, night.offered, byUser))
        }
        return night.answered
    }

    /** A few drafts in a row for one job; each one hears what stopped the best one before it. */
    private inner class Night(
        private val need: OwnNeed,
        private val attempt: OwnAttempt,
        private val from: Long,
        private val mayGoOn: () -> Boolean,
    ) {
        var offered = false
            private set
        private var draft = attempt.best
        private var trouble = attempt.nights.lastOrNull()?.let(::said).orEmpty()
        private var best: OwnNight? = null
        var answered = false
            private set

        suspend fun run(): OwnAttempt {
            for (n in 1..DRAFTS) {
                if (!mayGoOn()) break
                val text = port.ask(OwnSmithLetter.write(need, port, store.all(), draft, trouble)) ?: break
                answered = true
                when (val letter = OwnLetter.read(text)) {
                    is OwnLetter.Cannot -> return attempt.copy(closed = letter.why)
                    is OwnLetter.Exists -> {
                        if (store.find(letter.id)?.shown != null) return attempt.copy(tool = letter.id, best = null)
                        trouble = "There is no tool called '${letter.id}'."
                    }
                    is OwnLetter.Broken -> trouble = letter.why
                    is OwnLetter.Draft -> if (passes(letter.draft)) return attempt.copy(tool = letter.draft.tool.id, best = null)
                }
            }
            val nights = if (answered) attempt.nights + (best ?: OwnNight(from, why = trouble)) else attempt.nights
            return attempt.copy(nights = nights, best = draft)
        }

        private suspend fun passes(next: OwnDraft): Boolean {
            val problem = problem(next)
            if (problem != null) {
                trouble = problem
                if (best == null && attempt.best == null) draft = next
                return false
            }
            val trials = runner.trials(next.tool, next.samples)
            val tries = trials.map { it.first }
            val failed = tries.firstOrNull { !it.ok }
            val blind = failed == null && blind(next, trials.mapNotNull { it.second })
            if (failed == null && !blind) {
                val refused = store.propose(next.tool.copy(tries = tries, examples = next.samples))
                offered = refused == null
                trouble = refused.orEmpty()
                return offered
            }
            val night = OwnNight(from, tries, failed?.why.orEmpty(), blind)
            if (night.tries.count { it.ok } > (best?.tries?.count { it.ok } ?: -1)) {
                best = night
                draft = next
            }
            trouble = best?.let(::said).orEmpty()
            return false
        }

        private fun problem(next: OwnDraft): String? {
            val tool = next.tool
            val unseen = tool.reads.firstOrNull { it !in OwnToolFormats.ANSWERS }
            return OwnToolRules.problem(tool) ?: when {
                unseen != null -> "'$unseen' cannot be used here: the form of its answer is not known"
                next.samples.size !in MIN_SAMPLES..MAX_SAMPLES -> "give $MIN_SAMPLES to $MAX_SAMPLES samples"
                store.find(tool.id)?.shown != null -> "the id '${tool.id}' is taken by another tool"
                else -> null
            }
        }

        /** Whether the check lets wrong results through, or the samples are too alike to tell. */
        private suspend fun blind(
            next: OwnDraft,
            outputs: List<JsonElement>,
        ): Boolean {
            val (accepted, of) = runner.blindSpots(next.tool, next.samples, outputs)
            return accepted * 2 > of || of == 0
        }

        private fun said(night: OwnNight): String =
            when {
                night.blind -> "Every sample passed, but check also accepted the result of another job. It must refuse a wrong result, and the samples must differ."
                night.tries.isEmpty() -> night.why
                else -> night.tries.filter { !it.ok }.joinToString("\n") { "- sample '${it.name}': ${it.why}" }
            }
    }
}
