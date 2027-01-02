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
    private val versionOf: ((String) -> Long?)? = null,
) {
    private fun sensitive(pkg: String?) = DecisionRules.sensitive(pkg, appLabel(pkg))

    val demonstration = Demonstration()

    fun canDemonstrate(pkg: String) = on && !sensitive(pkg) && versionOf?.invoke(pkg) != null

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
        val recorded = recorder.finish(success) ?: return
        val lookup = versionOf
        val p =
            if (lookup == null) {
                recorded
            } else {
                val versions = recorded.steps.map { it.pkg ?: return }.distinct().associateWith { lookup(it) ?: return }
                recorded.copy(steps = recorded.steps.map { it.copy(packageVersion = versions[it.pkg]) })
            }
        if (!on) return
        val s = store()
        val all = s.all()
        val same = all.firstOrNull { it.sameSteps(p) }
        if (same != null) {
            // A turn just did these steps again: a suspended route earns another trial.
            val state = if (same.state == RouteState.SUSPENDED) RouteState.TRIAL else same.state
            s.upsert(same.copy(request = p.request, steps = p.steps, lastUsedAt = p.lastUsedAt, state = state))
            DiagLog.log("navpaths", "route refreshed, ${p.steps.size} steps")
            return
        }
        // A replacement after a failed replay has to be confirmed in the route list.
        val repair = all.any { it.pkg == p.pkg && it.request == p.request && it.state == RouteState.SUSPENDED }
        s.upsert(p.copy(state = if (repair) RouteState.SUSPENDED else RouteState.TRIAL))
        // all() is most recently used first: everything past the cap, counting the new one, goes.
        all.drop(MAX_ROUTES - 1).forEach { s.delete(it.id) }
        DiagLog.log("navpaths", "route saved, ${p.steps.size} steps")
    }

    private fun current(path: NavPath): Boolean {
        if (!on || path.steps.firstOrNull()?.pkg != path.pkg || path.state == RouteState.SUSPENDED) return false
        val versions = mutableMapOf<String, Long>()
        return path.steps.all { step ->
            val pkg = step.pkg ?: return false
            if (sensitive(pkg)) return false
            val lookup = versionOf ?: return@all true
            step.packageVersion != null && step.packageVersion == versions.getOrPut(pkg) { lookup(pkg) ?: return false }
        }
    }

    /** The saved routes the decision model may choose from for [message]. */
    suspend fun candidates(message: String): List<NavPath> {
        if (!on) return emptyList()
        return store().all().filter { it.fits(message) && current(it) }.take(DecisionRules.MAX_ROUTE_CANDIDATES)
    }

    suspend fun replay(path: NavPath): ReplayOutcome? {
        val r = replayer ?: return null
        if (!current(path) || store().all().none { it == path }) return null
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

    suspend fun deleteMap(pkg: String) {
        val s = store()
        for (route in s.all()) {
            if (route.steps.any { it.pkg == pkg && (it.screen != null || it.beforeScreen != null) }) {
                s.upsert(route.copy(steps = route.steps.map { if (it.pkg == pkg) it.copy(screen = null, beforeScreen = null) else it }))
            }
        }
    }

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
