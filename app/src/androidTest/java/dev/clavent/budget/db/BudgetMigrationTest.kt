package dev.clavent.budget.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BudgetMigrationTest {
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), BudgetDatabase::class.java)

    @Test fun v1ToV2KeepsBudgetAndAddsInvestTables() {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO category (id, name, kind, icon, color, archived) VALUES (1, 'Yatırım', 'INVEST', 'invest', 0, 0)")
            execSQL(
                "INSERT INTO entry (id, date, amount, kind, category_id, note, method, source, created_at, updated_at) " +
                    "VALUES (7, '2026-11-20', 5000, 'INVEST', 1, 'altın', '', 'CHAT', 1, 1)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 2, true, BudgetDatabase.MIGRATION_1_2)
        db.query("SELECT amount, note FROM entry WHERE id = 7").use {
            it.moveToFirst()
            assertEquals(5000L, it.getLong(0))
            assertEquals("altın", it.getString(1))
        }
        for (table in listOf("asset", "trade", "deposit", "price", "target", "invest_note")) {
            db.query("SELECT COUNT(*) FROM $table").use {
                it.moveToFirst()
                assertEquals(table, 0, it.getInt(0))
            }
        }
        db.close()
        // The app's own builder opens the migrated file.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room =
            Room.databaseBuilder(
                context,
                BudgetDatabase::class.java,
                name,
            ).addMigrations(BudgetDatabase.MIGRATION_1_2, BudgetDatabase.MIGRATION_2_3, BudgetDatabase.MIGRATION_3_4, BudgetDatabase.MIGRATION_4_5).build()
        assertEquals(1, room.dao().countEntries())
        room.close()
    }

    @Test fun v2ToV3KeepsDataAndAddsEmptyLimitAndRecurringTables() {
        helper.createDatabase(name, 2).apply {
            execSQL("INSERT INTO category (id, name, kind, icon, color, archived) VALUES (1, 'Market', 'VARIABLE', 'grocery', 0, 0)")
            execSQL(
                "INSERT INTO entry (id, date, amount, kind, category_id, note, method, source, created_at, updated_at) " +
                    "VALUES (3, '2026-11-02', 750, 'VARIABLE', 1, 'süt', '', 'MANUAL', 1, 1)",
            )
            execSQL("INSERT INTO plan_row (id, ym, name, kind, amount) VALUES (1, '2026-11', 'Maaş', 'INCOME', 45000)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 3, true, BudgetDatabase.MIGRATION_2_3)
        db.query("SELECT amount, note FROM entry WHERE id = 3").use {
            it.moveToFirst()
            assertEquals(750L, it.getLong(0))
            assertEquals("süt", it.getString(1))
        }
        db.query("SELECT COUNT(*) FROM plan_row").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
        }
        for (table in listOf("category_limit", "recurring")) {
            db.query("SELECT COUNT(*) FROM $table").use {
                it.moveToFirst()
                assertEquals(table, 0, it.getInt(0))
            }
        }
        db.close()
    }

    @Test fun v3ToV4KeepsDataAndAddsAnEmptyGoalTable() {
        helper.createDatabase(name, 3).apply {
            execSQL("INSERT INTO category (id, name, kind, icon, color, archived) VALUES (1, 'Gelir', 'INCOME', 'income', 0, 0)")
            execSQL(
                "INSERT INTO entry (id, date, amount, kind, category_id, note, method, source, created_at, updated_at) " +
                    "VALUES (4, '2026-12-01', 45000, 'INCOME', 1, 'maaş', '', 'MANUAL', 1, 1)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 4, true, BudgetDatabase.MIGRATION_3_4)
        db.query("SELECT amount, note FROM entry WHERE id = 4").use {
            it.moveToFirst()
            assertEquals(45000L, it.getLong(0))
            assertEquals("maaş", it.getString(1))
        }
        db.query("SELECT COUNT(*) FROM saving_goal").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
        db.close()
    }

    @Test fun v4ToV5MultipliesEveryAmountIntoKurus() {
        helper.createDatabase(name, 4).apply {
            execSQL("INSERT INTO category (id, name, kind, icon, color, archived) VALUES (1, 'Konut', 'FIXED', 'home', 0, 0)")
            execSQL(
                "INSERT INTO entry (id, date, amount, kind, category_id, note, method, source, created_at, updated_at) " +
                    "VALUES (5, '2026-12-01', 1250, 'FIXED', 1, 'kira', '', 'MANUAL', 1, 1)",
            )
            execSQL(
                "INSERT INTO recurring (id, category_id, kind, amount, note, day_of_month, start_ym, end_ym, active, last_posted_ym) " +
                    "VALUES (1, 1, 'FIXED', 12000, 'kira', 1, '2026-12', NULL, 1, NULL)",
            )
            execSQL("INSERT INTO category_limit (category_id, amount) VALUES (1, 4000)")
            execSQL("INSERT INTO plan_row (id, ym, name, kind, amount) VALUES (1, '2026-12', 'Maaş', 'INCOME', 45000)")
            execSQL(
                "INSERT INTO saving_goal (id, name, icon, target, due, priority, share, asset_id, created_at) " +
                    "VALUES (1, 'Ev', 'home', 500000, NULL, 1, NULL, NULL, 1), (2, 'Araba', 'car', 900000, NULL, 2, 3000, NULL, 1)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 5, true, BudgetDatabase.MIGRATION_4_5)

        fun long(sql: String): Long =
            db.query(sql).use {
                it.moveToFirst()
                it.getLong(0)
            }
        assertEquals(125000L, long("SELECT amount FROM entry WHERE id = 5"))
        assertEquals(1200000L, long("SELECT amount FROM recurring WHERE id = 1"))
        assertEquals(400000L, long("SELECT amount FROM category_limit WHERE category_id = 1"))
        assertEquals(4500000L, long("SELECT amount FROM plan_row WHERE id = 1"))
        assertEquals(50000000L, long("SELECT target FROM saving_goal WHERE id = 1"))
        assertEquals(1L, long("SELECT COUNT(*) FROM saving_goal WHERE id = 1 AND share IS NULL"))
        assertEquals(300000L, long("SELECT share FROM saving_goal WHERE id = 2"))
        db.close()
    }

    /** Update safety (docs/update-safety.md): a phone on any shipped schema must land on v5 in one open,
     *  with its rows intact and the kuruş conversion applied exactly once by the 4→5 step. */
    @Test fun everyStartingVersionReachesV5WithAmountsMultipliedExactlyOnce() {
        val migrations =
            arrayOf(
                BudgetDatabase.MIGRATION_1_2,
                BudgetDatabase.MIGRATION_2_3,
                BudgetDatabase.MIGRATION_3_4,
                BudgetDatabase.MIGRATION_4_5,
            )
        for (start in 1..4) {
            val chainName = "migration-chain-v$start.db"
            helper.createDatabase(chainName, start).apply {
                execSQL("INSERT INTO category (id, name, kind, icon, color, archived) VALUES (1, 'Market', 'VARIABLE', 'grocery', 0, 0)")
                execSQL(
                    "INSERT INTO entry (id, date, amount, kind, category_id, note, method, source, created_at, updated_at) " +
                        "VALUES (9, '2026-12-01', 1250, 'VARIABLE', 1, 'kira', '', 'MANUAL', 1, 1)",
                )
                close()
            }
            val db = helper.runMigrationsAndValidate(chainName, 5, true, *migrations)
            db.query("SELECT amount, note FROM entry WHERE id = 9").use {
                it.moveToFirst()
                assertEquals("from v$start", 125000L, it.getLong(0))
                assertEquals("from v$start", "kira", it.getString(1))
            }
            db.query("SELECT COUNT(*) FROM category WHERE id = 1").use {
                it.moveToFirst()
                assertEquals("from v$start", 1, it.getInt(0))
            }
            db.close()
        }
    }
}
