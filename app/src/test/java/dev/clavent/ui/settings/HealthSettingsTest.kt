package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.health.HealthMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** ADR-0045 (user decision 2026-12-05): Settings > Health holds a track and an auto switch for every metric. */
class HealthSettingsTest {
    @Test fun healthHasItsOwnPageUnderTheRest() {
        assertEquals(SettingsGroup.AREAS, SettingsPage.HEALTH.group)
        assertEquals(R.string.settings_health, SettingsPage.HEALTH.title)
    }

    @Test fun everyMetricHasALabelAndSearchFindsIt() {
        assertEquals(HealthMetric.entries.toSet(), HEALTH_METRIC_LABELS.keys)
        val items = SETTINGS_ITEMS[SettingsPage.HEALTH].orEmpty()
        HealthMetric.entries.forEach { assertTrue("$it not searchable", HEALTH_METRIC_LABELS.getValue(it) in items) }
        val texts = mapOf(HEALTH_METRIC_LABELS.getValue(HealthMetric.GLUCOSE) to "Kan şekeri")
        val hits = searchSettings("ŞEKER", { texts[it] ?: "-" }, Locale.forLanguageTag("tr"))
        assertEquals(listOf(SearchHit(SettingsPage.HEALTH, HEALTH_METRIC_LABELS.getValue(HealthMetric.GLUCOSE))), hits)
    }
}
