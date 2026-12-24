package dev.clavent.signal

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the phone is doing at the moment of a wake. */
data class Moment(
    val held: Boolean = false,
    val charging: Boolean = false,
    val idle: Boolean = false,
    val quiet: Boolean = false,
    val nightOn: Boolean = true,
    val dayLimit: Int = MindWake.DAY_LIMIT,
)

enum class WakeKind { DAY, NIGHT }

/** When the model may be woken (ADR-0100): once a night on the charger, by day only for a finding it has not seen. */
object MindWake {
    const val DAY_LIMIT = 4
    const val MAX_DAY_LIMIT = 8
    private val NIGHT = 1..5
    private val DAY = 8..21
    private const val GAP_MS = 2 * 3_600_000L

    fun night(
        now: ZonedDateTime,
        m: Moment,
        wakes: List<Wake>,
    ): Boolean =
        !m.held && m.nightOn && m.charging && m.idle && now.hour in NIGHT &&
            wakes.none { it.night && day(it.at, now.zone) == now.toLocalDate() }

    /** [news]: the best finding may go to the model and the model has not seen it. */
    fun day(
        now: ZonedDateTime,
        m: Moment,
        wakes: List<Wake>,
        news: Boolean,
    ): Boolean {
        val own = wakes.filter { !it.night && !it.manual }
        val today = own.count { day(it.at, now.zone) == now.toLocalDate() }
        val rested = own.all { now.toInstant().toEpochMilli() - it.at >= GAP_MS }
        return !m.held && !m.quiet && news && now.hour in DAY && today < m.dayLimit && rested
    }

    private fun day(
        at: Long,
        zone: ZoneId,
    ): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
}

/**
 * Proaktif's second mind: looks once an hour on the phone, wakes the model rarely, keeps what it said and how it came
 * out. It only ever writes its own memory; a suggestion is carried out by the agent after the user's tap.
 */
class Mind(
    private val store: MindStore,
    private val inputs: suspend (MindMemory) -> Pair<MindInputs, MindMemory>,
    private val shares: () -> Map<Area, Share>,
    private val moment: () -> Moment,
    /** One tool-free model call; null when it failed or the day's budget is used up. */
    private val ask: suspend (prompt: String, night: Boolean) -> String?,
    private val words: MindWords,
    /** Tells the user about a new suggestion under the app's own limits; false when it should be tried again later. */
    private val announce: suspend (Finding) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val mutex = Mutex()

    /** Called every few minutes; does nothing until an hour has passed, except for the night look. [manual]: "Şimdi bak". */
    suspend fun tick(manual: Boolean = false): MindMemory =
        mutex.withLock {
            val now = Instant.ofEpochMilli(clock()).atZone(zone())
            val old = store.open()
            val m = moment()
            val night = !manual && MindWake.night(now, m, old.wakes)
            val fresh = old.view?.let { clock() - it.at in 0 until LOOK_EVERY_MS && it.day == now.toLocalDate() } == true
            if (fresh && !manual && !night) return@withLock old
            val seen = look(old)
            val best = seen.view?.best
            val news = best != null && shares()[best.area] == Share.MODEL && best.print != seen.askedFor
            if (manual || night || MindWake.day(now, m, seen.wakes, news)) think(seen, night, manual)
            if (!night && !manual) tell()
            store.open()
        }

    private suspend fun look(old: MindMemory): MindMemory {
        val (data, memory) = inputs(old)
        val track = MindScan.predict(data, Track(memory.track))
        val thoughts = old.view?.findings.orEmpty().filter { it.kind == FindingKind.THOUGHT && shares()[it.area] == Share.MODEL }
        val view = MindScan.run(data, track, memory.answers, clock(), thoughts, old.wording?.id)
        return store.update { now ->
            now.copy(
                view = view,
                kept = memory.kept,
                track = track.all,
                wording = now.wording?.takeIf { w -> view.findings.any { it.id == w.id } },
            )
        }
    }

    private suspend fun think(
        seen: MindMemory,
        night: Boolean,
        manual: Boolean,
    ) {
        val view = seen.view ?: return
        val open = shares().filterValues { it == Share.MODEL }.keys
        val brief = MindBrief.of(view, open, seen.answers, words)
        if (brief.isEmpty) return
        val reply =
            try {
                ask(brief.prompt(), night)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (e: Exception) {
                DiagLog.error(TAG, "wake failed", e)
                null
            }
        val said = reply?.let(brief::read)
        store.update { now ->
            val wakes = (now.wakes + Wake(clock(), night, said != null, manual)).takeLast(MindMemory.MAX_WAKES)
            now.copy(
                wakes = wakes,
                // A failed call may be tried again; an answered one is not repeated for the same finding.
                askedFor = if (reply == null) now.askedFor else view.best?.print,
                wording = said?.wording ?: now.wording,
                view = if (said == null) now.view else said.into(view),
            )
        }
        // Counts only, never content (rule 6).
        DiagLog.log(TAG, "woke night=$night spoke=${said != null}")
    }

    private suspend fun tell() {
        val memory = store.open()
        val best = memory.view?.best ?: return
        if (best.id == memory.announced) return
        if (announce(best)) store.update { it.copy(announced = best.id) }
    }

    /** The user used or passed the suggestion: it goes quiet and its area moves up or down. */
    fun answer(
        id: String,
        used: Boolean,
    ) {
        val today = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()
        store.update { now ->
            val view = now.view ?: return@update now
            val finding = view.findings.firstOrNull { it.id == id } ?: return@update now
            val answers = (now.answers + Answer(id, finding.area, used, today)).takeLast(MindMemory.MAX_ANSWERS)
            val settled = answers.filter { it.day >= today.minusDays(Answer.QUIET_DAYS) }.map { it.id }.toSet()
            val next = Ranking.pick(view.findings.map { Ranked(it.id, it.area.setting, it.priority, it.trust) }, settled)
            now.copy(answers = answers, view = view.copy(top = next?.key), wording = now.wording?.takeIf { it.id != id })
        }
    }

    /** An area was switched off or taken back from the model: what came from it goes at once. */
    fun forget(area: Area) {
        store.update { now ->
            val view = now.view ?: return@update now
            val findings = view.findings.filter { it.area != area }
            val gone = view.best?.area == area
            now.copy(
                view =
                    view.copy(
                        ruler = view.ruler.filter { it.area != area },
                        outlook = view.outlook.takeIf { area != Area.BUDGET },
                        link = view.link?.takeIf { it.causeArea != area && it.effectArea != area },
                        findings = findings,
                        top = if (gone) null else view.top,
                    ),
                wording = now.wording?.takeIf { w -> findings.any { it.id == w.id } },
                kept = if (area == Area.SCREEN) emptyMap() else now.kept,
            )
        }
    }

    private companion object {
        const val TAG = "mind"
        const val LOOK_EVERY_MS = 55 * 60_000L
    }
}
