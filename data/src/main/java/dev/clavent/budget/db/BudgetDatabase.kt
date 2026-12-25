package dev.clavent.budget.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.clavent.budget.Kind
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.InvestDao
import dev.clavent.invest.db.NoteRow
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TargetRow
import dev.clavent.invest.db.TradeRow

/** The budget store (ADR-0034): the single source of truth for records, plan lines and categories. */
@Database(
    entities = [
        CategoryRow::class,
        EntryRow::class,
        PlanRowEntity::class,
        AssetRow::class,
        TradeRow::class,
        DepositRow::class,
        PriceRow::class,
        TargetRow::class,
        NoteRow::class,
        CategoryLimitRow::class,
        RecurringRow::class,
        SavingGoalRow::class,
    ],
    version = 5,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class BudgetDatabase : RoomDatabase() {
    abstract fun dao(): BudgetDao

    abstract fun investDao(): InvestDao

    companion object {
        const val NAME = "budget.db"

        /**
         * First-run categories. User data, not UI text (ADR-0034): they can be renamed, so they live here and not in
         * strings.xml. Icon keys map to icons in the screen's category style.
         */
        val SEED: List<CategoryRow> =
            listOf(
                CategoryRow(name = "Konut", kind = Kind.FIXED, icon = "home", color = 0xFFF2A541),
                CategoryRow(name = "Yiyecek & İçecek", kind = Kind.VARIABLE, icon = "food", color = 0xFFE4572E),
                CategoryRow(name = "Market", kind = Kind.VARIABLE, icon = "grocery", color = 0xFFEF6C00),
                CategoryRow(name = "Ulaşım", kind = Kind.VARIABLE, icon = "transport", color = 0xFF78909C),
                CategoryRow(name = "Alışveriş", kind = Kind.VARIABLE, icon = "shopping", color = 0xFF4FC3F7),
                CategoryRow(name = "Eczane & kozmetik", kind = Kind.VARIABLE, icon = "pharmacy", color = 0xFF29B6F6),
                CategoryRow(name = "İletişim & bilgisayar", kind = Kind.FIXED, icon = "phone", color = 0xFF5C6BC0),
                CategoryRow(name = "Finansal giderler", kind = Kind.FIXED, icon = "bank", color = 0xFF26A69A),
                CategoryRow(name = "Eğlence", kind = Kind.VARIABLE, icon = "fun", color = 0xFFAB47BC),
                CategoryRow(name = "Sağlık", kind = Kind.VARIABLE, icon = "health", color = 0xFFEC407A),
                CategoryRow(name = "Yatırım", kind = Kind.INVEST, icon = "invest", color = 0xFFF06292),
                CategoryRow(name = "Birikim", kind = Kind.SAVING, icon = "saving", color = 0xFF66BB6A),
                CategoryRow(name = "Gelir", kind = Kind.INCOME, icon = "income", color = 0xFFFFD54F),
                CategoryRow(name = "Diğer", kind = Kind.VARIABLE, icon = "other", color = 0xFF9E9E9E),
            )

        /** v2 (investment core): the portfolio tables. The budget tables are untouched. */
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    V2_SQL.forEach(db::execSQL)
                }
            }

        // Copied from the exported schema 2.json (Room validates the result in BudgetMigrationTest).
        private val V2_SQL =
            listOf(
                "CREATE TABLE IF NOT EXISTS `asset` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cls` TEXT NOT NULL, `symbol` TEXT NOT NULL, `name` TEXT NOT NULL, `currency` TEXT NOT NULL, `archived` INTEGER NOT NULL)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_asset_cls_symbol` ON `asset` (`cls`, `symbol`)",
                "CREATE TABLE IF NOT EXISTS `trade` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `asset_id` INTEGER NOT NULL, `side` TEXT NOT NULL, `quantity` TEXT NOT NULL, `price` TEXT NOT NULL, `fee` TEXT NOT NULL, `currency` TEXT NOT NULL, `date` TEXT NOT NULL, `source` TEXT NOT NULL, `entry_id` INTEGER, FOREIGN KEY(`asset_id`) REFERENCES `asset`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_trade_asset_id` ON `trade` (`asset_id`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_trade_entry_id` ON `trade` (`entry_id`)",
                "CREATE TABLE IF NOT EXISTS `deposit` (`asset_id` INTEGER NOT NULL, `principal` TEXT NOT NULL, `annual_rate` TEXT NOT NULL, `start` TEXT NOT NULL, `end` TEXT NOT NULL, `bank` TEXT NOT NULL, `net` INTEGER NOT NULL, `closed` INTEGER NOT NULL, PRIMARY KEY(`asset_id`), FOREIGN KEY(`asset_id`) REFERENCES `asset`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `price` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `asset_id` INTEGER NOT NULL, `at` TEXT NOT NULL, `price` TEXT NOT NULL, `currency` TEXT NOT NULL, `source` TEXT NOT NULL, `origin` TEXT NOT NULL, FOREIGN KEY(`asset_id`) REFERENCES `asset`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_price_asset_id_at` ON `price` (`asset_id`, `at`)",
                "CREATE TABLE IF NOT EXISTS `target` (`cls` TEXT NOT NULL, `percent` INTEGER NOT NULL, PRIMARY KEY(`cls`))",
                "CREATE TABLE IF NOT EXISTS `invest_note` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `at` TEXT NOT NULL, `scope` TEXT NOT NULL, `text` TEXT NOT NULL, `hidden_until` TEXT)",
            )

        /** v3 (G): category limits and recurring records. Older tables are untouched. */
        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    V3_SQL.forEach(db::execSQL)
                }
            }

        // Copied from the exported schema 3.json (Room validates the result in BudgetMigrationTest).
        private val V3_SQL =
            listOf(
                "CREATE TABLE IF NOT EXISTS `category_limit` (`category_id` INTEGER NOT NULL, `amount` INTEGER NOT NULL, PRIMARY KEY(`category_id`), FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `recurring` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `category_id` INTEGER NOT NULL, `kind` TEXT NOT NULL, `amount` INTEGER NOT NULL, `note` TEXT NOT NULL, `day_of_month` INTEGER NOT NULL, `start_ym` TEXT NOT NULL, `end_ym` TEXT, `active` INTEGER NOT NULL, `last_posted_ym` TEXT, FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_recurring_category_id` ON `recurring` (`category_id`)",
            )

        /** v4 (user decisions 2026-12-06): saving goals. Older tables are untouched. */
        val MIGRATION_3_4: Migration =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(V4_SQL)
                }
            }

        // Copied from the exported schema 4.json (Room validates the result in BudgetMigrationTest).
        private const val V4_SQL =
            "CREATE TABLE IF NOT EXISTS `saving_goal` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`icon` TEXT NOT NULL, `target` INTEGER NOT NULL, `due` TEXT, `priority` INTEGER NOT NULL, `share` INTEGER, " +
                "`asset_id` INTEGER, `created_at` INTEGER NOT NULL)"

        /** v5 (spec 2026-12-06 "Net tutar"): amounts are kuruş. No table changes; every stored amount ×100 once. */
        val MIGRATION_4_5: Migration =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    V5_SQL.forEach(db::execSQL)
                }
            }

        private val V5_SQL =
            listOf(
                "UPDATE entry SET amount = amount * 100",
                "UPDATE recurring SET amount = amount * 100",
                "UPDATE category_limit SET amount = amount * 100",
                "UPDATE plan_row SET amount = amount * 100",
                "UPDATE saving_goal SET target = target * 100, share = share * 100",
            )

        private val seed =
            object : Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    SEED.forEach { c ->
                        db.execSQL(
                            "INSERT INTO category (name, kind, icon, color, archived) VALUES (?, ?, ?, ?, 0)",
                            arrayOf<Any>(c.name, c.kind.name, c.icon, c.color),
                        )
                    }
                }
            }

        fun open(
            context: Context,
            name: String = NAME,
        ): BudgetDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                BudgetDatabase::class.java,
                name,
            ).addCallback(seed).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build()

        fun inMemory(context: Context): BudgetDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, BudgetDatabase::class.java)
                .addCallback(seed)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .allowMainThreadQueries()
                .build()
    }
}
