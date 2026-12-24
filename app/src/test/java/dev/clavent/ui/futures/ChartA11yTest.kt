package dev.clavent.ui.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * P0-11: charts get a spoken summary and gain/loss is never colour alone. The formatters are pure
 * (localized templates are passed in), so they are pinned here exactly; the wiring checks follow the
 * source-test pattern of CockpitScreenTest/PoolViewsSourceTest because createComposeRule cannot host
 * ComponentActivity under Robolectric in this setup.
 */
class ChartA11yTest {
    private val miniLabels =
        MiniChartLabels(
            levels = "Entry %1\$s; stop %2\$s; take profit %3\$s",
            withTrend = "Entry %1\$s; stop %2\$s; take profit %3\$s; last trend %4\$s",
            trendUp = "up",
            trendDown = "down",
            trendFlat = "flat",
        )

    @Test fun miniChartSummary_names_the_levels_and_the_last_trend_up() {
        assertEquals(
            "Entry 100; stop 95; take profit 110; last trend up",
            miniChartSummary(100.0, 95.0, 110.0, listOf(90.0, 105.0), miniLabels),
        )
    }

    @Test fun miniChartSummary_names_the_last_trend_down_and_flat() {
        assertEquals(
            "Entry 100; stop 95; take profit 110; last trend down",
            miniChartSummary(100.0, 95.0, 110.0, listOf(105.0, 90.0), miniLabels),
        )
        assertEquals(
            "Entry 100; stop 95; take profit 110; last trend flat",
            miniChartSummary(100.0, 95.0, 110.0, listOf(100.0, 100.0), miniLabels),
        )
    }

    @Test fun miniChartSummary_without_a_path_names_only_the_levels() {
        val levels = "Entry 100; stop 95; take profit 110"
        assertEquals(levels, miniChartSummary(100.0, 95.0, 110.0, emptyList(), miniLabels))
        assertEquals(levels, miniChartSummary(100.0, 95.0, 110.0, listOf(42.0), miniLabels))
    }

    @Test fun radarCellDescription_names_the_stage_and_an_open_position() {
        val template = "%1\$s · %2\$s"
        assertEquals(
            "BTCUSDT · candidate",
            radarCellDescription("BTCUSDT", "candidate", false, "open position", template),
        )
        assertEquals(
            "BTCUSDT · candidate · open position",
            radarCellDescription("BTCUSDT", "candidate", true, "open position", template),
        )
    }

    @Test fun every_owned_canvas_carries_its_summary_and_a_non_colour_encoding() {
        val miniChart = File("src/main/java/dev/clavent/ui/futures/MiniChart.kt").readText()
        assertTrue(miniChart, miniChart.contains("miniChartSummary("))
        assertTrue(miniChart, miniChart.contains("contentDescription"))
        assertTrue(miniChart, miniChart.contains("dashPathEffect"))

        val views = File("src/main/java/dev/clavent/ui/futures/CockpitViews.kt").readText()
        assertTrue(views, views.contains("radarCellDescription("))
    }

    @Test fun chart_strings_match_in_both_languages_and_cover_the_code() {
        fun keys(dir: String) =
            Regex("""name="(cockpit_[a-z_]+)"""")
                .findAll(File("src/main/res/$dir/strings_cockpit.xml").readText())
                .map { it.groupValues[1] }
                .toSet()
        assertEquals(keys("values"), keys("values-tr"))
        val code =
            File("src/main/java/dev/clavent/ui/futures/MiniChart.kt").readText() +
                File("src/main/java/dev/clavent/ui/futures/CockpitViews.kt").readText()
        Regex("""R\.(?:string|plurals)\.(cockpit_[a-z_]+)""")
            .findAll(code)
            .map { it.groupValues[1] }
            .toSet()
            .forEach { assertTrue(it, it in keys("values")) }
    }

    private val progressLabels =
        ProgressChartLabels(
            empty = "Cumulative profit/loss chart: no data",
            summary =
                "Cumulative profit/loss chart: %1\$d trades, minimum %2\$s, maximum %3\$s, latest %4\$s, trend %5\$s",
            trendUp = "up",
            trendDown = "down",
            trendFlat = "flat",
        )

    @Test fun progressChartSummary_reports_count_min_max_latest_and_the_trend_up() {
        assertEquals(
            "Cumulative profit/loss chart: 2 trades, minimum -5.00, maximum +20.00, " +
                "latest +20.00, trend up",
            progressChartSummary(listOf(0.0, -5.0, 20.0), progressLabels, Locale.US),
        )
    }

    @Test fun progressChartSummary_reports_the_trend_down_and_flat() {
        assertEquals(
            "Cumulative profit/loss chart: 2 trades, minimum -3.00, maximum +12.00, " +
                "latest -3.00, trend down",
            progressChartSummary(listOf(0.0, 12.0, -3.0), progressLabels, Locale.US),
        )
        assertEquals(
            "Cumulative profit/loss chart: 2 trades, minimum 0.00, maximum +5.00, " +
                "latest 0.00, trend flat",
            progressChartSummary(listOf(0.0, 5.0, 0.0), progressLabels, Locale.US),
        )
    }

    @Test fun progressChartSummary_of_empty_data_says_there_is_no_data() {
        assertEquals(
            "Cumulative profit/loss chart: no data",
            progressChartSummary(emptyList(), progressLabels, Locale.US),
        )
        assertEquals(
            "Cumulative profit/loss chart: 0 trades, minimum 0.00, maximum 0.00, " +
                "latest 0.00, trend flat",
            progressChartSummary(listOf(0.0), progressLabels, Locale.US),
        )
    }

    @Test fun progressChartSummary_values_use_the_locale_separator() {
        assertEquals(
            "Cumulative profit/loss chart: 1 trades, minimum 0,00, maximum +20,00, " +
                "latest +20,00, trend up",
            progressChartSummary(listOf(0.0, 20.0), progressLabels, Locale.forLanguageTag("tr")),
        )
    }

    @Test fun lessons_chart_carries_its_summary_and_delete_is_a_full_touch_target() {
        val lessons =
            listOf("LessonsTab.kt", "LessonsChart.kt", "LessonsTables.kt").joinToString("") { name ->
                File("src/main/java/dev/clavent/ui/futures/$name").readText()
            }
        assertTrue(lessons, lessons.contains("progressChartSummary("))
        assertTrue(lessons, lessons.contains("contentDescription"))
        assertTrue(lessons, lessons.contains("R.string.futures_lessons_chart_summary"))
        assertTrue(lessons, lessons.contains("R.string.futures_lessons_chart_empty"))
        assertTrue(lessons, lessons.contains("R.string.futures_lessons_chart_kind"))
        assertTrue(lessons, lessons.contains("ProgressChart(kind"))
        val chartLabel = lessons.substringAfter("R.string.futures_lessons_chart_kind,").substringBefore("progressChartSummary(")
        assertTrue(chartLabel, chartLabel.contains("stringResource(tradeKindLabel(kind))"))
        assertTrue(lessons, lessons.contains("heightIn(min = Space.touch)"))
    }

    @Test fun lessons_chart_strings_exist_in_both_languages_with_all_placeholders() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings.xml").readText()
            listOf(
                "futures_lessons_chart_empty",
                "futures_lessons_chart_summary",
                "futures_lessons_chart_kind",
            ).forEach {
                assertTrue("$dir $it", xml.contains("name=\"$it\""))
            }
            val kindLine =
                xml.lineSequence().first { it.contains("name=\"futures_lessons_chart_kind\"") }
            listOf("%1\$s", "%2\$s").forEach {
                assertTrue("$dir $it", kindLine.contains(it))
            }
            val summaryLine =
                xml.lineSequence().first { it.contains("name=\"futures_lessons_chart_summary\"") }
            listOf("%1\$d", "%2\$s", "%3\$s", "%4\$s", "%5\$s").forEach {
                assertTrue("$dir $it", summaryLine.contains(it))
            }
        }
    }
}
