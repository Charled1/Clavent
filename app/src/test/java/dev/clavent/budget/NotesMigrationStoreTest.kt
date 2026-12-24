package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

class NotesMigrationStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ym = YearMonth.of(2026, 11)

    @Test fun movesLegacyMonthsOnlyOnceAndOnlyIntoEmptyTarget() {
        val legacyDir = tmp.newFolder("legacy")
        val legacy = BudgetFile({ legacyDir })
        legacy.update(ym) {
            it.copy(
                plan = listOf(PlanRow("Maaş", Kind.INCOME, 45000), PlanRow("Kira", Kind.FIXED, 15000)),
                entries = listOf(Entry(LocalDate.of(2026, 11, 3), 5000, Kind.VARIABLE, "Market", "Migros", "kart")),
            )
        }
        val target = MemoryStore()
        val marker = File(tmp.newFolder("state"), "migrated")
        val store = NotesMigrationStore(target, legacy, { listOf(ym) }, marker)

        val migrated = store.read(ym)
        assertEquals(legacy.read(ym).let { m -> m.copy(entries = m.entries.map { it.copy(source = EntrySource.IMPORT) }) }, migrated)
        assertTrue(marker.isFile)

        target.months[ym] = migrated.copy(entries = emptyList())
        legacy.update(ym) { it.copy(entries = it.entries + Entry(LocalDate.of(2026, 11, 4), 1, Kind.VARIABLE, "Yeni", "", "")) }
        store.read(ym)
        assertEquals(0, target.months.getValue(ym).entries.size)
    }

    @Test fun migratedEntriesAreMarkedAsImport() {
        val legacyDir = tmp.newFolder("legacy-import")
        val legacy = BudgetFile({ legacyDir })
        legacy.update(ym) { it.copy(entries = listOf(Entry(LocalDate.of(2026, 11, 3), 50, Kind.VARIABLE, "Market", "", ""))) }
        val target = MemoryStore()
        NotesMigrationStore(target, legacy, { listOf(ym) }, File(tmp.newFolder("state3"), "migrated")).read(ym)
        assertEquals(EntrySource.IMPORT, target.read(ym).entries.single().source)
    }

    /**
     * G1/D3 (audit Y-6): the Room store's read of an empty month falls back to the previous
     * month's plan, so emptiness must be judged by hasMonth-style existence, not by the
     * plan a read happens to show — otherwise every month after the first migrated one is
     * skipped and its legacy records are lost for good.
     */
    @Test fun laterMonthsMigrateEvenWhenReadFallsBackToPreviousPlan() {
        val legacyDir = tmp.newFolder("legacy-fallback")
        val legacy = BudgetFile({ legacyDir })
        val nov = YearMonth.of(2026, 11)
        val dec = YearMonth.of(2026, 12)
        legacy.update(nov) {
            it.copy(
                plan = listOf(PlanRow("Maaş", Kind.INCOME, 45000)),
                entries = listOf(Entry(LocalDate.of(2026, 11, 3), 5000, Kind.VARIABLE, "Market", "Migros", "kart")),
            )
        }
        legacy.update(dec) {
            it.copy(
                plan = listOf(PlanRow("Maaş", Kind.INCOME, 46000)),
                entries = listOf(Entry(LocalDate.of(2026, 12, 3), 6000, Kind.VARIABLE, "Pazar", "Manav", "nakit")),
            )
        }
        val target = FallbackMemoryStore()
        val marker = File(tmp.newFolder("state-fallback"), "migrated")
        val store = NotesMigrationStore(target, legacy, { listOf(nov, dec) }, marker)

        store.read(dec)

        assertEquals(1, target.read(nov).entries.size)
        assertEquals(1, target.read(dec).entries.size)
        assertEquals(46000L, target.read(dec).plan.single().amount)
    }

    @Test fun rerunningMigrationWithoutMarkerDoesNotDuplicateEntries() {
        val legacyDir = tmp.newFolder("legacy-idempotent")
        val legacy = BudgetFile({ legacyDir })
        legacy.update(ym) { it.copy(entries = listOf(Entry(LocalDate.of(2026, 11, 3), 50, Kind.VARIABLE, "Market", "", ""))) }
        val target = FallbackMemoryStore()
        val marker = File(tmp.newFolder("state-idempotent"), "migrated")
        NotesMigrationStore(target, legacy, { listOf(ym) }, marker).read(ym)
        marker.delete()
        // A crash before the marker landed (or a lost marker) re-runs the migration;
        // already-migrated months must be skipped, not imported twice.
        NotesMigrationStore(target, legacy, { listOf(ym) }, marker).read(ym)
        assertEquals(1, target.read(ym).entries.size)
    }

    @Test fun markerAloneSkipsTheLegacyRead() {
        val legacy = BudgetFile({ tmp.newFolder("legacy-empty") })
        val target = MemoryStore()
        val state = tmp.newFolder("state2")
        val marker = File(state, "migrated").also { it.writeText("done\n") }
        val readsBefore = target.reads
        val store = NotesMigrationStore(target, legacy, { listOf(ym) }, marker)
        assertEquals(Month(ym, emptyList(), emptyList(), 0), store.read(ym))
        assertEquals(readsBefore + 1, target.reads)
        assertFalse(legacy.exists(ym))
    }

    /** Mimics RoomBudgetStore.readMonth: an empty month shows the previous month's plan. */
    private class FallbackMemoryStore : BudgetStore {
        val months = mutableMapOf<YearMonth, Month>()

        override fun folder(): File? = null

        override fun exists(ym: YearMonth): Boolean =
            months[ym]?.let { it.plan.isNotEmpty() || it.entries.isNotEmpty() } ?: false

        override fun read(ym: YearMonth): Month {
            val own = months[ym]
            if (own != null && (own.plan.isNotEmpty() || own.entries.isNotEmpty())) return own
            val previousPlan = months[ym.minusMonths(1)]?.plan.orEmpty()
            return Month(ym, previousPlan, own?.entries.orEmpty(), 0)
        }

        override fun update(
            ym: YearMonth,
            change: (Month) -> Month,
        ): Month {
            val next = change(read(ym))
            months[ym] = next
            return next
        }
    }

    private class MemoryStore : BudgetStore {
        val months = mutableMapOf<YearMonth, Month>()
        var reads = 0

        override fun folder(): File? = null

        override fun exists(ym: YearMonth): Boolean {
            reads += 1
            return months[ym]?.let { it.plan.isNotEmpty() || it.entries.isNotEmpty() } ?: false
        }

        override fun read(ym: YearMonth): Month {
            reads += 1
            return months.getOrPut(ym) { Month(ym, emptyList(), emptyList(), 0) }
        }

        override fun update(
            ym: YearMonth,
            change: (Month) -> Month,
        ): Month {
            val next = change(read(ym))
            months[ym] = next
            return next
        }
    }
}
