package dev.clavent.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * ShizukuShell.configure must happen before the user-service args are built; an early
 * access fails loudly instead of caching an empty ComponentName.
 */
class ShellArgsConfigTest {
    @Test fun `args before configure throw instead of caching empty values`() {
        val config = ShellArgsConfig()

        assertThrows(IllegalStateException::class.java) { config.requireApplicationId() }

        // The failed access must not poison the cache: configuring afterwards works.
        config.configure("dev.clavent", debuggable = true, versionCode = 42)
        assertEquals("dev.clavent", config.requireApplicationId())
        assertEquals(true, config.debuggable)
        assertEquals(42, config.versionCode)
    }

    @Test fun `reconfigure replaces the previous values`() {
        val config = ShellArgsConfig()
        config.configure("dev.clavent", debuggable = false, versionCode = 1)
        config.configure("dev.example", debuggable = true, versionCode = 2)

        assertEquals("dev.example", config.requireApplicationId())
        assertEquals(true, config.debuggable)
        assertEquals(2, config.versionCode)
    }

    @Test fun `blank application id is refused`() {
        val config = ShellArgsConfig()
        config.configure("", debuggable = false, versionCode = 1)

        assertThrows(IllegalStateException::class.java) { config.requireApplicationId() }
    }
}
