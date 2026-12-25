package dev.clavent.ui

import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.settings.ProfileCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ProfileCacheTest {
    @Test fun cacheSurvivesReopenAndRefresh() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("profiles-test", 0)
        val cache = ProfileCache(prefs)
        val flag = ModelFeature.VISION
        cache.update("p", "m") { it.copy(overrides = mapOf(flag to false), probes = mapOf(flag to true)) }
        cache.scanned("p", mapOf("m" to ModelProfile(contextTokens = 8192)))
        val loaded = ProfileCache(prefs).all.value.getValue("p").getValue("m")
        assertEquals(false, loaded.overrides[flag])
        assertEquals(true, loaded.probes[flag])
        assertEquals(8192, loaded.contextTokens)
        assertTrue(requireNotNull(loaded.scannedAt) > 0)
    }
}
