package dev.clavent.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Perf item 10: the diag log writer keeps order, flushes on demand and drops past its bound. */
class DiagWriterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun logFile(): File = File(tmp.root, "diag.log")

    @Test fun `lines reach disk in enqueue order after flush`() {
        val file = logFile()
        val writer = DiagWriter(file)
        try {
            (0 until 50).forEach { i -> assertTrue(writer.enqueue("line-$i")) }
            writer.flush()
            assertEquals((0 until 50).map { "line-$it" }, file.readLines())
        } finally {
            writer.stop()
        }
    }

    @Test fun `stop drains queued lines before returning`() {
        val file = logFile()
        val writer = DiagWriter(file)
        (0 until 10).forEach { i -> writer.enqueue("line-$i") }
        writer.stop()
        assertEquals((0 until 10).map { "line-$it" }, file.readLines())
    }

    @Test fun `enqueue past capacity drops newest lines and counts them`() {
        val file = logFile()
        val writer = DiagWriter(file, capacity = 2, autoStart = false)
        assertTrue(writer.enqueue("one"))
        assertTrue(writer.enqueue("two"))
        assertFalse(writer.enqueue("three"))
        assertFalse(writer.enqueue("four"))
        assertEquals(2L, writer.droppedCount)
        writer.start()
        writer.flush()
        writer.stop()
        assertEquals(listOf("one", "two"), file.readLines())
    }

    @Test fun `enqueue after stop is refused`() {
        val writer = DiagWriter(logFile())
        writer.stop()
        assertFalse(writer.enqueue("late"))
        assertEquals(1L, writer.droppedCount)
    }

    @Test fun `rotation keeps the newest tail past the byte cap`() {
        val file = logFile()
        val writer = DiagWriter(file, maxBytes = 100)
        try {
            (0 until 30).forEach { i ->
                writer.enqueue("line-%02d".format(i))
                writer.flush()
            }
            val text = file.readText()
            val full = (0 until 30).joinToString("") { "line-%02d\n".format(it) }
            assertTrue(text.length <= 100 + "line-29\n".length)
            assertTrue(full.endsWith(text))
            assertTrue(text.contains("line-29"))
        } finally {
            writer.stop()
        }
    }

    @Test fun `clear empties the log and later lines still land`() {
        val file = logFile()
        val writer = DiagWriter(file)
        try {
            writer.enqueue("before")
            writer.flush()
            writer.clear()
            assertEquals("", file.readText())
            writer.enqueue("after")
            writer.flush()
            assertEquals(listOf("after"), file.readLines())
        } finally {
            writer.stop()
        }
    }

    /** The writer once left after 50 ms without a line: the log stayed empty and every read waited five seconds. */
    @Test fun aLineAfterAPauseIsWrittenToo() {
        val file = java.io.File.createTempFile("diag", ".log")
        val writer = DiagWriter(file)
        writer.enqueue("first")
        Thread.sleep(300)
        writer.enqueue("second")
        writer.flush(1_000)
        assertEquals("first\nsecond\n", file.readText())
        writer.stop()
    }
}
