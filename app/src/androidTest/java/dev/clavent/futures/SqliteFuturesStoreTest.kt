package dev.clavent.futures

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SqliteFuturesStoreTest {
    private lateinit var context: Context

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("futures.db")
    }

    @After fun tearDown() {
        context.deleteDatabase("futures.db")
    }

    @Test fun saveAndReadEveryTable() {
        val store = SqliteFuturesStore(context)
        val proposal =
            Proposal(
                "p1",
                Source.CHAT,
                "BTCUSDT",
                Side.LONG,
                100.0,
                95.0,
                110.0,
                94.0,
                "trend",
                "reason",
                emptyList(),
                emptyMap(),
                emptyList(),
                1L,
                2L,
                GateResult(true, emptyList(), emptyList(), emptyList(), null),
                ProposalStatus.OPEN,
                contextId = "ctx",
            )
        val position =
            Position(
                "pos1",
                Kind.PAPER,
                "p1",
                "BTCUSDT",
                Side.LONG,
                100.0,
                1.0,
                95.0,
                110.0,
                1L,
                1L,
                closedAt = 2L,
                exit = 110.0,
                exitReason = ExitReason.TP,
                pnl = 10.0,
                r = 2.0,
                realizedPnl = 3.0,
                unrealizedPnl = 4.0,
                appliedIncomeIds = setOf("5"),
                contextId = "ctx",
            )
        val lesson = Lesson("l1", "pos1", Kind.PAPER, "BTCUSDT", "trend", "text", "why", listOf("tag"), 1L, "market")
        val rule = LearnedRule("L1", "rule", Cond.SideIs(Side.LONG), RuleMode.WARN, null, 1L)
        val change = RuleChange(1L, "marginMode", null, null, "user", "reason", oldText = "cross", newText = "isolated")
        val journal = JournalLine("j1", 1L, JournalEvent.SYSTEM, Kind.PAPER, text = "line")
        val card = Card.NewRule("c1", "L1", "ctx")

        store.saveProposal(proposal)
        store.savePosition(position)
        store.saveLesson(lesson)
        store.saveRule(rule)
        store.appendRuleChange(change)
        store.appendJournal(journal)
        store.saveCard(card)

        assertEquals(proposal, store.proposal("p1"))
        assertEquals(listOf(position), store.positions())
        assertEquals(listOf(lesson), store.lessons())
        assertEquals(listOf(rule), store.rules())
        assertEquals(listOf(change), store.ruleChanges())
        assertEquals(listOf(journal), store.journal(10))
        assertEquals(listOf(card), store.openCards())
    }

    @Test fun takeCardConsumesExactlyOnce() {
        val store = SqliteFuturesStore(context)
        val card = Card.NewRule("c1", "L1", "ctx")
        store.saveCard(card)
        assertEquals(card, store.takeCard(card.id))
        assertNull(store.takeCard(card.id))
        assertTrue(store.openCards().isEmpty())
    }

    @Test fun analysisQuotaReservationIsAtomicAndReusableByOnePaperPosition() {
        val store = SqliteFuturesStore(context)
        val reservation = store.reservePaperAnalysis("ctx", 1L, 1)!!
        assertNull(store.reservePaperAnalysis("ctx", 1L, 1))
        val position = Position("paper", Kind.PAPER, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, 1L, 1L, contextId = "ctx")
        assertTrue(store.savePaperAnalysis(position, 1, reservation))
        assertEquals(1, store.paperAnalysesToday("ctx", 1L))
        assertFalse(store.savePaperAnalysis(position.copy(id = "paper-2"), 1, reservation))
        assertNull(store.reservePaperAnalysis("ctx", 1L, 1))
    }

    @Test fun completedScanConsumesItsReservationExactlyOnce() {
        val store = SqliteFuturesStore(context)
        val reservation = store.reservePaperAnalysis("ctx", 1L, 1)!!
        assertTrue(store.completeScanAnalysis(reservation))
        assertFalse(store.completeScanAnalysis(reservation))
        assertEquals(1, store.paperAnalysesToday("ctx", 1L))
        assertEquals(SCAN_ANALYSIS_TEXT, store.journal(10).single().text)
    }

    @Test fun kindFilterSeparatesRealAndPaper() {
        val store = SqliteFuturesStore(context)
        val paper = Position("paper", Kind.PAPER, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, 1L, 1L)
        val real = paper.copy(id = "real", kind = Kind.REAL)
        store.savePosition(paper)
        store.savePosition(real)
        assertEquals(listOf(paper), store.positions(Kind.PAPER, true))
        assertEquals(listOf(real), store.positions(Kind.REAL, true))
    }

    @Test fun noteNeededReturnsClosedPositionOnce() {
        val store = SqliteFuturesStore(context)
        val position =
            Position(
                "closed",
                Kind.PAPER,
                null,
                "BTCUSDT",
                Side.LONG,
                100.0,
                1.0,
                95.0,
                110.0,
                1L,
                1L,
                closedAt = 2L,
                exit = 95.0,
                exitReason = ExitReason.STOP,
                pnl = -5.0,
                r = -1.0,
            )
        store.savePosition(position)
        assertEquals(listOf(position), store.noteNeeded())
        store.markNoted("closed")
        assertTrue(store.noteNeeded().isEmpty())
    }

    @Test fun migrationToV2BackfillsGateVerdictsFromTags() {
        val dbFile = context.getDatabasePath("futures.db")
        dbFile.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.execSQL("CREATE TABLE lesson (id TEXT PRIMARY KEY, kind TEXT, created_at INTEGER, json TEXT)")
        val json =
            """
            {
              "id":"l1","tradeId":"paper-1443bd02-7c1e-4f2a-9b0d-0123456789ab","kind":"PAPER",
              "symbol":"BTCUSDT","setup":"trend","text":"stop kesildi","why":"fitil",
              "tags":["gate-L3","L3-wrong-as-block","gate-R2","R2-partially-right","planned-rr-1.52","tight-stop"],
              "createdAt":1,"marketNote":"btc-risk-off"
            }
            """.trimIndent()
        db.execSQL("INSERT INTO lesson (id, kind, created_at, json) VALUES (?, ?, ?, ?)", arrayOf<Any>("l1", "PAPER", 1L, json))
        db.version = 1
        db.close()

        val store = SqliteFuturesStore(context)
        assertEquals(2, SqliteFuturesStore.DB_VERSION)
        assertEquals(
            listOf(
                GateVerdict("L3", GateAction.BLOCK, GateVerdictKind.WRONG),
                GateVerdict("R2", GateAction.NONE, GateVerdictKind.PARTIAL),
            ),
            store.lessons().single().gateVerdicts,
        )
    }

    @Test fun migrationFromV1KeepsRows() {
        val dbFile = context.getDatabasePath("futures.db")
        dbFile.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.execSQL("CREATE TABLE journal (id TEXT PRIMARY KEY, kind TEXT, created_at INTEGER, json TEXT)")
        val json =
            """
            {
              "id":"keep","at":1,"event":"SYSTEM","kind":"PAPER","text":"keep",
              "positionId":null,"symbol":null,"pnl":null,"equity":null
            }
            """.trimIndent()
        db.execSQL("INSERT INTO journal (id, kind, created_at, json) VALUES (?, ?, ?, ?)", arrayOf<Any>("keep", "SYSTEM", 1L, json))
        db.version = 1
        db.close()

        val store = SqliteFuturesStore(context)
        assertEquals("keep", store.journal(10).single().id)
    }
}
