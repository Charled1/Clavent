package dev.clavent.navpaths

import dev.clavent.decision.Decision
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionRules
import dev.clavent.decision.on
import dev.clavent.diag.DiagLog

/**
 * Saved routes for the chat (İş 4b, ADR-0038): records each turn's taps, offers the stored ones to the decision
 * model and replays the chosen one. Off (decision model or its routes switch off) = nothing recorded or offered.
 * Logs carry counts and stop codes only, never labels or requests.
 */
class NavPaths(
    private val store: () -> NavPathStore,
    private val config: () -> DecisionConfig,
    private val appLabel: (String?) -> String?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun sensitive(pkg: String?) = DecisionRules.sensitive(pkg, appLabel(pkg))

    val recorder = NavRecorder(::sensitive, now)

    @Volatile private var replayer: NavReplayer? = null

    private val on get() = config().on(Decision.ROUTES)

    /** The app name shown to the user and the model for a route of [pkg]. */
    fun appName(pkg: String): String = appLabel(pkg) ?: pkg

    fun attach(replayer: NavReplayer) {
        this.replayer = replayer
    }

    fun beginTurn(request: String) {
        if (on) recorder.begin(request)
    }

    suspend fun endTurn(success: Boolean) {
        val p = recorder.finish(success) ?: return
        if (!on) return
        val s = store()
        val all = s.all()
        val same = all.firstOrNull { it.sameSteps(p) }
        if (same != null) {
            // A turn just did these steps again: a suspended route earns another trial.
            val state = if (same.state == RouteState.SUSPENDED) RouteState.TRIAL else same.state
            s.upsert(same.copy(request = p.request, lastUsedAt = p.lastUsedAt, state = state))
            DiagLog.log("navpaths", "route refreshed, ${p.steps.size} steps")
            return
        }
        s.upsert(p.copy(state = RouteState.TRIAL))
        // all() is most recently used first: everything past the cap, counting the new one, goes.
        all.drop(MAX_ROUTES - 1).forEach { s.delete(it.id) }
        DiagLog.log("navpaths", "route saved, ${p.steps.size} steps")
    }

    /** The saved routes the decision model may choose from for [message]. */
    suspend fun candidates(message: String): List<NavPath> {
        if (!on) return emptyList()
        return store().all().filterNot { sensitive(it.pkg) || it.state == RouteState.SUSPENDED || !it.fits(message) }.take(DecisionRules.MAX_ROUTE_CANDIDATES)
    }

    suspend fun replay(path: NavPath): ReplayOutcome? {
        val r = replayer ?: return null
        val o = r.replay(path)
        DiagLog.log("navpaths", "replay ${o.done}/${o.total} ${o.stop}")
        val state = stateAfter(path.state, o.stop)
        when {
            o.done > 0 -> store().upsert(path.copy(uses = path.uses + 1, lastUsedAt = now(), state = state))
            state != path.state -> store().upsert(path.copy(state = state))
        }
        return o
    }

    /** The user's own choice in Memory › Routes. */
    suspend fun setState(
        id: Long,
        state: RouteState,
    ) {
        val s = store()
        s.all().firstOrNull { it.id == id }?.let { s.upsert(it.copy(state = state)) }
    }

    suspend fun list(): List<NavPath> = store().all()

    suspend fun delete(id: Long) = store().delete(id)

    suspend fun deleteAll() = store().deleteAll()

    companion object {
        const val MAX_ROUTES = 200
    }
}

/** E9: a replay that got through makes a route ACTIVE; one that met another screen or a failing step SUSPENDS it. */
internal fun stateAfter(
    current: RouteState,
    stop: StopReason,
): RouteState =
    when (stop) {
        StopReason.END, StopReason.TYPING -> RouteState.ACTIVE
        StopReason.SCREEN_DIFFERS, StopReason.STEP_FAILED -> RouteState.SUSPENDED
        StopReason.NEEDS_APPROVAL, StopReason.LIMIT -> current
    }
