package dev.clavent.assistant

import dev.clavent.quick.RedrawGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSkipTest {
    @Test fun gate_skips_same_and_passes_change() {
        val g = RedrawGate()
        assertTrue(g.changed("Bir fatura bildirimi geldi", "İyi geceler"))
        assertFalse(g.changed("Bir fatura bildirimi geldi", "İyi geceler"))
        assertTrue(g.changed("Claude'a sor", "İyi geceler"))
        assertTrue(g.changed("Claude'a sor", "Günaydın"))
    }
}
