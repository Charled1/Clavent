package dev.clavent.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Host-side contract of [ForgeBridge] without the native library (ADR-0056):
 * argument validation always runs; operations fail with [ForgeException]
 * instead of crashing. The success path is verified on device
 * (ForgeBridgeInstrumentedTest, ADR-0056).
 */
class ForgeBridgeTest {
    @Test
    fun resizeRejectsNonPositiveMaxDim() {
        assertThrows(IllegalArgumentException::class.java) {
            ForgeBridge.resizeToMaxDim(byteArrayOf(1, 2, 3), 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ForgeBridge.resizeToMaxDim(byteArrayOf(1, 2, 3), -1)
        }
    }

    @Test
    fun unavailableForgeThrowsForgeException() {
        // Host JVM has no libclavent_forge.so, so the bridge must say so cleanly.
        assertFalse(ForgeBridge.ping())
        val e =
            assertThrows(ForgeException::class.java) {
                ForgeBridge.dimensions(byteArrayOf(1, 2, 3, 4))
            }
        assertEquals("media forge native library is unavailable in this build", e.message)
    }

    @Test
    fun cropRejectsNegativeOrigin() {
        assertThrows(IllegalArgumentException::class.java) {
            ForgeBridge.crop(byteArrayOf(1), -1, 0, 1, 1)
        }
    }

    @Test
    fun convertRejectsBadQualityAndFormat() {
        assertThrows(IllegalArgumentException::class.java) {
            ForgeBridge.convert(byteArrayOf(1), "jpeg", 0)
        }
        assertThrows(ForgeException::class.java) {
            ForgeBridge.convert(byteArrayOf(1), "gif", 80)
        }
    }
}
