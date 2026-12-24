package dev.clavent.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0047 R26: file_write modes. */
class FileEditTest {
    @Test fun `replace writes the new text`() {
        assertEquals("yeni", FileEdit.apply("eski", "replace", "yeni", null))
        assertEquals("yeni", FileEdit.apply(null, "replace", "yeni", null))
    }

    @Test fun `append adds at the end, on its own line`() {
        assertEquals("a\nb", FileEdit.apply("a", "append", "b", null))
        assertEquals("a\nb", FileEdit.apply("a\n", "append", "b", null))
        assertEquals("b", FileEdit.apply(null, "append", "b", null))
        assertEquals("b", FileEdit.apply("", "append", "b", null))
    }

    @Test fun `insert_at puts the text before a 1-based line`() {
        assertEquals("x\na\nb", FileEdit.apply("a\nb", "insert_at", "x", 1))
        assertEquals("a\nx\nb", FileEdit.apply("a\nb", "insert_at", "x", 2))
        assertEquals("a\nb\nx", FileEdit.apply("a\nb", "insert_at", "x", 3))
    }

    @Test fun `insert_at past the end or below 1 is an error`() {
        assertTrue(runCatching { FileEdit.apply("a\nb", "insert_at", "x", 4) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { FileEdit.apply("a", "insert_at", "x", 0) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { FileEdit.apply("a", "insert_at", "x", null) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun `an unknown mode is an error`() {
        assertTrue(runCatching { FileEdit.apply("a", "prepend", "x", null) }.exceptionOrNull() is IllegalArgumentException)
    }
}
