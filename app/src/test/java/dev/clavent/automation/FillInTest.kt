package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Test

class FillInTest {
    @Test fun `extracts a single field`() {
        assertEquals(listOf("sehir"), fillInFields("Hava durumu {sehir} için ne?"))
    }

    @Test fun `extracts several fields in order`() {
        assertEquals(listOf("sehir", "gun", "format"), fillInFields("{sehir} için {gun} tarihinde {format} özetle"))
    }

    @Test fun `deduplicates a repeated name keeping first occurrence`() {
        assertEquals(listOf("sehir"), fillInFields("{sehir} -> {sehir} -> { sehir }"))
    }

    @Test fun `extracts Turkish letters digits and underscores`() {
        assertEquals(listOf("şehir_2", "İstanbul", "öğrenciNo"), fillInFields("{şehir_2} {İstanbul} {öğrenciNo}"))
    }

    @Test fun `ignores empty blank and malformed braces`() {
        assertEquals(emptyList<String>(), fillInFields("{} { } {  } {a-b}"))
        assertEquals(emptyList<String>(), fillInFields("no fields here"))
    }

    @Test fun `fills every field with its value`() {
        assertEquals(
            "Ankara için 20 Kasım özeti",
            fillIn("{sehir} için {gun} özeti", mapOf("sehir" to "Ankara", "gun" to "20 Kasım")),
        )
    }

    @Test fun `missing and extra values leave the field unchanged`() {
        assertEquals("Ankara {gun} özeti", fillIn("{sehir} {gun} özeti", mapOf("sehir" to "Ankara", "unused" to "x")))
    }

    @Test fun `a repeated name uses one value everywhere`() {
        assertEquals("A -> A", fillIn("{sehir} -> {sehir}", mapOf("sehir" to "A")))
    }

    @Test fun `spaced and unspaced field names share a value`() {
        assertEquals("Ankara / Ankara", fillIn("{sehir} / { sehir }", mapOf("sehir" to "Ankara")))
    }

    @Test fun `blank field stays unchanged`() {
        assertEquals("x { } y", fillIn("x { } y", mapOf("" to "filled")))
    }
}
