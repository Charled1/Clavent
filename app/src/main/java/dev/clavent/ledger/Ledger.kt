package dev.clavent.ledger

import dev.clavent.engine.Crew
import dev.clavent.mcp.UndoEntry
import dev.clavent.policy.MoneyActions
import dev.clavent.ui.settings.WhatDidIAction
import dev.clavent.ui.settings.WhatDidIStatus
import dev.clavent.ui.settings.WhatDidIVia
import dev.clavent.ui.settings.foldSearchText
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** What a line of the record rests on: whose word or which rule let it happen. */
enum class LedgerBasis { YOU, PERMISSION, TASK_RULE, OWN_RULE, NONE }

/** One line of Kayıt: when, who, what, resting on what, and the way back when there is one. */
data class LedgerEntry(
    val id: String,
    val at: Instant,
    /** The crew agent whose work it is; null = Clavent itself. */
    val who: String?,
    /** The tool, so the screen can say it in words; empty for a job, which has its own [title]. */
    val tool: String,
    val title: String,
    val basis: LedgerBasis,
    val money: Boolean = false,
    val refused: Boolean = false,
    /** Only looked: it changed nothing. */
    val looked: Boolean = false,
    /** The live undo token of this very change, or null. */
    val undo: String? = null,
    /** Set on a line that opens something: "futures" or a job's id. */
    val opens: String? = null,
)

/** A trade as the record tells it, already in words and figures the exchange desk made. */
data class LedgerTrade(
    val id: String,
    val openedAt: Instant,
    val title: String,
    val open: Boolean,
)

/** A finished job of the user's own list. */
data class LedgerJob(
    val id: String,
    val at: Instant,
    val name: String,
    val ok: Boolean,
)

internal object Ledger {
    /** A change and the token its result carried belong together when they lie this close. */
    private const val PAIR_MS = 10 * 60_000L

    /** [actions] from the audit file, oldest first. Money stands in its own list on the screen, see [money]. */
    fun of(
        actions: List<WhatDidIAction>,
        undo: List<UndoEntry> = emptyList(),
        trades: List<LedgerTrade> = emptyList(),
        jobs: List<LedgerJob> = emptyList(),
    ): List<LedgerEntry> {
        val tokens = pair(actions, undo)
        val done =
            actions.mapIndexedNotNull { i, a ->
                val bare = a.tool.substringAfterLast("__").lowercase()
                // The exchange's own lines come as trades; the bookkeeping of a permission is not a deed.
                val nobodys = a.status == WhatDidIStatus.OTHER && Crew.whoFor(bare) == null
                if (bare == "futures" || a.via == WhatDidIVia.GRANT || nobodys) return@mapIndexedNotNull null
                LedgerEntry(
                    id = "a$i-${a.at.toEpochMilli()}",
                    at = a.at,
                    who = Crew.whoFor(bare),
                    tool = a.tool,
                    title = a.title,
                    basis = basisOf(a.via),
                    money = MoneyActions.isMoney(a.tool),
                    refused = a.status == WhatDidIStatus.REFUSED,
                    looked = a.via == WhatDidIVia.SILENT,
                    undo = tokens[i],
                )
            }
        val bought = trades.map { t -> LedgerEntry("t${t.id}", t.openedAt, "risk", "", t.title, LedgerBasis.OWN_RULE, money = true, opens = "futures") }
        val ran = jobs.map { j -> LedgerEntry("j${j.id}", j.at, null, "", j.name, LedgerBasis.TASK_RULE, refused = !j.ok, opens = j.id) }
        return (done + bought + ran).sortedByDescending { it.at }
    }

    private fun basisOf(via: WhatDidIVia): LedgerBasis =
        when (via) {
            WhatDidIVia.USER, WhatDidIVia.OWNER, WhatDidIVia.USER_DENIED -> LedgerBasis.YOU
            WhatDidIVia.TASK_ALLOW_LIST -> LedgerBasis.TASK_RULE
            WhatDidIVia.GRANT, WhatDidIVia.SILENT -> LedgerBasis.PERMISSION
            WhatDidIVia.AUTO, WhatDidIVia.HARDLINE -> LedgerBasis.OWN_RULE
            else -> LedgerBasis.NONE
        }

    /** Each token goes to the nearest earlier change of the tool it undoes, and to one only. */
    private fun pair(
        actions: List<WhatDidIAction>,
        undo: List<UndoEntry>,
    ): Map<Int, String> {
        val taken = HashMap<Int, String>()
        undo.sortedBy { it.at }.forEach { u ->
            val at =
                actions.indices.lastOrNull { i ->
                    val a = actions[i]
                    val gap = u.at - a.at.toEpochMilli()
                    i !in taken && a.status == WhatDidIStatus.ALLOWED && gap in 0..PAIR_MS && sameWork(a.tool, u.origin)
                }
            if (at != null) taken[at] = u.token
        }
        return taken
    }

    /** An inverse is often a sibling (`calendar_delete` undoes `calendar_add`): the same area is the same work. */
    private fun sameWork(
        tool: String,
        origin: String,
    ): Boolean = tool.substringAfterLast("__").lowercase().let { it == origin || it.substringBefore('_') == origin.substringBefore('_') }

    /** What touched money, newest first: it stands on top of the page whatever the hour. */
    fun money(
        all: List<LedgerEntry>,
        day: LocalDate,
        zone: ZoneId,
    ): List<LedgerEntry> = all.filter { it.money && it.on(day, zone) }

    fun rest(
        all: List<LedgerEntry>,
        day: LocalDate,
        zone: ZoneId,
    ): List<LedgerEntry> = all.filter { !it.money && it.on(day, zone) }

    private fun LedgerEntry.on(
        day: LocalDate,
        zone: ZoneId,
    ) = at.atZone(zone).toLocalDate() == day

    /** Looks through everything there is, not only today: every word of [query] must be somewhere in the line. */
    fun find(
        all: List<LedgerEntry>,
        query: String,
        locale: Locale,
        words: (LedgerEntry) -> String,
    ): List<LedgerEntry> {
        val parts = foldSearchText(query.trim(), locale).split(' ').filter { it.isNotBlank() }
        if (parts.isEmpty()) return emptyList()
        return all.filter { e -> foldSearchText(words(e), locale).let { text -> parts.all { it in text } } }
    }
}

/** What the home says at the top, always from lines that are really in the record. */
data class HomeStory(
    val night: Boolean,
    val done: Int,
    /** At most three, the ones that touch money first, then one line for each agent. */
    val lines: List<LedgerEntry>,
)

object Story {
    private val NIGHT_FROM = LocalTime.of(22, 0)
    private val MORNING_TO = LocalTime.of(12, 0)
    private const val LINES = 3

    /** Until noon the night is told, when something was done in it; after that the day. */
    fun of(
        all: List<LedgerEntry>,
        now: ZonedDateTime,
    ): HomeStory {
        val done = all.filter { !it.refused && !it.looked && !it.at.isAfter(now.toInstant()) }
        val from = now.toLocalDate().minusDays(1).atTime(NIGHT_FROM).atZone(now.zone).toInstant()
        val dayStart = now.toLocalDate().atStartOfDay(now.zone).toInstant()
        val slept = done.filter { it.at >= from && it.at.atZone(now.zone).toLocalTime().let { t -> t >= NIGHT_FROM || t < LocalTime.of(NIGHT_ENDS, 0) } }
        val night = now.toLocalTime() < MORNING_TO && slept.isNotEmpty()
        val told = if (night) slept else done.filter { it.at >= dayStart }
        return HomeStory(night, told.size, pick(told))
    }

    private fun pick(told: List<LedgerEntry>): List<LedgerEntry> {
        val money = told.filter { it.money }.distinctBy { it.title }
        val others = told.filter { !it.money }.distinctBy { it.who ?: it.id }
        return (money + others).take(LINES)
    }

    private const val NIGHT_ENDS = 9
}

/**
 * Who may move on the screen: only an agent whose work is under way right now. No event, no movement; everybody else
 * sleeps. [running] are the tools of the calls that have started and not ended.
 */
fun awake(running: Collection<String>): Set<String> = running.mapNotNullTo(LinkedHashSet(), Crew::whoFor)
