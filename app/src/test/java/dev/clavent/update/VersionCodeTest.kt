package dev.clavent.update

import dev.clavent.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0119: versionCode comes from the version name; versions up to 1.2.2 used the commit count (about 2000). */
class VersionCodeTest {
    @Test fun `the code is the name in digits and beats every older release`() {
        val (major, minor, patch) = BuildConfig.VERSION_NAME.substringBefore('-').split('.').map { it.toInt() }
        assertEquals(major * 1_000_000 + minor * 1_000 + patch, BuildConfig.VERSION_CODE)
        assertTrue(BuildConfig.VERSION_CODE > 10_000)
    }
}
