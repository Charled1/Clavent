package dev.clavent.ui.chat

import androidx.compose.ui.graphics.colorspace.ColorSpaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `Color(ULong)` takes Compose's packed colour, not 0xAARRGGBB: an ARGB literal there reads its low six bits as a
 * colour-space id (0x3F = 63) and the first text paint on the device throws ArrayIndexOutOfBounds (release
 * 1.1.0-34c8845e crashed on every launch in the Mikrokosmos map).
 */
class MikrokosmosColorTest {
    @Test
    fun `map tokens are plain sRGB colours with their ARGB channels`() {
        assertEquals(ColorSpaces.Srgb, TOK_INK.colorSpace)
        assertEquals(0xF3 / 255f, TOK_INK.red, 0.002f)
        assertEquals(0xF1 / 255f, TOK_INK.green, 0.002f)
        assertEquals(1f, TOK_INK.blue, 0.002f)
        assertEquals(1f, TOK_INK.alpha, 0.002f)
        assertEquals(ColorSpaces.Srgb, TOK_AMBER_GLOW.colorSpace)
        assertEquals(0x4D / 255f, TOK_AMBER_GLOW.alpha, 0.002f)
    }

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
