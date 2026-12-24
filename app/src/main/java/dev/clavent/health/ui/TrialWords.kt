package dev.clavent.health.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.clavent.R
import dev.clavent.health.HealthMetric
import dev.clavent.health.TrialOutcome
import dev.clavent.health.TrialSetup
import dev.clavent.health.TrialTopic
import dev.clavent.signal.Pairing
import java.text.NumberFormat
import java.time.LocalTime

/** "23:30", "30" or "1,5" litres; the sentences around it never bend to it. */
internal fun trialValue(
    c: Context,
    topic: TrialTopic,
    value: Int,
): String =
    when {
        topic.clock -> LocalTime.ofSecondOfDay(value * 60L).toString()
        topic == TrialTopic.WATER -> NumberFormat.getInstance(c.resources.configuration.locales[0]).format(value / 1_000.0)
        else -> value.toString()
    }

/** What to do now, in one sentence; [on] false: this week goes as before. */
internal fun trialCue(
    c: Context,
    s: TrialSetup,
    on: Boolean,
): String {
    val id =
        when (s.topic) {
            TrialTopic.BEDTIME -> R.string.trial_cue_bedtime
            TrialTopic.WALK -> R.string.trial_cue_walk
            TrialTopic.WATER -> R.string.trial_cue_water
            TrialTopic.COFFEE -> R.string.trial_cue_coffee
        }
    return if (on) c.getString(id, trialValue(c, s.topic, s.value)) else c.getString(R.string.trial_cue_as_before)
}

/** The changed habit as a name: "30 minutes of walking in the evening". */
internal fun trialName(
    c: Context,
    s: TrialSetup,
): String {
    val id =
        when (s.topic) {
            TrialTopic.BEDTIME -> R.string.trial_name_bedtime
            TrialTopic.WALK -> R.string.trial_name_walk
            TrialTopic.WATER -> R.string.trial_name_water
            TrialTopic.COFFEE -> R.string.trial_name_coffee
        }
    return c.getString(id, trialValue(c, s.topic, s.value))
}

/** A difference with its unit: "8 mmHg", "35 dakika". */
internal fun trialAmount(
    c: Context,
    outcome: TrialOutcome,
    v: Double,
): String {
    val n = Math.round(v).toInt()
    return when (outcome) {
        TrialOutcome.PRESSURE -> "$n ${HealthMetric.BLOOD_PRESSURE.unit}"
        TrialOutcome.PULSE -> c.getString(R.string.trial_beats, n)
        TrialOutcome.SLEEP -> c.getString(R.string.trial_minutes, n)
    }
}

internal fun trialLooksAt(s: TrialSetup): Int =
    when (s.outcome) {
        TrialOutcome.PRESSURE -> if (s.evening) R.string.trial_of_evening_pressure else R.string.trial_of_morning_pressure
        TrialOutcome.PULSE -> R.string.trial_of_pulse
        TrialOutcome.SLEEP -> R.string.trial_of_sleep
    }

/** The trial a found pair asks for; null when the pair is about something nobody can switch on and off. */
internal fun trialOf(p: Pairing): TrialSetup? {
    val topic =
        when (p.cause) {
            HealthMetric.SLEEP.key -> TrialTopic.BEDTIME
            HealthMetric.STEPS.key -> TrialTopic.WALK
            HealthMetric.WATER.key -> TrialTopic.WATER
            else -> null
        }
    val outcome = TrialOutcome.entries.firstOrNull { it.metric.key == p.effect }
    return if (topic == null || outcome == null) null else TrialSetup(topic, outcome = outcome)
}

@Composable
internal fun words(read: (Context) -> String): String = read(LocalContext.current)
