package dev.clavent.tools.apps

import android.content.Intent
import android.os.BadParcelableException
import android.os.DeadObjectException
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The HyperOS release crash: `PackageManager.queryIntentActivities` died mid-parcel
 * (`BadParcelableException: only received 131 of 195`, caused by `DeadObjectException`) and the
 * uncaught failure killed the app from the Atlas coroutine. [InstalledApps.launchable] must
 * retry once and then fall back to the last good list (or empty) instead of throwing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class InstalledAppsLaunchableTest {
    private val context = RuntimeEnvironment.getApplication()
    private val example = InstalledApps.App("Example", "com.example")
    private val fresh = InstalledApps.App("Fresh", "com.fresh")

    private fun binderFailure(): BadParcelableException =
        BadParcelableException("Failure retrieving array; only received 131 of 195").apply {
            initCause(DeadObjectException())
        }

    private fun apps(
        cache: InstalledApps.Cache = InstalledApps.Cache(),
        fetch: () -> List<InstalledApps.App>,
    ) = InstalledApps(context, fetch, retryDelayMs = 0, cache = cache)

    @Test fun `an app is found by what it is for, however its maker spells it`() {
        val calculator = InstalledApps.App("Hesaplayıcı", "com.maker.calculator")
        val music = InstalledApps.App("Müzik", "com.maker.music")
        val found =
            InstalledApps(context, { listOf(calculator, music) }, 0, InstalledApps.Cache()) { intent ->
                if (Intent.CATEGORY_APP_CALCULATOR in intent.categories.orEmpty()) listOf("android", calculator.packageName) else emptyList()
            }
        assertEquals(calculator, found.find("Hesap Makinesi"))
        assertEquals(calculator, found.find("calculator"))
        assertEquals(music, found.find("muzik"))
        assertNull(found.find("Hesap Defteri"))
        assertNull("nothing on this phone does it", found.find("takvim"))
        assertEquals("No app named \"Hesap Defteri\". Similar: Hesaplayıcı (com.maker.calculator).", found.notFound("Hesap Defteri"))
        assertEquals("No app named \"Zzz\". Use app_list.", found.notFound("Zzz"))
    }

    @Test fun `launchable retries once after a binder failure and returns the recovered list`() {
        var attempts = 0
        val apps =
            apps {
                attempts++
                if (attempts == 1) throw binderFailure()
                listOf(example)
            }
        assertEquals(listOf(example), apps.launchable())
        assertEquals(2, attempts)
    }

    @Test fun `launchable returns the cached list instead of throwing when the binder keeps failing`() {
        val cache = InstalledApps.Cache()
        assertEquals(listOf(example), apps(cache) { listOf(example) }.launchable())
        var attempts = 0
        val failing =
            apps(cache) {
                attempts++
                throw IllegalStateException("binder died", binderFailure())
            }
        assertEquals(listOf(example), failing.launchable())
        assertEquals(2, attempts)
    }

    @Test fun `launchable returns empty instead of throwing when the binder fails with no cache`() {
        var attempts = 0
        val apps =
            apps {
                attempts++
                throw binderFailure()
            }
        assertTrue(apps.launchable().isEmpty())
        assertEquals(2, attempts)
    }

    @Test fun `a second call after recovery returns fresh data`() {
        val cache = InstalledApps.Cache()
        var failing = false
        val apps =
            apps(cache) {
                if (failing) throw binderFailure()
                listOf(example)
            }
        assertEquals(listOf(example), apps.launchable())
        failing = true
        assertEquals(listOf(example), apps.launchable())
        failing = false
        val recovered = apps(cache) { listOf(fresh) }
        assertEquals(listOf(fresh), recovered.launchable())
    }
}
