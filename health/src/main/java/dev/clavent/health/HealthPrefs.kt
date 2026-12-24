package dev.clavent.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Per-metric switches (ADR-0045, user decision 2026-12-05): "track" (off = the metric does not exist for the screen and
 * Clavent; records are refused) and "auto" (off = health_record asks before saving). Defaults: tracked, auto.
 */
interface HealthPrefs {
    fun tracked(m: HealthMetric): Boolean

    fun auto(m: HealthMetric): Boolean

    fun setTracked(
        m: HealthMetric,
        on: Boolean,
    )

    fun setAuto(
        m: HealthMetric,
        on: Boolean,
    )

    /** The user's own alert limits for [m]; both null (the default) means no alert. */
    fun limits(m: HealthMetric): Limits

    fun setLimits(
        m: HealthMetric,
        limits: Limits,
    )

    /** The goal the user accepted for [m] (water ml, steps, sleep minutes); null = none. */
    fun goal(m: HealthMetric): Double?

    /** Clavent's suggestion waiting on Today; null = none. */
    fun proposal(m: HealthMetric): Double?

    fun setProposal(
        m: HealthMetric,
        value: Double?,
    )

    /** The user accepted [value] (maybe changed): it becomes the goal and the proposal goes. */
    fun accept(
        m: HealthMetric,
        value: Double,
    )

    /** The phone asks about water by itself (ADR-0099); on until the user turns it off. */
    fun waterAsk(): Boolean

    fun setWaterAsk(on: Boolean)

    /** Ticks when a switch changes. */
    val version: StateFlow<Int>
}

open class MemoryHealthPrefs : HealthPrefs {
    private val off = mutableSetOf<String>()
    private val _version = MutableStateFlow(0)
    override val version: StateFlow<Int> = _version

    override fun tracked(m: HealthMetric) = "track:${m.key}" !in off

    override fun auto(m: HealthMetric) = "auto:${m.key}" !in off

    override fun setTracked(
        m: HealthMetric,
        on: Boolean,
    ) = flip("track:${m.key}", on)

    override fun setAuto(
        m: HealthMetric,
        on: Boolean,
    ) = flip("auto:${m.key}", on)

    override fun waterAsk() = "water_ask" !in off

    override fun setWaterAsk(on: Boolean) = flip("water_ask", on)

    private val limits = mutableMapOf<HealthMetric, Limits>()

    override fun limits(m: HealthMetric) = limits[m] ?: Limits(null, null)

    override fun setLimits(
        m: HealthMetric,
        limits: Limits,
    ) {
        this.limits[m] = limits
        _version.value++
    }

    private val goals = mutableMapOf<HealthMetric, Double>()
    private val proposals = mutableMapOf<HealthMetric, Double>()

    override fun goal(m: HealthMetric) = goals[m]

    override fun proposal(m: HealthMetric) = proposals[m]

    override fun setProposal(
        m: HealthMetric,
        value: Double?,
    ) {
        if (value == null) proposals.remove(m) else proposals[m] = value
        _version.value++
    }

    override fun accept(
        m: HealthMetric,
        value: Double,
    ) {
        goals[m] = value
        proposals.remove(m)
        _version.value++
    }

    private fun flip(
        k: String,
        on: Boolean,
    ) {
        if (on) off.remove(k) else off.add(k)
        _version.value++
    }
}

/** The phone's switches, in their own preferences file. */
class SharedHealthPrefs(context: Context) : HealthPrefs {
    private val prefs = context.getSharedPreferences("health", Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    override val version: StateFlow<Int> = _version

    override fun tracked(m: HealthMetric) = prefs.getBoolean("track_${m.key}", true)

    override fun auto(m: HealthMetric) = prefs.getBoolean("auto_${m.key}", true)

    override fun setTracked(
        m: HealthMetric,
        on: Boolean,
    ) = put("track_${m.key}", on)

    override fun setAuto(
        m: HealthMetric,
        on: Boolean,
    ) = put("auto_${m.key}", on)

    override fun waterAsk() = prefs.getBoolean("water_ask", true)

    override fun setWaterAsk(on: Boolean) = put("water_ask", on)

    override fun limits(m: HealthMetric) =
        Limits(
            prefs.getString("low_${m.key}", null)?.toDoubleOrNull(),
            prefs.getString("high_${m.key}", null)?.toDoubleOrNull(),
        )

    override fun setLimits(
        m: HealthMetric,
        limits: Limits,
    ) {
        prefs.edit().putString("low_${m.key}", limits.low?.toString()).putString("high_${m.key}", limits.high?.toString()).apply()
        _version.value++
    }

    override fun goal(m: HealthMetric) = prefs.getString("goal_${m.key}", null)?.toDoubleOrNull()

    override fun proposal(m: HealthMetric) = prefs.getString("proposal_${m.key}", null)?.toDoubleOrNull()

    override fun setProposal(
        m: HealthMetric,
        value: Double?,
    ) {
        prefs.edit().putString("proposal_${m.key}", value?.toString()).apply()
        _version.value++
    }

    override fun accept(
        m: HealthMetric,
        value: Double,
    ) {
        prefs.edit().putString("goal_${m.key}", value.toString()).remove("proposal_${m.key}").apply()
        _version.value++
    }

    private fun put(
        k: String,
        on: Boolean,
    ) {
        prefs.edit().putBoolean(k, on).apply()
        _version.value++
    }
}
