package dev.clavent.health.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.CuffWeek
import dev.clavent.health.DoctorSheet
import dev.clavent.health.DoctorSummary
import dev.clavent.health.DoseLog
import dev.clavent.health.DoseStatus
import dev.clavent.health.EntryType
import dev.clavent.health.HealthEntry
import dev.clavent.health.HealthMetric
import dev.clavent.health.InMemoryHealthBook
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.LabAnswers
import dev.clavent.health.LabHistory
import dev.clavent.health.LabParse
import dev.clavent.health.LabRow
import dev.clavent.health.Measurement
import dev.clavent.health.Med
import dev.clavent.health.MedFrequency
import dev.clavent.health.MedKind
import dev.clavent.health.MemoryHealthPrefs
import dev.clavent.health.MemoryWeekStore
import dev.clavent.health.Reading
import dev.clavent.health.SheetPart
import dev.clavent.health.WeekAsk
import dev.clavent.health.WeekDesk
import dev.clavent.health.WeekMemory
import dev.clavent.health.WeekNotifier
import dev.clavent.health.WeekPlan
import dev.clavent.health.WeekState
import dev.clavent.health.rhythm
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0113 slice 3 on the screen: the measuring week, a test's years and the page for the doctor. Made-up values. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w411dp-h2400dp-mdpi", application = ScreenshotTestApplication::class)
class WeekAndLabScreensTest {
    private val screen = ComposeRenderHarness()
    private val zone = ZoneId.of("Europe/Istanbul")
    private val start = LocalDate.of(2026, 12, 17)

    @After fun tearDown() = screen.dispose()

    private fun at(
        day: LocalDate,
        hour: Int,
        minute: Int = 0,
    ) = day.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private val values = listOf(131 to 127, 127 to 125, 134 to 128, 125 to 122, 129 to 126, 123 to 121, 132 to 0)

    private fun rows(days: Int = 7) =
        values.take(days).flatMapIndexed { i, (m, e) ->
            val day = start.plusDays(i.toLong())
            listOf(at(day, 8) to m, at(day, 8, 2) to m, at(day, 21) to e, at(day, 21, 2) to e).filter { it.second > 0 }
        }.map { (t, v) -> Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = t, reading = Reading(v.toDouble(), v - 45.0), source = "manual") }

    private fun state(
        today: LocalDate,
        rows: List<Measurement>,
        memory: WeekMemory = WeekMemory(start = start),
    ) = WeekState(memory, today, CuffWeek.of(start, rows, zone))

    private fun shoot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(
                Modifier.background(Cp.colors.bgBase).width(411.dp).padding(horizontal = Space.page, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) { content() }
        }
    }

    @Test fun weeks() =
        shoot("health-week") {
            WeekAskCard(WeekAsk.Measure(3, true, 0)) {}
            WeekSection(WeekState(WeekMemory(), start, null), false, WeekActions())
            val partly = rows(3).filter { it.takenAt < at(start.plusDays(2), 20) } - rows(2).last() - rows(1).take(2).toSet()
            WeekSection(state(start.plusDays(2), partly), true, WeekActions())
            val plan = WeekMemory(WeekPlan(everyDays = 14), before = WeekPlan(), start = start)
            WeekSection(state(start.plusDays(9), rows(), plan), false, WeekActions())
        }

    @Test fun weeksLight() = shoot("health-week-light", AppSettings.Theme.LIGHT) { WeekSection(state(start.plusDays(3), rows(3)), false, WeekActions()) }

    private fun lab(
        day: String,
        test: String,
        value: String,
        range: String = "20-50",
        source: String = "Merkez Lab",
        unit: String = "ng/mL",
    ) = LabParse.result(LabRow(test, value, unit, range, false), at(LocalDate.parse(day), 12), source)

    private val vitaminD =
        listOf(
            lab("2021-03-10", "D vitamini", "14"),
            lab("2022-09-10", "D vitamini", "31"),
            lab("2023-02-10", "D vitamini", "17"),
            lab("2024-08-10", "D vitamini", "34", "30-100", "Şehir Lab"),
            lab("2025-01-10", "D vitamini", "19", "30-100", "Şehir Lab"),
            lab("2026-11-14", "D vitamini", "24", "30-100", "Şehir Lab"),
        )

    private val line = LabHistory.lines(vitaminD).single()
    private val season = "D vitamini: kış ve yaz farkı benim için önemli mi?"

    @Test fun labDark() = shoot("health-lab-dark") { LabBody(line, zone, listOf(season), { _, _ -> }, {}) }

    @Test fun labLight() = shoot("health-lab-light", AppSettings.Theme.LIGHT) { LabBody(line, zone, emptyList(), { _, _ -> }, {}) }

    @Test fun labList() =
        shoot("health-lab-list") {
            val more = listOf(lab("2026-11-14", "Ferritin", "41", "15-150"), lab("2025-01-10", "Ferritin serum", "38", "15-150"), lab("2026-11-14", "HBsAg", "negatif", "", unit = ""))
            LabLines(vitaminD + more, LabAnswers(), zone, {}, {})
            LabBody(LabHistory.lines(more.take(1)).single(), zone, emptyList(), { _, _ -> }, {})
        }

    @Test fun `the page says how the last result sits in both ranges`() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        val page = screen.render { LabBody(line, zone, emptyList(), { q, on -> asked += q to on }, {}) }
        screen.assertTextShown(page, "5 yılda 6 sonuç. Kışın alınanlar hep daha düşük.")
        screen.assertTextShown(
            page,
            "Koyu alan, her laboratuvarın kendi yazdığı aralık. 24, laboratuvarın yazdığı 30-100 aralığının altında. " +
                "Önceki laboratuvarın aralığı 20-50 idi; aynı sayı orada başka yere düşüyor.",
        )
        screen.type(page, "Kendi sorun", "Damlayı bırakayım mı?")
        screen.click(page, "Soru ekle")
        assertEquals(listOf("Damlayı bırakayım mı?" to true), asked)
    }

    private fun sheet(): DoctorSheet =
        runBlocking {
            val now = at(start.plusDays(7), 10)
            val repo = InMemoryHealthRepo().apply { rows().forEach { upsert(it) } }
            val book =
                InMemoryHealthBook().apply {
                    val med =
                        saveMed(
                            Med(
                                kind = MedKind.SUPPLEMENT,
                                name = "D3 damla",
                                dose = "1000 IU",
                                frequency = MedFrequency.Daily,
                                times = listOf(LocalTime.of(9, 0)),
                                start = start,
                            ),
                        )
                    logDose(DoseLog(medId = med, dueAt = at(start, 9), status = DoseStatus.TAKEN, at = at(start, 9)))
                    // Older than three months, but its last value lies outside the range.
                    saveLabs(vitaminD.map { if (it.value == 24.0) it.copy(takenAt = at(LocalDate.of(2026, 6, 1), 12)) else it })
                    saveEntry(HealthEntry(type = EntryType.QUESTION, at = now, title = season))
                }
            val s = DoctorSummary.build(repo, book, MemoryHealthPrefs(), now, zone, start)
            val mornings = (1..30).map { Measurement(metric = HealthMetric.PULSE, takenAt = at(start.minusDays(it.toLong()), 8), reading = Reading(60.0 + it % 9), source = "FitCloud") }
            DoctorSheet.of(ApplicationProvider.getApplicationContext(), s, listOf(normalOf(HealthMetric.PULSE, mornings, now, zone)!!), zone)
        }

    @Test fun doctorPage() = shoot("health-doctor") { Column { DoctorBody(sheet(), false) {} } }

    @Test fun `a medicine's rhythm is written in the user's language`() {
        val c = ApplicationProvider.getApplicationContext<Context>()
        val days = MedFrequency.Days(setOf(java.time.DayOfWeek.THURSDAY, java.time.DayOfWeek.MONDAY))
        assertEquals(listOf("her gün", "Pzt, Per", "3 günde bir"), listOf(MedFrequency.Daily, days, MedFrequency.EveryNDays(3)).map { rhythm(c, it) })
        assertTrue(sheet().sections.single { it.part == SheetPart.MEDS }.lines.single().contains("her gün 09:00"))
    }

    @Test fun `the table leaves the first day out of the average, and an old low lab is not lost`() {
        val s = sheet()
        val table = s.sections.single { it.part == SheetPart.WEEK }.table
        // Mornings 127, 134, 125, 129, 123, 132; evenings without the missing last one.
        assertEquals(listOf("Ortalama", "128/83", "124/79"), table.last().cells)
        assertTrue(table[1].faint)
        assertEquals("ölçülmedi", table[7].cells[2])
        val labs = s.sections.single { it.part == SheetPart.LABS }.lines
        assertEquals(1, labs.size)
        assertTrue(labs.single(), labs.single().startsWith("D vitamini 24 ng/mL") && labs.single().endsWith("30-100, aralığın altında"))
    }

    @Test fun `a part that is left out is not shared`() {
        val shared = mutableListOf<DoctorSheet>()
        val page = screen.render { Column { DoctorBody(sheet().without(SheetPart.entries.toSet() - SheetPart.QUESTIONS - SheetPart.MEDS), false) { shared += it } } }
        screen.click(page, "Bölüm çıkar")
        screen.click(page, "Çıkar")
        screen.assertTextShown(page, "Sayfadan çıkardıkların")
        screen.click(page, "Paylaş")
        assertEquals(listOf(SheetPart.QUESTIONS), shared.single().sections.map { it.part })
    }

    @Test fun `the reminder shows no value, on the lock screen not even what it is about`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val desk = WeekDesk(InMemoryHealthRepo(), MemoryHealthPrefs(), MemoryWeekStore(), { at(start, 9) }, zone)
        val n = WeekNotifier(context, desk).notification(WeekAsk.Measure(3, true, 1))
        assertEquals("Akşam ölçümü zamanı", n.extras.getCharSequence("android.title").toString())
        val public = n.publicVersion.extras.getCharSequence("android.title").toString()
        assertEquals("Sağlık", public)
        assertFalse("ölçüm" in public)
        val offer = WeekNotifier(context, desk).notification(WeekAsk.Offer)
        assertEquals(listOf("Başlat", "Sonra"), offer.actions.map { it.title.toString() })
    }
}
