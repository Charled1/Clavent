package dev.clavent.health

import java.time.ZoneId

/** One tracked metric on the Today tab: its latest reading (any time) and the readings of the last seven days. */
data class MetricDay(
    val metric: HealthMetric,
    val latest: Measurement?,
    val week: List<Measurement>,
)

/** ADR-0045 slice 1: what the Today tab, the water tile and the home sentence read. Numbers only, no interpretation. */
object HealthToday {
    const val WEEK_MS = 7 * 86_400_000L
    const val GLASS_ML = 250.0

    /** Tracked metrics in [HealthMetric] order. */
    suspend fun read(
        repo: HealthRepo,
        prefs: HealthPrefs,
        now: Long,
        zone: ZoneId,
    ): List<MetricDay> =
        HealthMetric.entries.filter(prefs::tracked).map { m ->
            MetricDay(m, repo.latest(m), repo.between(m, now - WEEK_MS, now))
        }

    /** Today's number by the rule of [HealthDay]; 0 without a reading today. */
    fun todayTotal(
        readings: List<Measurement>,
        now: Long,
        zone: ZoneId,
    ): Double = HealthDay.byDay(readings, zone)[HealthDay.of(now, zone)] ?: 0.0

    /**
     * One glass from the water tile. Two taps in the same minute would be one slot (the same-slot rule), so the second
     * adds to the first instead of replacing it.
     */
    suspend fun addWater(
        repo: HealthRepo,
        now: Long,
        zone: ZoneId,
        ml: Double = GLASS_ML,
        source: String = MANUAL,
    ) {
        val start = now / MINUTE_MS * MINUTE_MS
        val same = repo.between(HealthMetric.WATER, start, start + MINUTE_MS - 1).firstOrNull { it.source.equals(source, ignoreCase = true) }
        repo.upsert(Measurement(metric = HealthMetric.WATER, takenAt = now, reading = Reading((same?.reading?.v1 ?: 0.0) + ml), source = source))
    }

    fun bmi(
        weightKg: Double?,
        heightCm: Double?,
    ): Double? {
        if (weightKg == null || heightCm == null || heightCm <= 0) return null
        val m = heightCm / 100
        return weightKg / (m * m)
    }

    /** "128/82" when blood pressure is tracked and was measured today, else null (the part drops out of the sentence). */
    suspend fun homePressure(
        repo: HealthRepo,
        prefs: HealthPrefs,
        now: Long,
        zone: ZoneId,
    ): String? {
        if (!prefs.tracked(HealthMetric.BLOOD_PRESSURE)) return null
        val last = repo.latest(HealthMetric.BLOOD_PRESSURE) ?: return null
        if (HealthDay.of(last.takenAt, zone) != HealthDay.of(now, zone)) return null
        return HealthFormat.value(HealthMetric.BLOOD_PRESSURE, last.reading)
    }

    const val MANUAL = "manual"
}
