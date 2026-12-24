package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownStreamTest {
    @Test
    fun `settled blocks are not re-parsed when text is appended`() {
        val parsed = mutableListOf<String>()
        val stream =
            MarkdownStream { src ->
                parsed += src
                Markdown.parse(src)
            }
        val firstText = "İlk paragraf.\n\nİkinci paragraf yazılıyor"
        val first = stream.update(firstText)
        val secondText = "$firstText ve devamı\n\nÜçüncü paragraf"
        val second = stream.update(secondText)
        assertEquals(Markdown.blocks(secondText), second)
        assertSame(first[0], second[0])
        assertEquals("İkinci paragraf yazılıyor ve devamı\n\nÜçüncü paragraf", parsed.last())
        assertTrue("settled text was re-parsed: ${parsed.last()}", "İlk paragraf" !in parsed.last())
    }

    @Test
    fun `repeating the same text does not parse again`() {
        val parsed = mutableListOf<String>()
        val stream =
            MarkdownStream { src ->
                parsed += src
                Markdown.parse(src)
            }
        val text = "Aynı metin.\n\nİkinci blok"
        stream.update(text)
        val calls = parsed.size
        assertEquals(Markdown.blocks(text), stream.update(text))
        assertEquals(calls, parsed.size)
    }

    @Test
    fun `stream output equals a full parse for every prefix of tricky markdown`() {
        val corpus =
            "# Başlık | boru\n" +
                "İlk satır\nikinci satır | değil\n\n" +
                "- madde | bir\n1. sayı iki\n> alıntı | üç\n---\n" +
                "```kotlin\n# kod içi başlık\n| kod | tablo |\n- kod içi madde\n```\n\n" +
                "| Alan | Değer |\n|---|---|\n| a | 1 |\n| b | 2 |\n\n" +
                "Son paragraf | borulu\ndevamı"
        assertEveryPrefixMatches(corpus)
    }

    @Test
    fun `stream output equals a full parse when pipe lines turn into tables`() {
        val corpus = "# H | x\n|---|---|\n| 1 | 2 |\n- öğe | y\n|---|---|\n| 4 | 5 |\n\nbitiş"
        assertEveryPrefixMatches(corpus)
    }

    @Test
    fun `stream output equals a full parse while a code fence is unclosed`() {
        val corpus = "Önce\n\n```\n# değil\n| değil |\n- değil\nkapanmamış kod"
        assertEveryPrefixMatches(corpus)
    }

    @Test
    fun `stream output equals a full parse for a growing table and crlf text`() {
        val corpus = "| A | B |\r\n|---|---|\r\n| 1 | 2 |\r\n| 3 | 4 |\r\n\r\nSon | x\r\ndevam"
        assertEveryPrefixMatches(corpus)
    }

    @Test
    fun `growing list items and quotes match a full parse at each step`() {
        val stream = MarkdownStream()
        val steps =
            listOf(
                "- bir",
                "- bir\n- iki",
                "- bir\n- iki\n  - iç içe",
                "- bir\n- iki\n  - iç içe\n> alıntı",
                "- bir\n- iki\n  - iç içe\n> alıntı\n\nkapanış",
            )
        steps.forEach { text -> assertEquals(Markdown.blocks(text), stream.update(text)) }
    }

    @Test
    fun `growing table rows match a full parse at each step`() {
        val stream = MarkdownStream()
        val steps =
            listOf(
                "| A | B |\n|---|",
                "| A | B |\n|---|---|\n| 1 | 2 |",
                "| A | B |\n|---|---|\n| 1 | 2 |\n| 3 | 4 |\n",
                "| A | B |\n|---|---|\n| 1 | 2 |\n| 3 | 4 |\n\ntablo bitti",
            )
        steps.forEach { text -> assertEquals(Markdown.blocks(text), stream.update(text)) }
    }

    @Test
    fun `editing settled text falls back to a full parse`() {
        val parsed = mutableListOf<String>()
        val stream =
            MarkdownStream { src ->
                parsed += src
                Markdown.parse(src)
            }
        stream.update("Eski paragraf.\n\nKuyruk")
        val edited = "Değişen paragraf.\n\nKuyruk büyüyor"
        assertEquals(Markdown.blocks(edited), stream.update(edited))
        assertEquals(edited, parsed.last())
        val grown = "$edited\n\nYeni blok"
        assertEquals(Markdown.blocks(grown), stream.update(grown))
    }

    private fun assertEveryPrefixMatches(text: String) {
        val stream = MarkdownStream()
        for (end in 0..text.length) {
            val prefix = text.substring(0, end)
            assertEquals("prefix length $end", Markdown.blocks(prefix), stream.update(prefix))
        }
    }
}
