package dev.clavent.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.clavent.R

/** The fixed sentences of ADR-0113's danger rule: no illness, no medicine, no guess. */
object DangerWords {
    /** What to do now. */
    fun title(
        m: HealthMetric,
        side: Int,
        stage: DangerStage,
    ): Int =
        when (stage) {
            DangerStage.USE_CUFF -> R.string.health_danger_cuff
            DangerStage.AGAIN ->
                when {
                    m == HealthMetric.SPO2 -> R.string.health_danger_oxygen_again
                    m == HealthMetric.GLUCOSE && side < 0 -> R.string.health_danger_sugar_low_again
                    m == HealthMetric.GLUCOSE -> R.string.health_danger_sugar_high_again
                    else -> R.string.health_danger_pressure_again
                }
            DangerStage.CALL ->
                when {
                    m == HealthMetric.SPO2 -> R.string.health_danger_oxygen_call
                    m == HealthMetric.GLUCOSE && side < 0 -> R.string.health_danger_sugar_low_call
                    m == HealthMetric.GLUCOSE -> R.string.health_danger_sugar_high_call
                    else -> R.string.health_danger_pressure_call
                }
        }

    /** The line that stands under every one of them. */
    fun signs(stage: DangerStage): Int = if (stage == DangerStage.CALL) R.string.health_danger_signs_now else R.string.health_danger_signs

    /** Opens the dialler with 112 in it; the call is the user's own tap. */
    fun dial(context: Context) {
        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$EMERGENCY")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(dial) }
    }

    const val EMERGENCY = "112"
}
