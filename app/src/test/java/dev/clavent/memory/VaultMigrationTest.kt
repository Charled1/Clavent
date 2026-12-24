package dev.clavent.memory

import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class VaultMigrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 11, 12)
    private val start = ZonedDateTime.of(2026, 11, 26, 9, 0, 0, 0, zone).toInstant()

    private fun at(
        d: LocalDate,
        h: Int,
        m: Int,
    ) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private val vault by lazy { tmp.newFolder("vault") }
    private val screenDir by lazy { File(vault, "Ekran Hafızası") }
    private val legacyScreen by lazy { VaultStore({ screenDir }, { zone }) }
    private val legacyNotes by lazy { NotificationLog({ File(vault, "Bildirimler") }, { zone }) }
    private val legacyDigests by lazy { FileDigestStore { File(screenDir, "Özetler") } }

    private val targetScreenDir by lazy { tmp.newFolder("t-screen") }
    private val targetScreen by lazy { VaultStore({ targetScreenDir }, { zone }) }
    private val targetNotes by lazy { NotificationLog({ File(tmp.root, "t-notes") }, { zone }) }
    private val targetDigests by lazy { FileDigestStore { File(tmp.root, "t-digest") } }
    private val marker by lazy { File(tmp.root, "memory/migrated-from-vault") }

    private fun migration(dirs: List<File> = listOf(screenDir, File(vault, "Bildirimler"))) =
        VaultMigration(
            legacyScreen, legacyNotes, legacyDigests, dirs,
            targetScreen, targetNotes, targetDigests, marker, { start }, { zone },
        )

    private fun seed() {
        legacyScreen.append(VaultStore.Capture(at(day, 9, 5), "WhatsApp", "Ahmet", "Akşam 8'de Kadıköy"))
        legacyScreen.append(VaultStore.Capture(at(day, 11, 30), "Chrome", "Kargo", "Takip 7781234"))
        legacyNotes.append(NotificationEntry("k", "com.whatsapp", "Ayşe", "Geliyorum", at(day, 10, 0)), "WhatsApp")
        legacyDigests.write(day, "## Öne çıkanlar\n- kargo yarın")
    }

    @Test fun movesScreenNotesNotificationsAndDigestsThenMarks() {
        seed()
        assertTrue(migration().run())
        val moved = targetScreen.read(day)
        assertEquals(listOf("09:05", "11:30"), moved.map { it.time })
        assertEquals("Takip 7781234", moved[1].text)
        val notes = targetNotes.recent(start, 24 * 30)
        assertEquals("Geliyorum", notes.single().text)
        assertEquals("com.whatsapp", notes.single().packageName)
        assertEquals("## Öne çıkanlar\n- kargo yarın", targetDigests.read(day))
        assertTrue(marker.isFile)
        // The old notes stay where they were.
        assertEquals(2, legacyScreen.read(day).size)
    }

    @Test fun secondRunDoesNothing() {
        seed()
        assertTrue(migration().run())
        legacyScreen.append(VaultStore.Capture(at(day.plusDays(1), 8, 0), "Chrome", "x", "later text"))
        assertTrue(migration().run())
        assertTrue(targetScreen.read(day.plusDays(1)).isEmpty())
    }

    @Test fun dayWithNewCapturesStillGetsItsOldOnesWithoutDuplicates() {
        seed()
        // A capture written after the update (or by a half-finished earlier run) must not hide the old ones.
        targetScreen.append(VaultStore.Capture(at(day, 15, 0), "Maps", "", "new since update"))
        targetScreen.append(VaultStore.Capture(at(day, 9, 5), "WhatsApp", "Ahmet", "Akşam 8'de Kadıköy"))
        assertTrue(migration().run())
        val texts = targetScreen.read(day).map { it.text }
        assertEquals(3, texts.size)
        assertEquals(1, texts.count { it == "Akşam 8'de Kadıköy" })
        assertTrue("Takip 7781234" in texts && "new since update" in texts)
    }

    @Test fun wipeDeletesOldCopiesAndBlocksALaterImport() {
        seed()
        val notAFolder = tmp.newFile("blocked")
        val m = migration(listOf(notAFolder, screenDir, File(vault, "Bildirimler")))
        assertFalse(m.run())
        m.wipeLegacy()
        assertTrue(legacyScreen.days().isEmpty())
        assertTrue(legacyNotes.all().isEmpty())
        assertTrue(legacyDigests.all().isEmpty())
        assertTrue(marker.isFile)
        assertTrue(migration().run())
        assertTrue(targetScreen.days().isEmpty())
    }

    @Test fun pruneAgesOldCopiesLikeTheRoomStore() {
        seed()
        legacyScreen.append(VaultStore.Capture(at(day.plusDays(20), 9, 0), "Chrome", "x", "recent enough"))
        migration().pruneLegacy(keepDays = 10, today = day.plusDays(21))
        assertEquals(listOf(day.plusDays(20)), legacyScreen.days())
        assertTrue(legacyNotes.all().isEmpty())
        assertTrue(legacyDigests.all().isEmpty())
    }

    @Test fun deleteDayRemovesThatDaysOldCopies() {
        seed()
        migration().deleteLegacyDay(day)
        assertTrue(legacyScreen.read(day).isEmpty())
        assertTrue(legacyDigests.read(day) == null)
    }

    @Test fun unreadableFolderLeavesNoMarkerSoItRetries() {
        seed()
        val notAFolder = tmp.newFile("blocked")
        assertFalse(migration(listOf(notAFolder)).run())
        assertFalse(marker.exists())
        assertTrue(targetScreen.days().isEmpty())
    }

    /** G1/D9: a vault that does not exist yet must not be marked done — it may appear later (audit). */
    @Test fun missingVaultIsNotMarkedDoneSoALaterVaultStillImports() {
        assertFalse(migration(listOf(File(tmp.root, "nope"))).run())
        assertFalse(marker.exists())
        seed()
        assertTrue(migration().run())
        assertEquals(2, targetScreen.read(day).size)
    }

    /** G1/D9: per-entry dedup replaces the old all-or-nothing notification gate. */
    @Test fun notificationsImportOnlyTheMissingOnes() {
        seed()
        targetNotes.append(NotificationEntry("k2", "com.x", "t", "already", at(day, 8, 0)), "X")
        assertTrue(migration().run())
        assertEquals(setOf("already", "Geliyorum"), targetNotes.recent(start, 24 * 30).map { it.text }.toSet())
    }

    @Test fun rerunningNotificationImportDoesNotDuplicate() {
        seed()
        assertTrue(migration().run())
        marker.delete()
        assertTrue(migration().run())
        assertEquals(1, targetNotes.recent(start, 24 * 30).size)
    }

    /** G1/D9: a failed screen append stops the run unmarked, so the retry imports the rest. */
    @Test fun screenAppendFailureStopsMigrationWithoutMarker() {
        seed()
        val failing = FailingScreenNotes(targetScreen)
        val m =
            VaultMigration(
                legacyScreen, legacyNotes, legacyDigests, listOf(screenDir, File(vault, "Bildirimler")),
                failing, targetNotes, targetDigests, marker, { start }, { zone },
            )
        failing.failAppends = true
        assertFalse(m.run())
        assertFalse(marker.exists())
        failing.failAppends = false
        assertTrue(m.run())
        assertEquals(2, targetScreen.read(day).size)
    }

    private class FailingScreenNotes(
        private val delegate: ScreenNotes,
    ) : ScreenNotes {
        var failAppends = false

        override fun append(c: VaultStore.Capture): Boolean = if (failAppends) false else delegate.append(c)

        override fun writable(): Boolean = delegate.writable()

        override fun days(): List<LocalDate> = delegate.days()

        override fun read(date: LocalDate): List<VaultStore.Entry> = delegate.read(date)

        override fun search(
            query: String,
            app: String?,
            since: LocalDate?,
            until: LocalDate?,
            limit: Int,
        ): List<VaultStore.Entry> = delegate.search(query, app, since, until, limit)

        override fun prune(
            keepDays: Int,
            today: LocalDate,
        ): Int = delegate.prune(keepDays, today)

        override fun deleteDay(date: LocalDate): Boolean = delegate.deleteDay(date)

        override fun deleteAll(): Int = delegate.deleteAll()
    }

    @Test fun legacyNotificationKeepsItsAppLabel() {
        legacyNotes.append(NotificationEntry("k", "com.whatsapp", "Ayşe", "Geliyorum", at(day, 10, 0)), "WhatsApp")
        assertEquals("WhatsApp", legacyNotes.all().single().second)
        assertEquals(Instant.ofEpochMilli(at(day, 10, 0)), Instant.ofEpochMilli(legacyNotes.all().single().first.postTime))
    }
}
