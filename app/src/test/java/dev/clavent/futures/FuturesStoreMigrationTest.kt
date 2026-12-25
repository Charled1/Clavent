package dev.clavent.futures

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** futures.db V2 to V3 (ADR-0080): the strategy tables come, everything that was there stays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FuturesStoreMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val score = StrategyScore(30, 0.3, 0.5, 0.1, 3.0)
    private val strategy =
        Strategy(
            id = "S1",
            name = "Gece kırılımı",
            how = "Tepe aşılınca alır.",
            idea = "Seans devam eder.",
            plan = StrategyPlan(Timeframe.H1, "close > highest(20)", null, 1.5, 2.5, 36),
            symbols = listOf("BTCUSDT"),
            status = StrategyStatus.TRIAL,
            createdAt = 5,
            exam = StrategyExam(1, 3, 5, score, score, 0.02, listOf(0.0, 1.0), listOf(0.0, 2.0)),
            steps = listOf(StrategyStep(5, StrategyStepKind.PASSED, 30, 0.3)),
            judged = mapOf("BTCUSDT" to 4L),
        )
    private val trade = StrategyTrade("S1", "BTCUSDT", Side.LONG, 6, 100.0, 98.0, 105.0, 0.4)

    /** The database as version 2 of the app left it. */
    private fun versionTwo(line: String) {
        val file = context.getDatabasePath("futures.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (table in listOf("proposal", "position", "lesson", "rule", "rule_change", "journal", "card")) {
                db.execSQL("CREATE TABLE $table (id TEXT PRIMARY KEY, kind TEXT, created_at INTEGER, json TEXT)")
            }
            db.execSQL("INSERT INTO journal VALUES ('j1', 'PAPER', 7, ?)", arrayOf(line))
            db.version = 2
        }
    }

    @Test fun `an older database keeps its rows and can hold strategies`() {
        val line = """{"id":"j1","at":7,"event":"SYSTEM","kind":"PAPER","text":"old line"}"""
        versionTwo(line)
        val store = SqliteFuturesStore(context)
        assertEquals("old line", store.journal(5).single().text)
        assertTrue(store.strategies().isEmpty())

        store.saveStrategy(strategy)
        store.saveStrategyTrades(listOf(trade, trade.copy(strategyId = "S2")))
        store.saveStrategyTrades(listOf(trade.copy(r = 2.5, exitAt = 9, exit = 105.0, reason = StrategyExit.TARGET)))
        val reopened = SqliteFuturesStore(context)
        assertEquals(strategy, reopened.strategies().single())
        assertEquals("the closed trade replaces the open one", listOf(2.5), reopened.strategyTrades("S1").map { it.r })
        assertEquals(2, reopened.strategyTrades().size)
    }

    @Test fun `a strategy saved before variants existed still opens, and a variant keeps its lineage`() {
        val store = SqliteFuturesStore(context)
        store.saveStrategy(strategy)
        val file = context.getDatabasePath("futures.db")
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val saved =
                db.rawQuery("SELECT json FROM strategy", null).use {
                    it.moveToFirst()
                    it.getString(0)
                }
            val old = saved.replace(",\"lineage\":null", "").replace(",\"regimes\":[]", "")
            assertTrue(old.length < saved.length - 25)
            db.execSQL("UPDATE strategy SET json = ?", arrayOf(old))
        }
        assertEquals(strategy, SqliteFuturesStore(context).strategies().single())

        val variant =
            strategy.copy(
                id = "S2",
                plan = strategy.plan.copy(regimes = listOf(MarketRegime.UP)),
                lineage = StrategyLineage("S1", "S1", 1, "S1", 6),
            )
        store.saveStrategy(variant)
        assertEquals(variant, SqliteFuturesStore(context).strategies().first { it.id == "S2" })
    }

    @Test fun `a fresh database has the strategy tables`() {
        val store = SqliteFuturesStore(context)
        store.saveStrategy(strategy)
        assertEquals(strategy, store.strategies().single())
    }
}
