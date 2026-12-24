package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrRenderTest {
    @Test fun `no lines gives an honest empty result`() {
        assertEquals("(no text found on screen)", OcrRender.render(emptyList()))
    }

    @Test fun `blank text lines are dropped`() {
        assertEquals("(no text found on screen)", OcrRender.render(listOf(OcrLine("   ", 10, 10))))
        assertEquals(
            "\"  A  \" @1,2",
            OcrRender.render(listOf(OcrLine("  A  ", 1, 2), OcrLine("", 0, 0))),
        )
    }

    @Test fun `lines are sorted top to bottom then left to right`() {
        val text =
            OcrRender.render(
                listOf(
                    OcrLine("bottom", 10, 900),
                    OcrLine("right", 800, 100),
                    OcrLine("left", 20, 100),
                ),
            )
        assertEquals(
            "\"left\" @20,100\n\"right\" @800,100\n\"bottom\" @10,900",
            text,
        )
    }

    @Test fun `same text within ten pixels is reported once`() {
        val text =
            OcrRender.render(
                listOf(
                    OcrLine("Merhaba", 100, 200),
                    // ML Kit block + line duplicate
                    OcrLine("Merhaba", 108, 205),
                    // far enough: a real second occurrence
                    OcrLine("Merhaba", 130, 200),
                    // different text: kept
                    OcrLine("merhaba", 100, 200),
                ),
            )
        assertEquals(
            "\"Merhaba\" @100,200\n\"merhaba\" @100,200\n\"Merhaba\" @130,200",
            text,
        )
    }

    @Test fun `overlong output is clipped with a remaining-lines note`() {
        val text =
            OcrRender.render(
                listOf(
                    OcrLine("AAAA", 0, 0),
                    OcrLine("BBBB", 0, 20),
                    OcrLine("CCCC", 0, 40),
                ),
                maxChars = 15,
            )
        assertTrue(text.contains("\"AAAA\" @0,0"))
        assertFalse(text.contains("BBBB"))
        assertTrue(text.endsWith("… (2 more lines)"))
    }
}
