package dev.clavent.memory.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.memory.DailyDigest
import dev.clavent.memory.VaultStore
import dev.clavent.tools.notify.NotificationEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class RoomMemoryStoresTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 11, 12)
    private lateinit var db: MemoryDatabase
    private lateinit var screen: RoomScreenNotes
    private lateinit var digests: RoomDigestStore
    private lateinit var notes: RoomNotificationHistory

    @Before fun open() {
        db = MemoryDatabase.inMemory(context)
        screen = RoomScreenNotes(db) { zone }
        digests = RoomDigestStore(db)
        notes = RoomNotificationHistory(db) { zone }
    }

    @After fun close() = db.close()

    private fun at(
        d: LocalDate,
        h: Int,
        m: Int = 0,
    ) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private fun seed() {
        screen.append(VaultStore.Capture(at(day, 9, 5), "WhatsApp", "Ahmet", "Akşam 8'de KADIKÖY İskele"))
        screen.append(VaultStore.Capture(at(day, 11, 30), "Chrome", "Kargo", "Takip numarası 7781234"))
        screen.append(VaultStore.Capture(at(day.plusDays(1), 10, 0), "Chrome", "Haber", "Hava durumu"))
    }

    @Test fun appendThenReadKeepsOrderAndDays() {
        seed()
        assertEquals(listOf(day.plusDays(1), day), screen.days())
        assertEquals(listOf("09:05", "11:30"), screen.read(day).map { it.time })
        assertEquals("Takip numarası 7781234", screen.read(day)[1].text)
    }

    @Test fun searchFoldsTurkishLettersAndMatchesWordStarts() {
        seed()
        assertEquals("WhatsApp", screen.search("kadıköy iskele").single().app)
        assertEquals("Chrome", screen.search("TAKİP 778").single().app)
        assertEquals(listOf("Haber", "Kargo"), screen.search("chrome").map { it.title })
        assertTrue(screen.search("ikoy").isEmpty())
    }

    @Test fun searchHonoursAppDatesAndLimit() {
        seed()
        assertEquals(listOf("Kargo"), screen.search("chrome", until = day).map { it.title })
        assertEquals(listOf("Haber"), screen.search("", app = "chro", since = day.plusDays(1)).map { it.title })
        assertEquals(1, screen.search("", limit = 1).size)
        assertTrue(screen.search("kargo", app = "whats").isEmpty())
    }

    @Test fun operatorTextInQueryIsHarmless() {
        seed()
        // No SQL/FTS error, and OR is just another word that must appear (so nothing matches both rows).
        assertTrue(screen.search("NEAR( \"* OR -").isEmpty())
        assertTrue(screen.search("takip\" OR \"hava").isEmpty())
        assertEquals(1, screen.search("takip\"").size)
    }

    @Test fun deletedRowsLeaveTheSearchIndex() {
        seed()
        assertTrue(screen.deleteDay(day))
        assertTrue(screen.search("takip").isEmpty())
        assertEquals(listOf(day.plusDays(1)), screen.days())
        screen.deleteAll()
        assertTrue(screen.search("hava").isEmpty())
    }

    @Test fun pruneDropsOldDaysOnly() {
        seed()
        assertEquals(2, screen.prune(1, today = day.plusDays(2)))
        assertEquals(listOf(day.plusDays(1)), screen.days())
        assertEquals(0, screen.prune(0, today = day.plusDays(400)))
    }

    @Test fun rewrittenDigestIsFoundByItsNewTextOnly() {
        digests.write(day, "- kargo yarın")
        digests.write(day, "- toplantı perşembe")
        assertTrue(digests.search("kargo").isEmpty())
        assertEquals(day, digests.search("persembe").single().date)
        assertEquals("- toplantı perşembe", digests.read(day))
    }

    @Test fun deletingADayAlsoDeletesItsDigest() {
        seed()
        digests.write(day, "- kargo")
        screen.deleteDay(day)
        assertNull(digests.read(day))
        assertTrue(digests.search("kargo").isEmpty())
    }

    @Test fun latestDigestIsTheNewestDay() {
        digests.write(day, "a")
        digests.write(day.plusDays(3), "b")
        assertEquals(day.plusDays(3), digests.latest()?.date)
    }

    @Test fun summarizeWorksWhenCalledFromTheMainThread() {
        seed()
        val digest = DailyDigest(screen, digests, ask = { _, _ -> true to "- kargo yarın" }, zone = { zone })
        var result: Result<Boolean>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            result = runCatching { kotlinx.coroutines.runBlocking { digest.summarize(day) } }
        }
        assertEquals(true, result?.getOrNull())
        assertEquals(day, digests.search("kargo").single().date)
    }

    @Test fun punctuationInsideWordsDoesNotHideThem() {
        screen.append(VaultStore.Capture(at(day, 9), "WhatsApp", "Ahmet’in", "12:30—Teslimat yarın"))
        assertEquals(1, screen.search("teslimat").size)
        assertEquals(1, screen.search("ahmet").size)
    }

    @Test fun notificationsComeBackForTheWindowOldestFirst() {
        notes.append(NotificationEntry("k1", "com.whatsapp", "Ayşe", "Geliyorum", at(day, 10)), "WhatsApp")
        notes.append(NotificationEntry("k2", "com.x", "Eski", "dün", at(day.minusDays(2), 10)), "X")
        notes.append(NotificationEntry("k3", "com.y", "Yeni", "şimdi", at(day, 12)), "Y")
        val now = Instant.ofEpochMilli(at(day, 13))
        assertEquals(listOf("Geliyorum", "şimdi"), notes.recent(now).map { it.text })
        assertTrue(notes.recent(now).all { it.key.startsWith("restored:") })
        assertEquals(1, notes.prune(1, day))
    }
}
