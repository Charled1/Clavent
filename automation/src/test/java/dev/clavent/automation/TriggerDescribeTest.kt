package dev.clavent.automation

import dev.clavent.automation.R
import org.junit.Assert.assertEquals
import org.junit.Test

class TriggerDescribeTest {
    private val fake: (Int, List<Any>) -> String = { id, a -> "$id$a" }

    @Test fun daily() = assertEquals("${R.string.trigger_daily}[08:00]", Trigger("daily", time = "08:00").describe(fake))

    @Test fun interval() = assertEquals("${R.string.trigger_interval}[120]", Trigger("interval", minutes = 120).describe(fake))

    @Test fun notification_with_filters() =
        assertEquals(
            "${R.string.trigger_notification}[com.bank · \"fatura\"]",
            Trigger("notification", packageName = "com.bank", contains = "fatura").describe(fake),
        )

    @Test fun notification_any() =
        assertEquals(
            "${R.string.trigger_notification}[${R.string.trigger_notification_any}[]]",
            Trigger("notification").describe(fake),
        )

    @Test fun manual() = assertEquals("${R.string.trigger_manual}[]", Trigger("manual").describe(fake))

    @Test fun daily_without_time() =
        assertEquals(
            "${R.string.trigger_daily}[${R.string.trigger_unknown}[]]",
            Trigger("daily").describe(fake),
        )
}
