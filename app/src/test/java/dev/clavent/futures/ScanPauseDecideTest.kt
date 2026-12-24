package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanPauseDecideTest {
    @Test fun `a real key without an IP list stops scanning until an IP is added`() {
        assertEquals(ScanPause.IP_UNRESTRICTED, ScanPause.decide(quiet = false, real = KeyStatus(KeyCheck.Ok, ipRestricted = false)))
    }

    @Test fun `a real key locked to an IP list scans`() {
        assertNull(ScanPause.decide(quiet = false, real = KeyStatus(KeyCheck.Ok, ipRestricted = true)))
    }

    @Test fun `a refused key waits as refused`() {
        assertEquals(ScanPause.KEY_REFUSED, ScanPause.decide(quiet = false, real = KeyStatus(KeyCheck.Invalid, rejectCode = -2015)))
    }

    @Test fun `quiet hours win and the demo endpoint has no IP rule`() {
        assertEquals(ScanPause.QUIET_HOURS, ScanPause.decide(quiet = true, real = KeyStatus(KeyCheck.Ok, ipRestricted = true)))
        assertNull(ScanPause.decide(quiet = false, real = null))
    }
}
