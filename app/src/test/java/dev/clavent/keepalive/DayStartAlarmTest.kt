package dev.clavent.keepalive

import android.app.AlarmManager
import android.content.Context
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class DayStartAlarmTest {
    @Test fun noWakeWithoutAnAccountAndRemovalCancelsTheExistingAlarm() {
        val context: Context = RuntimeEnvironment.getApplication()
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        DayStartReceiver.schedule(context, false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        DayStartReceiver.schedule(context, true)
        DayStartReceiver.schedule(context, true)
        assertEquals(1, alarms.scheduledAlarms.size)
        DayStartReceiver.schedule(context, false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }
}
