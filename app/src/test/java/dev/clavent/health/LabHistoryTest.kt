package dev.clavent.health

import dev.clavent.health.ui.labScale
import dev.clavent.health.ui.rangeSpans
import dev.clavent.health.ui.yearsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0113 slice 3: the same test over the years, each result against its own laboratory's range. */
class LabHistoryTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private var id = 0L

    private fun lab(
        day: String,
        test: String,
        value: String,
        unit: String = "ng/mL",
        range: String = "20-50",
        source: String = "Eski Lab",
    ) = LabParse.result(LabRow(test, value, unit, range, false), LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), source).copy(id = ++id)

    private val vitaminD =
        listOf(
            lab("2021-03-10", "D vitamini", "14"),
            lab("2022-09-10", "25-OH Vitamin D", "31"),
            lab("2023-02-10", "D VİTAMİNİ (25-OH)", "17"),
            lab("2024-08-10", "Vitamin D", "34", range = "30-100", source = "Yeni Lab"),
            lab("2025-01-10", "D vitamini", "19", range = "30-100", source = "Yeni Lab"),
            lab("2026-11-14", "D Vitamini", "24", "NG/ML", "30-100", "Yeni Lab"),
        )

    private val month = { t: Long -> Instant.ofEpochMilli(t).atZone(zone).monthValue }

    @Test fun `one test under four names is one line`() {
        val line = LabHistory.lines(vitaminD.shuffled()).single()
        assertEquals(LabNames.VITAMIN_D, line.key)
        assertEquals(listOf(14.0, 31.0, 17.0, 34.0, 19.0, 24.0), line.results.map { it.value })
        assertEquals("D Vitamini", line.name)
        assertEquals(2, line.ranges)
        assertEquals(5, yearsOf(line))
        assertTrue(LabHistory.winterLower(line, month))
        assertTrue("24 is below 30", line.outside)
    }

    @Test fun `the winter sentence needs every winter below every summer, and vitamin D`() {
        fun said(rows: List<LabResult>) = LabHistory.winterLower(LabHistory.lines(rows).first(), month)
        assertFalse(said(vitaminD + lab("2026-12-01", "D vitamini", "32")))
        assertFalse("one summer is no season", said(vitaminD.filter { it.value != 34.0 }))
        assertFalse(said(vitaminD.map { it.copy(test = "Ferritin") }))
    }

    @Test fun `another unit or a near name stays apart`() {
        val rows =
            listOf(
                lab("2025-01-01", "Glukoz", "95", "mg/dL"),
                lab("2025-02-01", "Glukoz", "5.3", "mmol/L"),
                lab("2025-03-01", "Açlık glukozu", "92", "mg/dL"),
                lab("2025-03-01", "HBsAg", "negatif", ""),
            )
        val lines = LabHistory.lines(rows)
        assertEquals(3, lines.size)
        assertNull("both names are known, so nothing is asked", LabHistory.question(lines))
    }

    @Test fun `an unknown name that looks the same is asked about, once`() {
        val rows = listOf(lab("2025-01-01", "Ferritin", "40"), lab("2026-01-01", "Ferritin serum", "52"), lab("2026-02-01", "Çinko", "80", "µg/dL"))
        val q = LabHistory.question(LabHistory.lines(rows))!!
        assertEquals(setOf("ferritin", "ferritin serum"), setOf(q.a.key, q.b.key))
        val joined = LabHistory.answer(q, true, LabAnswers())
        val lines = LabHistory.lines(rows, joined)
        assertEquals(listOf(40.0, 52.0), lines.first { it.key == "ferritin" }.results.map { it.value })
        assertNull(LabHistory.question(lines, joined))
        val apart = LabHistory.answer(q, false, LabAnswers())
        assertEquals(3, LabHistory.lines(rows, apart).size)
        assertNull(LabHistory.question(LabHistory.lines(rows, apart), apart))
    }

    @Test fun `a misread letter is asked about, a short name is not`() {
        fun asks(
            a: String,
            b: String,
        ) = LabHistory.question(LabHistory.lines(listOf(lab("2025-01-01", a, "4"), lab("2026-01-01", b, "5"))))
        assertNotNull(asks("Prolaktin", "Prolaktln"))
        assertNotNull(asks("Kortizol", "Kortizo"))
        assertNull(asks("IgA", "IgG"))
        assertNull(asks("Prolaktin", "Kortizol"))
    }

    @Test fun `each laboratory's range has its own field`() {
        val line = LabHistory.lines(vitaminD).single()
        val spans = rangeSpans(line)
        assertEquals(listOf(0 to 2, 3 to 5), spans.map { it.from to it.to })
        assertEquals(listOf(20.0, 30.0), spans.map { it.low })
        // A far edge does not press the results flat.
        val scale = labScale(line)
        assertTrue("$scale", scale.endInclusive < 70 && scale.start < 14 && 30.0 in scale)
    }
}
