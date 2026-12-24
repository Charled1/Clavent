package dev.clavent.health.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v1 → v2 (ADR-0045 slices 2-5): medicines, doses, notes, lab results and lab drafts. Readings are untouched. */
val MIGRATION_1_2 =
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `med` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`start_day` INTEGER NOT NULL, `end_day` INTEGER, `payload` TEXT NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `dose_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `med_id` INTEGER NOT NULL, " +
                    "`due_at` INTEGER NOT NULL, `status` TEXT NOT NULL, `at` INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dose_log_med_id_due_at` ON `dose_log` (`med_id`, `due_at`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `entry` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, " +
                    "`at` INTEGER NOT NULL, `ended_at` INTEGER, `payload` TEXT NOT NULL)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_entry_type_at` ON `entry` (`type`, `at`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `lab_result` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `taken_at` INTEGER NOT NULL, `payload` TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `lab_draft` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`taken_at` INTEGER NOT NULL, `payload` TEXT NOT NULL)",
            )
        }
    }
