package dev.clavent.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.OutputStream

/**
 * The SAF backup write must not report success until the bytes are flushed and synced to the
 * provider, and the size shown in-app is the byte count from the write itself — never a fresh
 * provider query, which can still read 0 B right after creation.
 */
class BackupWriteTest {
    private class RecordingStream : OutputStream() {
        val events = mutableListOf<String>()
        val bytes = mutableListOf<Int>()

        override fun write(b: Int) {
            events += "write"
            bytes += b
        }

        override fun flush() {
            events += "flush"
        }
    }

    @Test fun finishBackupWrite_counts_every_write_overload() {
        val out = RecordingStream()
        val written =
            finishBackupWrite(out, sync = {}) { stream ->
                stream.write(1)
                stream.write(byteArrayOf(2, 3))
                stream.write(byteArrayOf(9, 8, 7), 1, 2)
            }
        assertEquals(5L, written)
        assertEquals(listOf(1, 2, 3, 8, 7), out.bytes)
    }

    @Test fun finishBackupWrite_flushes_before_it_syncs() {
        val out = RecordingStream()
        finishBackupWrite(out, sync = { out.events += "sync" }) { it.write(1) }
        assertEquals(listOf("write", "flush", "sync"), out.events)
    }

    @Test fun finishBackupWrite_never_syncs_when_the_write_fails() {
        val out = RecordingStream()
        var synced = false
        val thrown =
            runCatching {
                finishBackupWrite(out, sync = { synced = true }) { throw IOException("provider gone") }
            }.exceptionOrNull()
        assertTrue(thrown is IOException)
        assertEquals(false, synced)
    }

    @Test fun countingStream_reports_the_bytes_it_passed_through() {
        val out = RecordingStream()
        val counting = CountingOutputStream(out)
        counting.write(byteArrayOf(1, 2, 3, 4))
        counting.flush()
        assertEquals(4L, counting.bytesWritten)
        assertEquals(listOf(1, 2, 3, 4), out.bytes)
    }
}
