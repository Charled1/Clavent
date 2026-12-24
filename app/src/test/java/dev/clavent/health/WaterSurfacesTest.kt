package dev.clavent.health

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import dev.clavent.R
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0099: the notification, its buttons, the alarm and the home screen part, in Turkish as the user sees them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "tr", application = ScreenshotTestApplication::class)
class WaterSurfacesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 12, 23)
    private var now = at(13, 30)
    private val repo = InMemoryHealthRepo()
    private val prefs = MemoryHealthPrefs()
    private val notifier = WaterNotifier(context, WaterDesk(repo, prefs, SharedWaterStore(context), { now }, { zone }))
    private val manager = context.getSystemService(NotificationManager::class.java)

    private fun at(
        h: Int,
        m: Int = 0,
    ) = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private fun shown() = shadowOf(manager).getNotification(WaterNotifier.ID)

    private suspend fun rows() = repo.between(HealthMetric.WATER, 0, Long.MAX_VALUE).map { it.reading.v1 }

    @Test
    fun `the question carries one, two and none, and a button writes once`() =
        runBlocking {
            notifier.refresh()
            val n = shown()!!
            assertEquals("Yanında su içtin mi?", n.extras.getString("android.title"))
            assertEquals(listOf("1 bardak", "2 bardak", "İçmedim"), n.actions.map { it.title.toString() })
            assertEquals("Su", n.publicVersion.extras.getString("android.title"))
            val tap = shadowOf(n.actions[1].actionIntent).savedIntent
            WaterReceiver.handle(notifier, tap)
            WaterReceiver.handle(notifier, tap)
            assertEquals(listOf(500.0), rows())
            assertNull(shown())
        }

    @Test
    fun `the alarm is set for the next change and goes with tracking`() =
        runBlocking {
            val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
            notifier.refresh()
            assertEquals(at(15), alarms.scheduledAlarms.single().triggerAtMs)
            prefs.setTracked(HealthMetric.WATER, false)
            notifier.refresh()
            assertTrue(alarms.scheduledAlarms.isEmpty())
            assertNull(shown())
        }

    @Test
    fun `the evening question says what is written and adds nothing by itself`() =
        runBlocking {
            now = at(9)
            repeat(3) { d ->
                HealthToday.addWater(repo, now - (d + 1) * 86_400_000L, zone, 1750.0)
            }
            notifier.desk.add(3)
            now = at(21, 20)
            notifier.refresh()
            val n = shown()!!
            assertEquals("Bugün 3 bardak su yazılı, genelde 7 içiyorsun.", n.extras.getString("android.title"))
            assertEquals(listOf("Bardakları seç", "3 doğru"), n.actions.map { it.title.toString() })
            WaterReceiver.handle(notifier, shadowOf(n.actions[1].actionIntent).savedIntent)
            assertEquals(4, rows().size)
            assertNull(shown())
        }

    @Test
    fun `an unknown usual day is not claimed`() {
        val day = WaterAsk.Day(1, 0, null, 8)
        assertEquals("Bugün su yazılmadı.", WaterNotifier.dayText(context, day))
        assertEquals("Böyle kalsın", WaterNotifier.rightText(context, 0))
        assertFalse(WaterNotifier.dayText(context, day.copy(glasses = 2)).contains("genelde"))
    }

    @Test
    fun `the home screen part shows the day and plus one writes a glass`() =
        runBlocking {
            now = at(13, 10)
            prefs.accept(HealthMetric.WATER, 2000.0)
            WaterReceiver.handle(notifier, Intent(WaterReceiver.ACTION_ADD))
            assertEquals(listOf(250.0), rows())
            val v = WaterWidget.views(context, WaterToday(750.0, 2000.0, now)).apply(context, FrameLayout(context))
            assertEquals("0,75 / 2 L", v.findViewById<TextView>(R.id.water_amount).text.toString())
            assertTrue(v.findViewById<TextView>(R.id.water_last).text.toString().startsWith("Son kayıt "))
            assertNotNull(v.findViewById<View>(R.id.water_add))
            val off = WaterWidget.views(context, null).apply(context, FrameLayout(context))
            assertEquals(View.GONE, off.findViewById<View>(R.id.water_add).visibility)
            assertEquals("Su takibi kapalı", off.findViewById<TextView>(R.id.water_last).text.toString())
        }

    @Test
    fun `the receiver hears boot and update and stays unexported`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val start = manifest.indexOf("android:name=\".health.WaterReceiver\"")
        assertTrue(start >= 0)
        val r = manifest.substring(start, manifest.indexOf("</receiver>", start))
        assertTrue(r, r.contains("android:exported=\"false\"") && r.contains("BOOT_COMPLETED") && r.contains("MY_PACKAGE_REPLACED"))
    }
}
