package dev.clavent.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `Color(ULong)` takes Compose's packed colour, not 0xAARRGGBB: an ARGB literal there reads its low six bits as a
 * colour-space id and the first paint on the phone throws (release 1.1.0-34c8845e crashed on every launch).
 */
class ColorLiteralTest {
    @Test
    fun `no source passes an ARGB literal as a packed ULong colour`() {
        val offenders =
            File("src/main/java").walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { Regex("0x[0-9A-Fa-f]{8}uL").containsMatchIn(it.readText()) }
                .map { it.name }
                .toList()
        assertTrue("ARGB colour literals typed as ULong: $offenders", offenders.isEmpty())
    }
}
