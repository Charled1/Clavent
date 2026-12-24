package dev.clavent.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ServiceCadenceTest {
    private val midnight = ZonedDateTime.parse("2026-12-20T00:00:00+03:00").toInstant().toEpochMilli()
    private val schedule = DayStartSchedule(ZoneId.of("Europe/Istanbul"))

    @Test fun successfulSnapshotDoesNotSpinOrRunAgain() {
        assertEquals(1L, schedule.waitMs(midnight - 1))
        assertEquals(0L, schedule.waitMs(midnight))
        schedule.record(midnight, true)
        assertEquals(1L, schedule.waitMs(midnight + 4999))
        assertEquals(86_395_000L, schedule.waitMs(midnight + 5000))
        assertEquals(0L, schedule.waitMs(midnight + 86_400_000L))
    }

    @Test fun failuresAreSpacedAndCannotExtendTheWindow() {
        schedule.record(midnight, false)
        assertEquals(1000L, schedule.waitMs(midnight))
        assertEquals(0L, schedule.waitMs(midnight + 1000))
        schedule.record(midnight + 4999, false)
        assertEquals(86_395_000L, schedule.waitMs(midnight + 5000))
    }

    @Test fun theAlarmWakesThePhoneBeforeTheWindowAndThenForTheNextDay() {
        val zone = ZoneId.of("Europe/Istanbul")
        val alarm = midnight - 15_000L
        assertEquals(alarm, DayStartReceiver.nextAt(midnight - 3_600_000L, zone))
        assertEquals(alarm + 86_400_000L, DayStartReceiver.nextAt(alarm, zone))
        assertEquals(alarm + 86_400_000L, DayStartReceiver.nextAt(midnight + 2_000L, zone))
    }

    @Test fun notificationIncludesPrivacyModeAndServiceChanges() {
        val post = DashboardPost(false, DashPrefs(), DashFacts(), "ready", "online", "tr")
        assertEquals(post, post.copy(facts = DashFacts()))
        assertNotEquals(post, post.copy(full = true))
        assertNotEquals(post, post.copy(prefs = DashPrefs(hideLocked = true)))
        assertNotEquals(post, post.copy(services = "offline"))
        assertNotEquals(post, post.copy(facts = DashFacts(match = "1–0")))
    }
}
