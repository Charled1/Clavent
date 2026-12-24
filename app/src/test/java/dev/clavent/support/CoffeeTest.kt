package dev.clavent.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoffeeTest {
    private val now = 1_800_000_000_000L

    private fun show(
        given: Boolean = false,
        nextAt: Long = now,
        empty: Boolean = true,
        tour: Boolean = true,
    ) = Coffee.show(given, nextAt, now, empty, tour)

    @Test fun `it is mentioned once its week is over`() {
        assertTrue(show())
        assertTrue(show(nextAt = now - Coffee.WEEK_MS))
        assertFalse(show(nextAt = now + 1))
    }

    @Test fun `a supporter, a full chat and the tour are left alone`() {
        assertFalse(show(given = true))
        assertFalse(show(empty = false))
        assertFalse(show(tour = false))
    }

    @Test fun `a new user first gets a quiet week`() {
        assertFalse(show(nextAt = 0))
        assertTrue(Coffee.needsStart(0, now))
        assertEquals(now + Coffee.WEEK_MS, Coffee.nextFrom(now))
        assertFalse(Coffee.needsStart(Coffee.nextFrom(now), now))
    }

    @Test fun `a clock that was set back starts the week again`() {
        assertTrue(Coffee.needsStart(now + 2 * Coffee.WEEK_MS, now))
    }

    @Test fun `a guess, an empty field and the bare prefix are not the code`() {
        listOf("", "KAHVE", "KAHVE-0000-0000", "kahve ısmarladım").forEach { assertFalse(it, Coffee.accepts(it)) }
    }

    @Test fun `the code is found however it is typed`() {
        listOf("KAHVE-ORNEK-1234", "kahve ornek 1234", " Kahve-Ornek1234 ").forEach { assertTrue(it, Coffee.accepts(it, EXAMPLE)) }
        assertFalse(Coffee.accepts("KAHVE-ORNEK-1235", EXAMPLE))
    }

    private companion object {
        /** Of the invented code KAHVE-ORNEK-1234. */
        const val EXAMPLE = "3b3ea823e5d461aad498ab336640ff6a78fcd39dd957e6061d46fc4d4389496e"
    }

    @Test fun `the page is the project's own and secure`() {
        assertEquals("https://buymeacoffee.com/claventoffh", Coffee.URL)
    }
}
