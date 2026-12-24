package dev.clavent.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test
    fun `blocks split headings, lists, code and paragraphs`() {
        val b = Markdown.blocks("# Başlık\nmetin bir\nmetin iki\n\n- madde\n1. sayı\n```\nkod\n```")
        assertEquals(MdBlock.Heading(1, "Başlık"), b[0])
        assertEquals(MdBlock.Para("metin bir\nmetin iki"), b[1])
        assertEquals(MdBlock.Item("•", "madde", 0), b[2])
        assertEquals(MdBlock.Item("1.", "sayı", 0), b[3])
        assertEquals(MdBlock.Code("kod"), b[4])
    }

    @Test
    fun `inline marks are removed from the visible text`() {
        val s = Markdown.inline("**Bölüm 1** ve `kod` ile *eğik* [link](https://x.y)", Color.Gray, Color.Blue)
        assertEquals("Bölüm 1 ve kod ile eğik link", s.text)
    }

    @Test
    fun `snake_case and arithmetic stay as typed`() {
        assertEquals("screen_read 2*3*4", Markdown.inline("screen_read 2*3*4", Color.Gray, Color.Blue).text)
    }

    @Test
    fun `code fence keeps its language`() {
        assertEquals(listOf(MdBlock.Code("val x = 1", "kotlin")), Markdown.blocks("```kotlin\nval x = 1\n```"))
        assertEquals(listOf(MdBlock.Code("ls")), Markdown.blocks("```\nls\n```"))
    }

    @Test
    fun `pipe table becomes one table block`() {
        val src = "Önce\n\n| Senaryo | Giriş | Stop |\n|---|:---:|---:|\n| Uzun | 68.900 | 67.800 |\n| Kısa | 70.500 | 71.200 |\n\nSonra"
        assertEquals(
            listOf(
                MdBlock.Para("Önce"),
                MdBlock.Table(
                    listOf("Senaryo", "Giriş", "Stop"),
                    listOf(listOf("Uzun", "68.900", "67.800"), listOf("Kısa", "70.500", "71.200")),
                ),
                MdBlock.Para("Sonra"),
            ),
            Markdown.blocks(src),
        )
    }

    @Test
    fun `short rows are padded and a lone pipe line stays a paragraph`() {
        val t = Markdown.blocks("| a | b |\n|---|---|\n| 1 |").single() as MdBlock.Table
        assertEquals(listOf(listOf("1", "")), t.rows)
        assertEquals(listOf(MdBlock.Para("a | b")), Markdown.blocks("a | b"))
    }
}
