package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFinderTest {
    private fun node(
        text: String?,
        x: Int,
        y: Int,
        desc: String? = null,
    ) = UiNode("android.widget.Button", text, desc, viewId = null, left = x - 10, top = y - 10, right = x + 10, bottom = y + 10, clickable = true)

    @Test fun `exact beats prefix beats contains, case and Turkish letters ignored`() {
        val nodes = listOf(node("Mesajı gönderdim", 1, 1), node("GÖNDER", 2, 2), node("Gönderi ayarları", 3, 3))
        val hits = TextFinder.find("gonder", nodes, emptyList())
        assertEquals(listOf(1, 2, 0), hits.map { it.index })
        assertEquals("tree", hits.first().source)
        assertEquals(2, hits.first().x)
    }

    @Test fun `a description counts when there is no text`() {
        val hits = TextFinder.find("ara", listOf(node(null, 5, 5, desc = "Ara")), emptyList())
        assertEquals(1, hits.size)
    }

    @Test fun `OCR lines are searched only when the tree has no match`() {
        val ocr = listOf(OcrLine("Devam et", 100, 900))
        val fromOcr = TextFinder.find("devam", listOf(node("Kapat", 1, 1)), ocr)
        assertEquals("ocr", fromOcr.single().source)
        assertEquals(900, fromOcr.single().y)
        val treeWins = TextFinder.find("devam", listOf(node("Devam", 1, 1)), ocr)
        assertTrue(treeWins.all { it.source == "tree" })
    }

    @Test fun `a password field is never matched by its text`() {
        val pw = UiNode("android.widget.EditText", "gizli123", null, viewId = null, left = 0, top = 0, right = 10, bottom = 10, password = true)
        assertTrue(TextFinder.find("gizli", listOf(pw), emptyList()).isEmpty())
    }

    @Test fun `a blank query finds nothing`() {
        assertTrue(TextFinder.find("  ", listOf(node("x", 1, 1)), emptyList()).isEmpty())
    }
}
