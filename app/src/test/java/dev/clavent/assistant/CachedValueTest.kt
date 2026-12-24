package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class CachedValueTest {
    @Test fun reads_once_per_ttl() {
        var now = 0L
        var reads = 0
        val v = CachedValue(60_000, { now }) { ++reads }
        repeat(3) {
            v.get()
            now += 20_000 - 1
        }
        assertEquals(1, reads)
        now = 61_000
        assertEquals(2, v.get())
        assertEquals(2, reads)
    }
}
