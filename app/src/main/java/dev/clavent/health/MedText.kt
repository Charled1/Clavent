package dev.clavent.health

import android.content.Context
import dev.clavent.R
import java.time.format.TextStyle

/** The rhythm in the user's language; [MedFrequency.text] is what the tools and the database write. */
internal fun rhythm(
    c: Context,
    f: MedFrequency,
): String =
    when (f) {
        MedFrequency.Daily -> c.getString(R.string.health_med_daily)
        is MedFrequency.Days -> f.days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, c.resources.configuration.locales[0]) }
        is MedFrequency.EveryNDays -> if (f.n == 1) c.getString(R.string.health_med_daily) else c.resources.getQuantityString(R.plurals.health_med_every, f.n, f.n)
    }
