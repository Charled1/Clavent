package dev.clavent.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.health.db.HealthDatabase
import dev.clavent.memory.db.MemoryDatabase
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Upgrade safety (one chained test per Room database): a database file created at the oldest
 * exported schema version, holding realistic rows, is opened by the app's real current builder
 * and must run every migration to the latest version without losing the rows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class DatabaseUpgradeSafetyTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun budgetV1RowsSurviveChainToV5() {
        createOldestDatabase(
            name = "budget-upgrade-safety.db",
            schemaPath = "data/schemas/dev.clavent.budget.db.BudgetDatabase/1.json",
            inserts =
                listOf(
                    "INSERT INTO category (id, name, kind, icon, color, archived) " +
                        "VALUES (1, 'Market', 'VARIABLE', 'grocery', 123, 0)",
                    "INSERT INTO entry (id, date, amount, kind, category_id, note, method, source, " +
                        "created_at, updated_at) VALUES (7, '2026-11-20', 5000, 'VARIABLE', 1, " +
                        "'süt ve ekmek', '', 'MANUAL', 11, 12)",
                    "INSERT INTO plan_row (id, ym, name, kind, amount) VALUES (2, '2026-11', 'Maaş', 'INCOME', 45000)",
                ),
        )
        val room = BudgetDatabase.open(context, "budget-upgrade-safety.db")
        try {
            val category = offMain { room.dao().categories().single() }
            assertEquals("Market", category.name)
            assertEquals(Kind.VARIABLE, category.kind)
            assertEquals("grocery", category.icon)
            assertEquals(123L, category.color)
            val entry =
                offMain {
                    room.dao().entriesBetween(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 21)).single()
                }
            // v5: amounts are kuruş, so the v1 lira amounts are multiplied by 100 exactly once.
            assertEquals(500_000L, entry.amount)
            assertEquals("süt ve ekmek", entry.note)
            assertEquals(Kind.VARIABLE, entry.kind)
            assertEquals(EntrySource.MANUAL, entry.source)
            assertEquals(11L, entry.createdAt)
            val plan = offMain { room.dao().planFor("2026-11").single() }
            assertEquals("Maaş", plan.name)
            assertEquals(4_500_000L, plan.amount)
            assertEquals(1, offMain { room.dao().countEntries() })
            assertTrue(offMain { room.dao().goals() }.isEmpty())
            assertTrue(offMain { room.dao().limits() }.isEmpty())
            assertTrue(offMain { room.dao().recurring() }.isEmpty())
            assertTrue(offMain { room.investDao().assets() }.isEmpty())
            assertTrue(offMain { room.investDao().trades() }.isEmpty())
            assertTrue(offMain { room.investDao().deposits() }.isEmpty())
            assertTrue(offMain { room.investDao().targets() }.isEmpty())
            assertTrue(offMain { room.investDao().notes() }.isEmpty())
        } finally {
            room.close()
        }
    }

    @Test fun memoryV1RowsSurviveChainToV3() {
        createOldestDatabase(
            name = "memory-upgrade-safety.db",
            schemaPath = "memory/schemas/dev.clavent.memory.db.MemoryDatabase/1.json",
            inserts =
                listOf(
                    "INSERT INTO screen_note (id, day, time, at_millis, app, title, text, app_folded, folded) " +
                        "VALUES (3, '2026-11-27', '10:00', 100, 'Saat', 'Alarm', 'yedi', 'saat', 'saat alarm yedi')",
                    "INSERT INTO notification_note (id, post_time, day, pkg, app, title, text) " +
                        "VALUES (4, 200, '2026-11-27', 'com.whatsapp', 'WhatsApp', 'Ayşe', 'merhaba')",
                    "INSERT INTO digest (day, note, folded, created_at) " +
                        "VALUES ('2026-11-27', 'günün özeti', 'gunun ozeti', 300)",
                ),
        )
        val room = MemoryDatabase.open(context, "memory-upgrade-safety.db")
        try {
            val day = LocalDate.of(2026, 11, 27)
            val screen = offMain { room.dao().screenDay(day).single() }
            assertEquals("yedi", screen.text)
            assertEquals("Saat", screen.app)
            assertEquals("saat alarm yedi", screen.folded)
            val notification = offMain { room.dao().notificationsBetween(0, 300).single() }
            assertEquals("com.whatsapp", notification.pkg)
            assertEquals("merhaba", notification.text)
            val digest = offMain { room.dao().digest(day) }
            assertEquals("günün özeti", digest?.note)
            assertEquals(300L, digest?.createdAt)
            assertTrue(offMainSuspend { room.navPaths().all() }.isEmpty())
        } finally {
            room.close()
        }
    }

    @Test fun healthV1RowsSurviveChainToV2() {
        createOldestDatabase(
            name = HealthDatabase.NAME,
            schemaPath = "health/schemas/dev.clavent.health.db.HealthDatabase/1.json",
            inserts =
                listOf(
                    "INSERT INTO measurement (id, metric, taken_at, minute, source, source_key, payload) " +
                        "VALUES (3, 'pulse', 60000, 1, 'FitCloud', 'fitcloud', 'enc-pulse')",
                ),
        )
        val room = HealthDatabase.open(context)
        try {
            val row =
                offMainSuspend {
                    room.dao().between("pulse", 0, 120_000).single()
                }
            assertEquals(3L, row.id)
            assertEquals(60_000L, row.takenAt)
            assertEquals("enc-pulse", row.payload)
            assertTrue(offMainSuspend { room.bookDao().meds() }.isEmpty())
            assertTrue(offMainSuspend { room.bookDao().labs() }.isEmpty())
            assertTrue(offMainSuspend { room.bookDao().drafts() }.isEmpty())
        } finally {
            room.close()
        }
    }

    /**
     * Creates a database file exactly as Room exported it at the oldest schema version: every
     * entity/index/FTS-trigger statement and the setup queries (identity hash) from the schema
     * JSON, then [inserts], at that schema's version, and closes it. Opening the file afterwards
     * through the real builder is what a user upgrade does.
     */
    private fun createOldestDatabase(
        name: String,
        schemaPath: String,
        inserts: List<String>,
    ) {
        context.deleteDatabase(name)
        val schema = JSONObject(rootFile(schemaPath).readText()).getJSONObject("database")
        val statements = mutableListOf<String>()
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            statements += entity.getString("createSql").replace("\${TABLE_NAME}", table)
            entity.optJSONArray("indices")?.let { indices ->
                for (j in 0 until indices.length()) {
                    statements += indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)
                }
            }
            entity.optJSONArray("contentSyncTriggers")?.let { triggers ->
                for (j in 0 until triggers.length()) {
                    statements += triggers.getString(j)
                }
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) {
            statements += setup.getString(i)
        }
        val helper =
            object : SQLiteOpenHelper(context, name, null, schema.getInt("version")) {
                override fun onCreate(db: SQLiteDatabase) {
                    statements.forEach(db::execSQL)
                    inserts.forEach(db::execSQL)
                }

                override fun onUpgrade(
                    db: SQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int,
                ): Unit = throw AssertionError("oldest-schema helper must not upgrade $oldVersion -> $newVersion")
            }
        helper.writableDatabase.close()
        helper.close()
    }

    private fun rootFile(path: String): File = File("../$path").let { if (it.isFile) it else File(path) }

    /** Room forbids queries on the main thread; Robolectric runs tests there, so query off it. */
    private fun <T> offMain(block: () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        try {
            return executor.submit(Callable { block() }).get()
        } finally {
            executor.shutdownNow()
        }
    }

    private fun <T> offMainSuspend(block: suspend () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        try {
            return executor.submit(Callable { runBlocking { block() } }).get()
        } finally {
            executor.shutdownNow()
        }
    }
}
