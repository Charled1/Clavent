package dev.clavent.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0-5 (report 01): code running in the `:engine` process reads no SharedPreferences of its own
 * (per-process caches go stale). Launch values arrive from the main process over the binder.
 */
class EngineProcessPrefsTest {
    @Test fun engineLaunchReadsNoSharedPreferences() {
        val launch = File("../engine/src/main/java/dev/clavent/engine/EngineLaunch.kt").readText()
        assertFalse("EngineLaunch must not read prefs", launch.contains("getSharedPreferences"))
        assertFalse("EngineLaunch must not read prefs", launch.contains("MODE_PRIVATE"))
    }

    @Test fun engineServiceReadsNoSharedPreferences() {
        val service = File("src/main/java/dev/clavent/engine/EngineService.kt").readText()
        assertFalse(service.contains("getSharedPreferences"))
        assertFalse(service.contains("TokenStore"))
        assertFalse(service.contains("SecretStore"))
        assertFalse(service.contains("DshProviders"))
    }

    @Test fun launchValuesCrossTheBinderAtStart() {
        val aidl = File("src/main/aidl/dev/clavent/engine/IEngineService.aidl").readText()
        assertTrue(aidl.contains("start(in Bundle"))
        val connection = File("src/main/java/dev/clavent/engine/EngineConnection.kt").readText()
        assertTrue(connection.contains("launchValues"))
    }
}
