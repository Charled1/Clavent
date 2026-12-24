package dev.clavent.engine

/**
 * The backup model chain (ROADMAP 3b-1, P0): a route's primary model plus up to [MAX_BACKUP_ROUTES] backups, each a
 * full [DshRoute]. When the primary fails with a retryable model-side error the same turn is re-run once per backup,
 * in order. Pure decisions only — the chat layer ([decideFailover]) feeds it classified failures and turn facts, so
 * the table is unit-testable without an engine.
 *
 * [MAX_BACKUP_ROUTES] is how many backup models a route may carry.
 */
const val MAX_BACKUP_ROUTES = 2

/** Why a model-side failure may move the same turn to the next backup model. */
enum class FailoverReason { RATE_LIMIT, OVERLOADED, TIMEOUT_BEFORE_OUTPUT, AUTH }

/** Why a turn must not be re-run on a backup model. */
enum class FailoverBlock {
    NOT_RETRYABLE,
    USER_STOPPED,
    POLICY_REFUSED,
    LOOP_GUARD_STOP,
    TOOL_ALREADY_RAN,
    TOOL_ERROR,
    OUTPUT_BEFORE_TIMEOUT,
}

/** The failover verdict for one failed turn: [Retry] with the reason, or [Blocked] with why not. */
sealed interface FailoverDecision {
    data class Retry(val reason: FailoverReason) : FailoverDecision

    data class Blocked(val block: FailoverBlock) : FailoverDecision
}

/**
 * Everything the decision needs to know about the failed turn. [reason] is null when the failure is not a
 * retryable model-side one (a tool error, an unknown error, ...); the flags are the turn's own history.
 */
data class FailoverFacts(
    val reason: FailoverReason?,
    val userStopped: Boolean = false,
    val policyRefused: Boolean = false,
    val loopGuardStopped: Boolean = false,
    val toolError: Boolean = false,
    val toolAlreadyRan: Boolean = false,
    val producedOutput: Boolean = false,
)

/**
 * The decision table, in priority order: the user's stop and every side-effect risk win over any retryable reason.
 * A tool call that already ran in the turn blocks unconditionally — re-running the same prompt would execute it a
 * second time. A timeout is retryable only before any output; output alone does not block the other reasons.
 */
fun decideFailover(facts: FailoverFacts): FailoverDecision =
    when {
        facts.userStopped -> FailoverDecision.Blocked(FailoverBlock.USER_STOPPED)
        facts.policyRefused -> FailoverDecision.Blocked(FailoverBlock.POLICY_REFUSED)
        facts.loopGuardStopped -> FailoverDecision.Blocked(FailoverBlock.LOOP_GUARD_STOP)
        facts.toolAlreadyRan -> FailoverDecision.Blocked(FailoverBlock.TOOL_ALREADY_RAN)
        facts.toolError -> FailoverDecision.Blocked(FailoverBlock.TOOL_ERROR)
        facts.reason == null -> FailoverDecision.Blocked(FailoverBlock.NOT_RETRYABLE)
        facts.reason == FailoverReason.TIMEOUT_BEFORE_OUTPUT && facts.producedOutput ->
            FailoverDecision.Blocked(FailoverBlock.OUTPUT_BEFORE_TIMEOUT)
        else -> FailoverDecision.Retry(facts.reason)
    }

/**
 * The chain as it may be stored: blanks dropped, the primary and later duplicates removed (a route is its
 * provider/model — effort does not make a second copy), order kept, capped at [MAX_BACKUP_ROUTES].
 */
fun cleanBackupRoutes(
    primary: DshRoute?,
    routes: List<DshRoute>,
): List<DshRoute> =
    routes
        .filter { it.provider.isNotBlank() && it.model.isNotBlank() }
        .filter { primary == null || routeKey(it) != routeKey(primary) }
        .distinctBy(::routeKey)
        .take(MAX_BACKUP_ROUTES)

/**
 * The first backup still worth trying for [primary]: configured order, skipping routes already tried in this turn
 * and routes [usable] rejects (no provider entry, or no credential for a provider that needs one).
 */
fun nextBackup(
    primary: DshRoute?,
    configured: List<DshRoute>,
    tried: Set<DshRoute>,
    usable: (DshRoute) -> Boolean,
): DshRoute? =
    cleanBackupRoutes(primary, configured).firstOrNull { candidate ->
        candidate !in tried && routeKey(candidate) !in tried.mapTo(HashSet(), ::routeKey) && usable(candidate)
    }

/** A backup list as one preference value: one [SessionRouteCodec] line per route (see AppSettings). */
object BackupRoutesCodec {
    fun encode(routes: List<DshRoute>): String = routes.joinToString("\n") { SessionRouteCodec.encode(it) }

    fun decode(stored: String?): List<DshRoute> =
        cleanBackupRoutes(
            null,
            stored?.lines().orEmpty().mapNotNull { SessionRouteCodec.decode(it) },
        )
}
