package dev.clavent.health

import java.util.Locale

/** ADR-0045: the measurements the health area knows. [key] is what the tools and settings use. */
enum class HealthMetric(
    val key: String,
    val unit: String,
) {
    BLOOD_PRESSURE("blood_pressure", "mmHg"),
    PULSE("pulse", "bpm"),
    SPO2("spo2", "%"),
    GLUCOSE("glucose", "mg/dL"),
    WEIGHT("weight", "kg"),
    HEIGHT("height", "cm"),
    WATER("water", "ml"),
    STEPS("steps", "steps"),
    SLEEP("sleep", "min"),
    ;

    companion object {
        fun byKey(key: String?): HealthMetric? = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }

        val KEYS: List<String> = entries.map { it.key }
    }
}

/** One reading: [v1] (systolic for blood pressure, minutes for sleep), [v2] diastolic, [quality] sleep quality 0–100. */
data class Reading(
    val v1: Double,
    val v2: Double? = null,
    val quality: Int? = null,
)

/** A stored reading. [takenAt] epoch millis; [source] where it came from ("FitCloud", "manual", "morning task"); see [Cuff]. */
data class Measurement(
    val id: Long = 0,
    val metric: HealthMetric,
    val takenAt: Long,
    val reading: Reading,
    val source: String,
    val note: String? = null,
    /** False while saving a device's reading whose own time nobody gave; not stored. */
    val timeKnown: Boolean = true,
)

/** Text → [Reading], with the plausible range of each metric (a typo is refused, not stored). */
object HealthParse {
    private val RANGES =
        mapOf(
            HealthMetric.PULSE to 25.0..250.0,
            HealthMetric.SPO2 to 50.0..100.0,
            HealthMetric.GLUCOSE to 20.0..600.0,
            HealthMetric.WEIGHT to 20.0..400.0,
            HealthMetric.HEIGHT to 50.0..250.0,
            HealthMetric.WATER to 50.0..5000.0,
            HealthMetric.STEPS to 0.0..100_000.0,
            HealthMetric.SLEEP to 0.0..1440.0,
        )
    private val SYSTOLIC = 60.0..260.0
    private val DIASTOLIC = 30.0..160.0

    fun reading(
        metric: HealthMetric,
        value: String,
        quality: Int? = null,
    ): Result<Reading> =
        runCatching {
            if (quality != null && quality !in 0..100) throw IllegalArgumentException("sleep quality must be 0-100")
            when (metric) {
                HealthMetric.BLOOD_PRESSURE -> bloodPressure(value)
                HealthMetric.SLEEP -> Reading(inRange(metric, sleepMinutes(value)), quality = quality)
                else -> Reading(inRange(metric, number(value)))
            }
        }

    private fun bloodPressure(value: String): Reading {
        val parts = value.split('/', '-').map { it.trim() }
        if (parts.size != 2) throw IllegalArgumentException("blood pressure must be systolic/diastolic, e.g. 128/82")
        var sys = number(parts[0])
        var dia = number(parts[1])
        // "13/8" is how the readings are said in Turkish: 130/80.
        if (sys < 30) sys *= 10
        if (dia < 20) dia *= 10
        if (sys !in SYSTOLIC || dia !in DIASTOLIC) throw IllegalArgumentException("blood pressure $value is out of range")
        if (sys <= dia) throw IllegalArgumentException("systolic must be higher than diastolic")
        return Reading(sys, dia)
    }

    private fun sleepMinutes(value: String): Double {
        val t = value.trim()
        val hm = Regex("""(\d{1,2})[:.h]\s*(\d{1,2})""").matchEntire(t)
        if (hm != null) {
            val (h, m) = hm.destructured
            if (m.toInt() >= 60) throw IllegalArgumentException("sleep $value is out of range")
            return h.toDouble() * 60 + m.toDouble()
        }
        return number(t)
    }

    private fun number(value: String): Double {
        val cleaned = value.trim().replace("%", "").replace(Regex("""[a-zA-Z/ ]+$"""), "").trim().replace(',', '.')
        return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("\"$value\" is not a number")
    }

    private fun inRange(
        metric: HealthMetric,
        v: Double,
    ): Double {
        val range = RANGES.getValue(metric)
        if (v !in range) throw IllegalArgumentException("${metric.key} $v is out of range (${fmt(range.start)}-${fmt(range.endInclusive)})")
        return v
    }

    internal fun fmt(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else String.format(Locale.ROOT, "%.1f", v)
}

/** How a reading reads in tool results (model-facing, English like every tool text). */
object HealthFormat {
    fun reading(
        metric: HealthMetric,
        r: Reading,
    ): String =
        when (metric) {
            HealthMetric.BLOOD_PRESSURE -> "${HealthParse.fmt(r.v1)}/${HealthParse.fmt(r.v2 ?: 0.0)} ${metric.unit}"
            HealthMetric.SLEEP -> {
                val m = r.v1.toInt()
                "%d:%02d".format(java.util.Locale.ROOT, m / 60, m % 60) + (r.quality?.let { " (quality $it)" } ?: "")
            }
            else -> "${HealthParse.fmt(r.v1)} ${metric.unit}"
        }

    /** The number alone, for screens that show the unit apart: "128/82", "5:35", "97", "81.4". */
    fun value(
        metric: HealthMetric,
        r: Reading,
    ): String =
        when (metric) {
            HealthMetric.BLOOD_PRESSURE -> "${HealthParse.fmt(r.v1)}/${HealthParse.fmt(r.v2 ?: 0.0)}"
            HealthMetric.SLEEP -> r.v1.toInt().let { "%d:%02d".format(java.util.Locale.ROOT, it / 60, it % 60) }
            else -> HealthParse.fmt(r.v1)
        }
}
