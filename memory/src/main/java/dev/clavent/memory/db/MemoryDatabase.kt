package dev.clavent.memory.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Screen memory, notification history and daily summaries (ADR-0035). Separate from the budget database. */
@Database(
    entities = [ScreenNoteRow::class, ScreenNoteFts::class, NotificationRow::class, DigestRow::class, DigestFts::class, NavPathRow::class],
    version = 3,
    exportSchema = true,
)
@TypeConverters(MemoryConverters::class)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun dao(): MemoryDao

    abstract fun navPaths(): NavPathDao

    companion object {
        /** v2 (İş 4b, ADR-0038): saved routes. The memory tables are untouched. */
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // Same as the exported schema 2.json (MemoryMigrationTest validates it).
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `nav_paths` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pkg` TEXT NOT NULL, " +
                            "`request` TEXT NOT NULL, `steps` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_used_at` INTEGER NOT NULL, " +
                            "`uses` INTEGER NOT NULL)",
                    )
                }
            }

        /** v3 (E9): a route's lifecycle state; every route saved before it was in use, so it stays ACTIVE. */
        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `nav_paths` ADD COLUMN `state` TEXT NOT NULL DEFAULT 'ACTIVE'")
                }
            }

        fun open(
            context: Context,
            name: String = "memory.db",
        ): MemoryDatabase = Room.databaseBuilder(context, MemoryDatabase::class.java, name).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()

        fun inMemory(context: Context): MemoryDatabase = Room.inMemoryDatabaseBuilder(context, MemoryDatabase::class.java).build()
    }
}
