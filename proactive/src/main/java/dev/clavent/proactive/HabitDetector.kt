package dev.clavent.proactive

import dev.clavent.assistant.SuggestionRules
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs

/** Which on-device signal a habit pattern came from. */
enum class HabitKind { APP_OPEN, CHAT_REQUEST, TOOL_RUN }

/** One observed moment: [key] is the package (apps), the typed text (chats) or the tool name (audit runs). */
data class HabitEvent(
    val key: String,
    val at: Long,
)

/** One repeated pattern, turned into a proposed automation by the caller. [key] is the stable pattern id. */
data class HabitProposal(
    val key: String,
    val kind: HabitKind,
    val subject: String,
    val time: String,
    val weekdaysOnly: Boolean,
    val occurrences: Int,
    val distinctDays: Int,
    val sample: String,
)

/** Everything the detector reads; gathered on-device by the app, plain data so the rules stay testable. */
data class HabitSignals(
    val foreground: List<HabitEvent> = emptyList(),
    val chats: List<HabitEvent> = emptyList(),
    val auditLines: List<String> = emptyList(),
    val existingPackages: Set<String> = emptySet(),
    val existingPrompts: List<String> = emptyList(),
)

/**
 * The on-device habit detector (local filter: nothing here leaves the phone and no model is asked). A pattern
 * exists when the same thing happens around the same time of day on enough distinct days inside [WINDOW_DAYS]:
 * the best-fitting time window (the observed minute with the most neighbours inside the tolerance) must hold at
 * least [CLUSTER_SHARE] of the occurrences and at least the per-kind minimum of distinct days. The proposed
 * time is the median minute of that cluster, snapped to five minutes; a cluster that is at least
 * [WEEKDAY_SHARE] Monday–Friday becomes a weekly (Mon–Fri) proposal, otherwise a daily one.
 */
object HabitDetector {
    const val WINDOW_DAYS = 28L
    const val APP_MIN_DAYS = 4
    const val CHAT_MIN_DAYS = 3
    const val TOOL_MIN_DAYS = 4
    const val CLUSTER_SHARE = 0.6
    const val APP_TOOL_TOLERANCE_MIN = 45
    const val CHAT_TOLERANCE_MIN = 60

    private const val WEEKDAY_SHARE = 0.8
    private const val MINUTES_PER_DAY = 1440
    private const val MINUTES_PER_HOUR = 60
    private const val LAST_WEEKDAY = 5
    private const val SNAP_MIN = 5

    /** One signal kind's thresholds: distinct days needed and the time-of-day tolerance around the pattern. */
    private data class ClusterRule(
        val minDays: Int,
        val toleranceMin: Int,
    )

    /** One grouped pattern before clustering: its group key and the sample text its card will show. */
    private data class ClusterTarget(
        val groupKey: String,
        val sample: String,
    )

    private const val CHAT_KEY_CHARS = 80
    private const val SAMPLE_CHARS = 120
    private const val AUDIT_TOOL = "tool="

    fun detect(
        signals: HabitSignals,
        now: ZonedDateTime,
    ): List<HabitProposal> {
        val tools = parseAuditTools(signals.auditLines)
        val all =
            proposalsFor(signals.foreground, HabitKind.APP_OPEN, APP_MIN_DAYS, APP_TOOL_TOLERANCE_MIN, now) +
                proposalsFor(signals.chats, HabitKind.CHAT_REQUEST, CHAT_MIN_DAYS, CHAT_TOLERANCE_MIN, now) +
                proposalsFor(tools, HabitKind.TOOL_RUN, TOOL_MIN_DAYS, APP_TOOL_TOLERANCE_MIN, now)
        return all.filterNot { covered(signals, it) }
            .sortedWith(
                compareByDescending<HabitProposal> { it.occurrences }
                    .thenByDescending { it.distinctDays }
                    .thenBy { it.key },
            )
    }

    /**
     * The one new proposal allowed today: none when a card already went out today ([HabitMemory.lastShownDate]),
     * otherwise the strongest pattern the user has not muted forever, snoozed or already set up.
     */
    fun pickNew(
        proposals: List<HabitProposal>,
        memory: HabitMemory,
        today: LocalDate,
    ): HabitProposal? =
        if (memory.lastShownDate == today.toString()) {
            null
        } else {
            proposals.firstOrNull { p ->
                p.key !in memory.neverKeys && p.key !in memory.acceptedKeys && !snoozed(p.key, memory, today)
            }
        }

    /** Audit-log lines (`<instant> … tool=<name> …`, see WhatDidIDoLogic) as tool-run events; other lines skip. */
    fun parseAuditTools(lines: List<String>): List<HabitEvent> =
        lines.mapNotNull { line ->
            val at = line.substringBefore(' ').let { runCatching { Instant.parse(it) }.getOrNull() }
            val tool = line.substringAfter(AUDIT_TOOL, "").substringBefore(' ').trim()
            if (at == null || tool.isEmpty()) null else HabitEvent(tool, at.toEpochMilli())
        }

    /**
     * The chat grouping key: folded (see [SuggestionRules.fold]), single-spaced, capped,
     * so "Fatura  kontrol" and "fatura kontrol" group together.
     */
    fun foldKey(text: String): String {
        val folded = SuggestionRules.fold(text).replace(Regex("\\s+"), " ").trim()
        return folded.take(CHAT_KEY_CHARS)
    }

    private fun proposalsFor(
        events: List<HabitEvent>,
        kind: HabitKind,
        minDays: Int,
        toleranceMin: Int,
        now: ZonedDateTime,
    ): List<HabitProposal> {
        val grouped = events.groupBy { if (kind == HabitKind.CHAT_REQUEST) foldKey(it.key) else it.key }
        return grouped.mapNotNull { (groupKey, list) ->
            val sample =
                if (kind == HabitKind.CHAT_REQUEST) {
                    list.maxByOrNull { it.at }?.key?.trim()?.take(SAMPLE_CHARS).orEmpty()
                } else {
                    groupKey
                }
            cluster(kind, ClusterTarget(groupKey, sample), list.map { it.at }, ClusterRule(minDays, toleranceMin), now)
        }
    }

    private fun cluster(
        kind: HabitKind,
        target: ClusterTarget,
        atMillis: List<Long>,
        rule: ClusterRule,
        now: ZonedDateTime,
    ): HabitProposal? {
        val cutoff = now.minusDays(WINDOW_DAYS).toInstant().toEpochMilli()
        val moments =
            atMillis.filter { it in cutoff..now.toInstant().toEpochMilli() }.map { at ->
                val z = Instant.ofEpochMilli(at).atZone(now.zone)
                z.toLocalDate() to z.hour * MINUTES_PER_HOUR + z.minute
            }
        var bestCenter = 0
        var bestCount = -1
        for (center in moments.map { it.second }.distinct().sorted()) {
            val neighbours = moments.count { circularDist(it.second, center) <= rule.toleranceMin }
            if (neighbours > bestCount) {
                bestCount = neighbours
                bestCenter = center
            }
        }
        val inliers = moments.filter { circularDist(it.second, bestCenter) <= rule.toleranceMin }
        val inlierDays = inliers.map { it.first }.distinct()
        val share = if (moments.isEmpty()) 0.0 else inliers.size.toDouble() / moments.size
        val ok = inlierDays.size >= rule.minDays && share >= CLUSTER_SHARE
        return if (!ok) {
            null
        } else {
            val median = inliers.map { it.second }.sorted()[inliers.size / 2]
            val snapped = ((median + SNAP_MIN / 2) / SNAP_MIN * SNAP_MIN) % MINUTES_PER_DAY
            val weekdayShare = inliers.count { it.first.dayOfWeek.value <= LAST_WEEKDAY }.toDouble() / inliers.size
            HabitProposal(
                key = proposalKey(kind, target.groupKey),
                kind = kind,
                subject = target.groupKey,
                time = "%02d:%02d".format(java.util.Locale.ROOT, snapped / MINUTES_PER_HOUR, snapped % MINUTES_PER_HOUR),
                weekdaysOnly = weekdayShare >= WEEKDAY_SHARE,
                occurrences = inliers.size,
                distinctDays = inlierDays.size,
                sample = target.sample,
            )
        }
    }

    private fun circularDist(
        a: Int,
        b: Int,
    ): Int = abs(a - b).let { minOf(it, MINUTES_PER_DAY - it) }

    private fun proposalKey(
        kind: HabitKind,
        groupKey: String,
    ): String =
        when (kind) {
            HabitKind.APP_OPEN -> "app:$groupKey"
            HabitKind.CHAT_REQUEST -> "chat:$groupKey"
            HabitKind.TOOL_RUN -> "tool:$groupKey"
        }

    /** An existing enabled task already automates this pattern (same app trigger, same request, same tool). */
    private fun covered(
        signals: HabitSignals,
        proposal: HabitProposal,
    ): Boolean =
        when (proposal.kind) {
            HabitKind.APP_OPEN ->
                proposal.subject in signals.existingPackages ||
                    signals.existingPrompts.any { SuggestionRules.fold(it).contains(proposal.subject) }
            HabitKind.CHAT_REQUEST ->
                signals.existingPrompts.any {
                    foldKey(it) == proposal.subject || SuggestionRules.fold(it).contains(proposal.subject)
                }
            HabitKind.TOOL_RUN ->
                signals.existingPrompts.any {
                    SuggestionRules.fold(it).contains(SuggestionRules.fold(proposal.subject))
                }
        }

    private fun snoozed(
        key: String,
        memory: HabitMemory,
        today: LocalDate,
    ): Boolean =
        memory.snoozedUntil[key]?.let {
            runCatching { today.isBefore(LocalDate.parse(it)) }.getOrDefault(false)
        } ?: false
}
