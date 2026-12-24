package dev.clavent.update

import dev.clavent.BuildConfig
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0077 §6: versionCode grows from the git commit count; the retired constant was 8. */
class VersionCodeTest {
    @Test fun `versionCode beats the retired constant 8`() {
        assertTrue("versionCode ${BuildConfig.VERSION_CODE} must beat 8", BuildConfig.VERSION_CODE > 8)
    }
}
