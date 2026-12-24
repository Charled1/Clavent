package dev.clavent.policy

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

/** ADR-0064: how far one tap on an approval card reaches. ONCE is today's behaviour and is never stored. */
enum class GrantSpan { ONCE, TASK, HOUR, ALWAYS }

/**
 * One user-made scoped grant (ADR-0064 §1-2). The scope key is span-specific: TASK is turn + tool + app +
 * target, HOUR is app + action class, ALWAYS is tool + app + verified recipient fingerprint. [expiresAt] is
 * wall-clock, [expiresElapsed] the monotone counterpart; both are null for ALWAYS (until revoked).
 */
@Serializable
data class GrantRecord(
    val id: String,
    val span: GrantSpan,
    val tool: String,
    val pkg: String,
    val pkgLabel: String?,
    val action: String?,
    val turnKey: String?,
    val target: String?,
    val targetMasked: String?,
    val targetLabel: String?,
    val createdAt: Long,
    val createdElapsed: Long,
    val expiresAt: Long?,
    val expiresElapsed: Long?,
    val origin: String,
    val contacted: List<String> = emptyList(),
    val sends: List<Long> = emptyList(),
)

/** Why a grant does or does not answer a call right now (ADR-0064 §4). */
sealed interface GrantAnswer {
    data class Answered(val record: GrantRecord) : GrantAnswer

    /** An HOUR send grant exists but this recipient was never contacted under it: the card must show once. */
    data class NewRecipient(val record: GrantRecord) : GrantAnswer

    /** The recipient already used this grant 3 times in 3 minutes: the card must show (approval resets it). */
    data class RateLimited(val record: GrantRecord) : GrantAnswer

    data object NoMatch : GrantAnswer
}

/**
 * The grant book (ADR-0064): pure and clock-driven so the ladder is unit-testable. HOUR and ALWAYS records are
 * handed to [onChange] after every mutation for persistence; TASK records live in memory only and die with the
 * process. Every create/use/revoke/expire is audited with the recipient masked, never raw.
 */
class ApprovalGrants(
    private val wall: () -> Long,
    private val elapsed: () -> Long,
    private val audit: (String) -> Unit = {},
    private val onChange: (List<GrantRecord>) -> Unit = {},
    restored: List<GrantRecord> = emptyList(),
    restoredRevocations: Set<String> = emptySet(),
) {
    private val all = restored.toMutableList()

    // G-1 tombstones: ids revoked or expired in this book's lifetime. A storage re-read must
    // never resurrect them (their persist may have failed, or the file snapshot may be stale).
    private val revocations = restoredRevocations.toMutableSet()

    @Synchronized
    fun create(
        scope: TaskCalls.ApprovalScope,
        span: GrantSpan,
        turnKey: String?,
        origin: String,
    ): GrantRecord {
        require(span != GrantSpan.ONCE) { "once needs no grant" }
        require(scope.eligibleKind()) { "only message and screen cards can carry a grant" }
        require(span != GrantSpan.ALWAYS || scope.target != null) { "always needs a verified recipient" }
        settleSweep(all, revocations, sweepOf(all, wall(), elapsed()), audit, onChange)
        val now = wall()
        val el = elapsed()
        val spanMs = spanMs(span)
        val newExpiresAt = spanMs?.let { now + it }
        val newExpiresElapsed = spanMs?.let { el + it }
        val existing = all.firstOrNull { sameKey(it, span, scope, turnKey) }
        val fresh = scope.target?.fingerprint.takeIf { span == GrantSpan.HOUR }
        val contacted = (existing?.contacted.orEmpty() + listOfNotNull(fresh)).distinct()
        val record =
            if (existing == null) {
                GrantRecord(
                    id = UUID.randomUUID().toString(),
                    span = span,
                    tool = scope.tool,
                    pkg = scope.pkg,
                    pkgLabel = scope.pkgLabel,
                    action = scope.action,
                    turnKey = turnKey,
                    target = scope.target?.fingerprint,
                    targetMasked = scope.target?.masked,
                    targetLabel = scope.target?.label,
                    createdAt = now,
                    createdElapsed = el,
                    expiresAt = newExpiresAt,
                    expiresElapsed = newExpiresElapsed,
                    origin = origin.take(ORIGIN_MAX_LEN),
                    contacted = contacted,
                ).also { all += it }
            } else {
                // A second yes on the same key never extends the grant: the earlier expiry wins (ADR-0064 §2).
                val merged =
                    existing.copy(
                        expiresAt = listOfNotNull(existing.expiresAt, newExpiresAt).minOrNull(),
                        expiresElapsed = listOfNotNull(existing.expiresElapsed, newExpiresElapsed).minOrNull(),
                        contacted = contacted,
                    )
                all[all.indexOf(existing)] = merged
                merged
            }
        auditGrantLine(record, "CREATE", audit)
        onChange(all.toList())
        return record
    }

    @Synchronized
    fun live(): List<GrantRecord> {
        settleSweep(all, revocations, sweepOf(all, wall(), elapsed()), audit, onChange)
        return all.toList()
    }

    @Synchronized
    fun answerExplicit(scope: TaskCalls.ApprovalScope): GrantAnswer {
        settleSweep(all, revocations, sweepOf(all, wall(), elapsed()), audit, onChange)
        return explicitAnswer(all, scope, wall())
    }

    @Synchronized
    fun answerTask(
        scope: TaskCalls.ApprovalScope,
        turnKey: String?,
    ): GrantAnswer {
        settleSweep(all, revocations, sweepOf(all, wall(), elapsed()), audit, onChange)
        val hit =
            if (turnKey == null || !scope.eligibleKind()) {
                null
            } else {
                all.firstOrNull { sameKey(it, GrantSpan.TASK, scope, turnKey) }
            }
        return hit?.let { rateGate(it, scope, wall()) } ?: GrantAnswer.NoMatch
    }

    @Synchronized
    fun use(id: String): Boolean {
        settleSweep(all, revocations, sweepOf(all, wall(), elapsed()), audit, onChange)
        val record = all.firstOrNull { it.id == id }
        val done =
            record?.let { rec ->
                if (rec.action == SEND_ACTION) {
                    val now = wall()
                    val sends = rec.sends.filter { now - it < RATE_WINDOW_MS } + now
                    all[all.indexOf(rec)] = rec.copy(sends = sends)
                }
                auditGrantLine(rec, "USE", audit)
                onChange(all.toList())
                true
            }
        return done ?: false
    }

    @Synchronized
    fun resetSends(id: String) {
        val record = all.firstOrNull { it.id == id } ?: return
        if (record.sends.isEmpty()) return
        all[all.indexOf(record)] = record.copy(sends = emptyList())
        onChange(all.toList())
    }

    @Synchronized
    fun isLive(id: String): Boolean {
        settleSweep(all, revocations, sweepOf(all, wall(), elapsed()), audit, onChange)
        return all.any { it.id == id }
    }

    /** Ids revoked or expired so far: [mergedGrants] drops them from any persisted snapshot. */
    val revokedIds: Set<String>
        get() = synchronized(this) { revocations.toSet() }

    @Synchronized
    fun revoke(id: String): Boolean {
        val record = all.firstOrNull { it.id == id }
        val done =
            record?.let { rec ->
                all.remove(rec)
                // Tombstone before persisting: even if the write fails, this id stays dead (G-1).
                revocations += rec.id
                auditGrantLine(rec, "REVOKE", audit)
                onChange(all.toList())
                true
            }
        return done ?: false
    }

    @Synchronized
    fun revokeAll() {
        if (all.isEmpty()) return
        val removed = all.toList()
        all.clear()
        revocations += removed.map { it.id }
        removed.forEach { auditGrantLine(it, "REVOKE", audit) }
        onChange(emptyList())
    }

    /**
     * Drops stale TASK turn grants. Without [sessionId] this is the legacy global view: every chat turn
     * grant except [currentGeneration]'s, in either key form. With it, only that chat's grants except
     * its [currentGeneration] drop; other chats keep theirs.
     */
    @Synchronized
    fun dropStaleTurnGrants(
        currentGeneration: Long,
        sessionId: String? = null,
    ) {
        val stale =
            all.filter { rec ->
                if (rec.span != GrantSpan.TASK) {
                    false
                } else if (sessionId == null) {
                    rec.turnKey?.startsWith("turn:") == true &&
                        rec.turnKey != "turn:$currentGeneration" && !rec.turnKey.endsWith(":$currentGeneration")
                } else {
                    rec.turnKey?.startsWith("turn:$sessionId:") == true &&
                        rec.turnKey != "turn:$sessionId:$currentGeneration"
                }
            }
        if (stale.isEmpty()) return
        all.removeAll(stale)
        stale.forEach { auditGrantLine(it, "EXPIRE", audit) }
        onChange(all.toList())
    }

    companion object {
        const val HOUR_MS = 3_600_000L
        const val TASK_MAX_MS = 30 * 60_000L
        const val RATE_WINDOW_MS = 3 * 60_000L
        const val RATE_MAX = 3
        const val SEND_ACTION = "SEND"

        /** Digits that identify a recipient: the last ten of the contact-book number. */
        const val RECIPIENT_DIGITS = 10

        /** Fewer digits than this cannot be masked or verified safely. */
        const val MIN_RECIPIENT_DIGITS = 7

        /** Country-prefix digits of a "+90" number (total RECIPIENT_DIGITS + this). */
        const val PREFIX_DIGITS = 2

        /** Visible tail of a masked recipient ("+90 5** *** 42"). */
        const val MASK_TAIL_DIGITS = PREFIX_DIGITS

        /** The origin (card title) kept with a grant, truncated for the list row. */
        const val ORIGIN_MAX_LEN = 80

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(GrantRecord.serializer())

        /** Only HOUR and ALWAYS persist (ADR-0064 §2); TASK grants die with the process. */
        fun encodePersisted(records: List<GrantRecord>): String =
            json.encodeToString(serializer, records.filter { it.span != GrantSpan.TASK })

        /**
         * The book after a storage re-read: in-memory TASK grants of [current] survive, while the
         * persisted spans (HOUR/ALWAYS) are exactly what storage holds — a grant written by another
         * process appears, one revoked there drops. TASK records never arrive from storage. Ids in
         * [revokedIds] (revoked or expired locally, G-1) are dropped even when a stale snapshot
         * still carries them, so a failed revoke persist can never fail open on refresh.
         */
        fun mergedGrants(
            current: List<GrantRecord>,
            persisted: List<GrantRecord>,
            revokedIds: Set<String> = emptySet(),
        ): List<GrantRecord> {
            return current.filter { it.span == GrantSpan.TASK } +
                persisted.filter { it.span != GrantSpan.TASK && it.id !in revokedIds }
        }

        fun decodePersisted(s: String): List<GrantRecord> {
            return runCatching { json.decodeFromString(serializer, s) }.getOrDefault(emptyList())
        }

        fun spanMs(span: GrantSpan): Long? {
            return when (span) {
                GrantSpan.TASK -> TASK_MAX_MS
                GrantSpan.HOUR -> HOUR_MS
                else -> null
            }
        }

        fun expired(
            record: GrantRecord,
            wallNow: Long,
            elapsedNow: Long,
        ): Boolean {
            val byWall = record.expiresAt != null && wallNow >= record.expiresAt
            val byMonotone =
                record.expiresElapsed != null && elapsedNow >= record.expiresElapsed &&
                    elapsedNow >= record.createdElapsed
            return byWall || byMonotone
        }

        fun sameKey(
            record: GrantRecord,
            span: GrantSpan,
            scope: TaskCalls.ApprovalScope,
            turnKey: String?,
        ): Boolean =
            when (span) {
                GrantSpan.TASK ->
                    record.span == GrantSpan.TASK && record.turnKey == turnKey &&
                        record.tool == scope.tool && record.pkg == scope.pkg &&
                        record.target == scope.target?.fingerprint
                GrantSpan.HOUR ->
                    record.span == GrantSpan.HOUR && record.pkg == scope.pkg && record.action == scope.action
                GrantSpan.ALWAYS ->
                    record.span == GrantSpan.ALWAYS && record.tool == scope.tool &&
                        record.pkg == scope.pkg && record.target == scope.target?.fingerprint
                GrantSpan.ONCE -> false
            }

        /** SHA-256 of the number's last ten digits: formatting cannot fork a recipient, a new number can. */
        fun fingerprint(raw: String): String {
            val digits = raw.filter(Char::isDigit).takeLast(RECIPIENT_DIGITS)
            val material = digits.ifEmpty { raw.trim().lowercase() }
            return MessageDigest.getInstance("SHA-256").digest(material.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }

        /** "+90 5** *** 42": enough for the user to recognize the recipient, never the raw number. */
        fun maskTarget(raw: String): String {
            val d = raw.filter(Char::isDigit)
            if (d.length < MIN_RECIPIENT_DIGITS) return "***"
            val head =
                if (d.startsWith("90") && d.length == RECIPIENT_DIGITS + PREFIX_DIGITS) {
                    "+90 ${d[PREFIX_DIGITS]}"
                } else {
                    "+${d.take(PREFIX_DIGITS)}*"
                }
            return "$head** *** ${d.takeLast(MASK_TAIL_DIGITS)}"
        }
    }
}

private fun auditGrantLine(
    record: GrantRecord,
    action: String,
    audit: (String) -> Unit,
) = audit(
    "grant id=${record.id} scope=${record.tool}/${record.pkg}/${record.targetMasked ?: "-"} " +
        "span=${record.span.name} action=$action",
)

private fun settleSweep(
    all: MutableList<GrantRecord>,
    revocations: MutableSet<String>,
    expired: List<GrantRecord>,
    audit: (String) -> Unit,
    onChange: (List<GrantRecord>) -> Unit,
) {
    if (expired.isEmpty()) return
    // Expired is revoked for good (G-1): tombstone before persisting the sweep.
    revocations += expired.map { it.id }
    expired.forEach { auditGrantLine(it, "EXPIRE", audit) }
    onChange(all.toList())
}

private fun sweepOf(
    all: MutableList<GrantRecord>,
    wallNow: Long,
    elapsedNow: Long,
): List<GrantRecord> {
    val expired = all.filter { ApprovalGrants.expired(it, wallNow, elapsedNow) }
    all.removeAll(expired)
    return expired
}

private fun rateGate(
    record: GrantRecord,
    scope: TaskCalls.ApprovalScope,
    now: Long,
): GrantAnswer {
    val limited =
        scope.action == ApprovalGrants.SEND_ACTION &&
            record.sends.count { now - it < ApprovalGrants.RATE_WINDOW_MS } >= ApprovalGrants.RATE_MAX
    return if (limited) GrantAnswer.RateLimited(record) else GrantAnswer.Answered(record)
}

/** Explicit grants in precedence order (ADR-0064 §5 rung 8): ALWAYS (recipient-bound) before HOUR (app+action). */
private fun explicitAnswer(
    all: List<GrantRecord>,
    scope: TaskCalls.ApprovalScope,
    now: Long,
): GrantAnswer {
    val always = all.firstOrNull { ApprovalGrants.sameKey(it, GrantSpan.ALWAYS, scope, turnKey = null) }
    val hour = all.firstOrNull { ApprovalGrants.sameKey(it, GrantSpan.HOUR, scope, turnKey = null) }
    val fingerprint = scope.target?.fingerprint
    val newRecipient =
        hour != null && scope.action == ApprovalGrants.SEND_ACTION && fingerprint != null &&
            fingerprint !in hour.contacted
    return when {
        !scope.eligibleKind() -> GrantAnswer.NoMatch
        always != null -> rateGate(always, scope, now)
        hour == null -> GrantAnswer.NoMatch
        newRecipient -> GrantAnswer.NewRecipient(hour)
        else -> rateGate(hour, scope, now)
    }
}
