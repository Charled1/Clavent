package dev.clavent.health

/**
 * A blood pressure is judged only by an upper-arm cuff (ADR-0113). What a watch shows is stored and shown, and stays
 * out of every average, range and doctor page. The cuff's number is typed in by hand, so a hand-made record is a cuff's.
 */
object Cuff {
    const val SOURCE = "cuff"

    fun by(source: String) = source.equals(HealthToday.MANUAL, ignoreCase = true) || source.equals(SOURCE, ignoreCase = true)
}

/** False only for a blood pressure that did not come from a cuff. */
val Measurement.judged: Boolean get() = metric != HealthMetric.BLOOD_PRESSURE || Cuff.by(source)
