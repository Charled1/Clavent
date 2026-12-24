package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0045 slice 3: an OCR'd lab sheet becomes rows to confirm; anything the reader is not sure of is flagged. */
class LabParseTest {
    @Test
    fun `a full line gives test, value, unit and range`() {
        val rows = LabParse.rows("Hemoglobin 13,5 g/dL 12.0 - 16.0\nGlukoz (açlık) 104 mg/dL 70-100")
        assertEquals(LabRow("Hemoglobin", "13.5", "g/dL", "12.0-16.0", unsure = false), rows[0])
        assertEquals(LabRow("Glukoz (açlık)", "104", "mg/dL", "70-100", unsure = false), rows[1])
    }

    @Test
    fun `one-sided ranges and words are kept`() {
        val rows = LabParse.rows("LDL Kolesterol 142 mg/dL < 130\nHBsAg Negatif Negatif")
        assertEquals(LabRow("LDL Kolesterol", "142", "mg/dL", "<130", unsure = false), rows[0])
        assertEquals(LabRow("HBsAg", "Negatif", "", "Negatif", unsure = false), rows[1])
    }

    @Test
    fun `a line missing its unit or range is unsure, headers and noise are skipped`() {
        val rows = LabParse.rows("BİYOKİMYA\nTest Sonuç Birim Referans\nTSH 2.1\nHasta: Ad Soyad\n12.11.2026")
        assertEquals(listOf(LabRow("TSH", "2.1", "", "", unsure = true)), rows)
    }

    @Test
    fun `OCR pieces on one row are joined left to right`() {
        val pieces =
            listOf(
                dev.clavent.tools.screen.OcrLine("mg/dL", 600, 402),
                dev.clavent.tools.screen.OcrLine("Glukoz", 100, 400),
                dev.clavent.tools.screen.OcrLine("104", 400, 398),
                dev.clavent.tools.screen.OcrLine("70-100", 800, 401),
                dev.clavent.tools.screen.OcrLine("TSH", 100, 460),
                dev.clavent.tools.screen.OcrLine("2.1", 400, 461),
            )
        assertEquals("Glukoz 104 mg/dL 70-100\nTSH 2.1", LabParse.joinRows(pieces))
    }

    @Test
    fun `ranges turn into numbers for the side check`() {
        assertEquals(70.0 to 100.0, LabParse.range("70-100"))
        assertEquals(null to 130.0, LabParse.range("<130"))
        assertEquals(5.0 to null, LabParse.range(">5"))
        assertNull(LabParse.range("Negatif"))
        assertTrue(LabParse.value("13.5") == 13.5 && LabParse.value("Negatif") == null)
    }

    @Test
    fun `common OCR misreads of units are put right, and a numbered hour row is kept`() {
        val rows = LabParse.rows("Açlık 95.99 mg/d. 70-100\n3. saat 79.07 mgldl 70-100\nTSH 3.64 mlu/L 0.35-4.94\nAnti-Tg 0.75 Iu/mL 0-4.11\nB12 412 pg/mI 197-771")
        assertEquals(listOf("mg/dL", "mg/dL", "mIU/L", "IU/mL", "pg/mL"), rows.map { it.unit })
        assertEquals("3. saat", rows[1].test)
        assertTrue(rows.none { it.unsure })
        assertEquals("mmol/L", LabParse.rows("Sodyum 140 mmol/L 136-145").single().unit)
    }
}
