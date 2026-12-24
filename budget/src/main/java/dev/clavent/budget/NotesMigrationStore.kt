package dev.clavent.budget

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.YearMonth

/**
 * One-time bridge from ADR-0018's Markdown notes to the budget store (ADR-0034). A month moves only when the target
 * has no data of its own for it, so nothing recorded there is overwritten; moved records are marked IMPORT. The notes
 * stay; the marker file contains no amounts. Re-running after a crash before the marker lands is idempotent:
 * already-migrated months are skipped by the same existence check.
 */
class NotesMigrationStore(
    private val target: BudgetStore,
    private val legacy: BudgetStore,
    private val months: () -> List<YearMonth>,
    private val markerFile: File,
) : BudgetStore {
    private val lock = Any()
    private var migrated = false

    override fun folder(): File? = null

    override fun exists(ym: YearMonth): Boolean {
        migrateOnce()
        return target.exists(ym)
    }

    override fun read(ym: YearMonth): Month {
        migrateOnce()
        return target.read(ym)
    }

    override fun update(
        ym: YearMonth,
        change: (Month) -> Month,
    ): Month {
        migrateOnce()
        return target.update(ym, change)
    }

    private fun migrateOnce() {
        synchronized(lock) {
            if (migrated) return
            if (markerFile.isFile) {
                migrated = true
                return
            }
            for (ym in months().sorted()) {
                if (!legacy.exists(ym)) continue
                val old = legacy.read(ym)
                if (old.plan.isEmpty() && old.entries.isEmpty()) continue
                // G1/D3 (audit Y-6): judge emptiness by the target's own data (Room: hasMonth),
                // never by read() — an empty month reads back the previous month's plan, which
                // made every month after the first migrated one look already-filled and skip it.
                if (target.exists(ym)) continue
                val imported = old.entries.map { it.copy(id = 0, source = EntrySource.IMPORT) }
                target.update(ym) { it.copy(plan = old.plan, entries = imported) }
            }
            markerFile.parentFile?.mkdirs()
            val tmp = File.createTempFile(".notes-migration", ".tmp", markerFile.parentFile)
            tmp.writeText("migrated-from-markdown-notes\n")
            Files.move(tmp.toPath(), markerFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            migrated = true
        }
    }
}
