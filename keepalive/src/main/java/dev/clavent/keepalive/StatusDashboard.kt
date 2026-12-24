package dev.clavent.keepalive

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the status notification can show, already formatted; null = not known now (Gece tasarımı B). */
data class DashFacts(
    val match: String? = null,
    val pressure: String? = null,
    val spendLeft: String? = null,
    val mainMoney: String? = null,
    val futures: String? = null,
)

/** Settings › Notifications: which lines the status notification shows, and whether amounts hide while locked. */
data class DashPrefs(
    val match: Boolean = true,
    val health: Boolean = true,
    val spend: Boolean = true,
    val money: Boolean = true,
    val futures: Boolean = true,
    val hideLocked: Boolean = false,
)

enum class DashKind { MATCH, HEALTH, SPEND, MONEY, FUTURES }

data class DashLine(val kind: DashKind, val value: String)

object StatusDashboard {
    /** The one ongoing notification Clavent's own services share (phone-mcp and the engine; Shizuku's is its own). */
    const val NOTIFICATION_ID = 1

    const val MASK = "••••"

    /** The lines to show, in a fixed order; [masked] hides every number but the match (lock screen). */
    fun lines(
        f: DashFacts,
        p: DashPrefs,
        masked: Boolean,
    ): List<DashLine> =
        listOfNotNull(
            f.match?.takeIf { p.match }?.let { DashLine(DashKind.MATCH, it) },
            f.pressure?.takeIf { p.health }?.let { DashLine(DashKind.HEALTH, if (masked) MASK else it) },
            f.spendLeft?.takeIf { p.spend }?.let { DashLine(DashKind.SPEND, if (masked) MASK else it) },
            f.mainMoney?.takeIf { p.money }?.let { DashLine(DashKind.MONEY, if (masked) MASK else it) },
            f.futures?.takeIf { p.futures }?.let { DashLine(DashKind.FUTURES, if (masked) MASK else it) },
        )

    /** A separate lock-screen version exists only when the user hides amounts while locked. */
    fun needsPublic(p: DashPrefs): Boolean = p.hideLocked

    /** Open positions as [format] (count, summed open result or null when none is known); null with none open. */
    fun futures(
        pnls: List<Double?>,
        format: (Int, Double?) -> String,
    ): String? {
        if (pnls.isEmpty()) return null
        val known = pnls.filterNotNull()
        return format(pnls.size, if (known.isEmpty()) null else known.sum())
    }
}

/** Stored [DashPrefs]; [changes] ticks on every write so the notification redraws at once. */
class DashPrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("status_dash", Context.MODE_PRIVATE)
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    fun get(): DashPrefs =
        DashPrefs(
            match = prefs.getBoolean(MATCH, true),
            health = prefs.getBoolean(HEALTH, true),
            spend = prefs.getBoolean(SPEND, true),
            money = prefs.getBoolean(MONEY, true),
            futures = prefs.getBoolean(FUTURES, true),
            hideLocked = prefs.getBoolean(HIDE_LOCKED, false),
        )

    fun set(
        key: String,
        on: Boolean,
    ) {
        prefs.edit().putBoolean(key, on).apply()
        _changes.value++
    }

    companion object {
        const val MATCH = "match"
        const val HEALTH = "health"
        const val SPEND = "spend"
        const val MONEY = "money"
        const val FUTURES = "futures"
        const val HIDE_LOCKED = "hide_locked"
    }
}
