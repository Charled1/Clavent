package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LearningLoopTest {
    private val monday = Instant.parse("2026-11-23T12:00:00Z").toEpochMilli()
    private val rules = RuleSet(leverage = 10)

    private fun proposal(
        id: String = "p1",
        status: ProposalStatus = ProposalStatus.SKIPPED,
        warnings: List<Finding> = emptyList(),
    ): Proposal {
        val sizing = Sizing.compute(10.36, 10.50, 9.95, 6.76, rules, 0.01)
        return Proposal(
            id,
            Source.SCAN,
            "LINKUSDT",
            Side.SHORT,
            10.36,
            10.50,
            9.95,
            10.40,
            "trend",
            "reason",
            emptyList(),
            emptyMap(),
            emptyList(),
            monday,
            monday + Proposal.VALID_FOR_MS,
            GateResult(false, listOf(Finding("R8a", "daily limit")), warnings, emptyList(), sizing),
            status,
        )
    }

    private fun position(
        id: String,
        kind: Kind = Kind.PAPER,
        r: Double = -1.0,
        pnl: Double = -5.0,
        closedAt: Long? = monday,
        proposalId: String? = null,
        experiment: Experiment? = null,
        entry: Double = 100.0,
        stop: Double = 95.0,
        contextId: String? = null,
    ) = Position(
        id,
        kind,
        proposalId,
        "LINKUSDT",
        Side.LONG,
        entry,
        1.0,
        stop,
        110.0,
        monday,
        monday,
        experiment,
        closedAt,
        if (closedAt == null) null else entry + pnl,
        if (closedAt == null) null else ExitReason.MANUAL,
        if (closedAt == null) null else pnl,
        if (closedAt == null) null else r,
        contextId = contextId,
    )

    private fun Position.spread(n: Int) = copy(openedAt = monday + n * 86_400_000L, closedAt = monday + n * 86_400_000L + 1)

    private fun loop(
        store: FuturesStore,
        prompts: MutableList<String>,
        clock: () -> Long = { monday },
        market: suspend (String) -> List<Candle> = { emptyList() },
        rules: () -> RuleSet = { this.rules },
        contextId: suspend () -> String? = { null },
        minutes: suspend (String, Long) -> List<Candle> = { _, _ -> emptyList() },
        settings: FuturesSettings = settings(store),
        onPaperOpened: (Position) -> Unit = {},
        asks: (Position) -> Boolean = { true },
    ) = LearningLoop(
        store,
        market,
        { prompt ->
            prompts += prompt
            RunResult(true, "ok", null)
        },
        rules,
        AgentRules(settings, store, clock),
        clock,
        contextId,
        minutes,
        onPaperOpened = onPaperOpened,
        asks = asks,
    )

    private fun settings(store: FuturesStore) = FuturesSettings(FuturesSettingsTest.FakePrefs(), FuturesSettingsTest.FakeSecrets(), store, clock = { monday })

    @Test fun rejectedSetupRetainsItsDeadlineAndPlanOnShadow() =
        runBlocking {
            val plan = PositionPlan(0.3, 0.6, 0.5, 1.5, 2, 60)
            val p = proposal(status = ProposalStatus.BLOCKED).copy(management = plan)
            val store = InMemoryFuturesStore().apply { saveProposal(p) }
            loop(store, mutableListOf(), clock = { monday + 60000L }).tick()
            val shadow = store.positions(Kind.SHADOW).single()
            assertEquals(p.createdAt + p.waitMs, shadow.pendingUntil)
            assertEquals(plan, shadow.management)
            assertEquals(p.setup, shadow.setup)
            assertEquals(listOf("R8a"), shadow.triggeredRules)
            assertTrue(store.positions(Kind.REAL).isEmpty())
        }

    @Test fun `skipped proposal gets one shadow position`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val prompts = mutableListOf<String>()
            val learning = loop(store, prompts)
            learning.tick()
            learning.tick()
            assertEquals(1, store.positions(Kind.SHADOW, true).size)
        }

    @Test fun `a skipped proposal already followed on paper gets no shadow`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            store.savePosition(position("followed", r = 1.0, pnl = 1.0, closedAt = monday).copy(proposalId = proposal().id))
            store.markNoted("followed")
            loop(store, mutableListOf()).tick()
            assertTrue(store.positions(Kind.SHADOW).isEmpty())
        }

    @Test fun `a virtual entry that never filled is not followed again`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            store.savePosition(position("gone", closedAt = monday).copy(kind = Kind.SHADOW, proposalId = "p1", unfilled = true))
            loop(store, mutableListOf()).tick()
            assertTrue(store.positions(Kind.SHADOW).isEmpty())
        }

    @Test fun `a note run tells the model the setup and the rules the real gate raised`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                position("p1", r = -1.0, pnl = -5.0, closedAt = monday).copy(setup = "fitil dönüşü", triggeredRules = listOf("R8b"), ruleBlocked = true),
            )
            val prompts = mutableListOf<String>()
            loop(store, prompts).tick()
            assertTrue(prompts.single(), prompts.single().contains("fitil dönüşü"))
            assertTrue(prompts.single(), prompts.single().contains("R8b"))
        }

    @Test fun losingTradeComparesFillWithOriginalPlan() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val plan = proposal().copy(side = Side.LONG, entry = 99.0, stop = 95.0, tp = 110.0)
            store.saveProposal(plan)
            store.savePosition(position("loss", proposalId = plan.id, r = -1.3))
            val prompts = mutableListOf<String>()
            loop(store, prompts).tick()
            val review = prompts.single()
            assertTrue(review, "plannedEntry=99.0" in review && "adverseEntryBps=101." in review)
            assertTrue(review, "lossBeyondOneR=true" in review && "falsifiable test" in review)
        }

    @Test fun resetPortfolioCannotTeachOrPromoteRules() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val prompts = mutableListOf<String>()
            store.saveRule(LearnedRule("L1", "warning", Cond.SideIs(Side.LONG), RuleMode.WARN, null, monday))
            repeat(30) { index ->
                store.saveProposal(proposal("p$index", warnings = listOf(Finding("L1", "warning"))))
                store.savePosition(position("old-$index", proposalId = "p$index").copy(portfolio = 1L))
            }
            loop(store, prompts).tick()
            assertTrue(prompts.isEmpty())
            assertEquals(RuleMode.WARN, store.rules().single().mode)
        }

    @Test fun unsettledClosesAreNotSentToTheAnalyst() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(position("unknown").copy(reconciliationUnknown = true))
            store.savePosition(position("missing").copy(pnl = null))
            val prompts = mutableListOf<String>()
            loop(store, prompts).tick()
            assertTrue(prompts.isEmpty())
        }

    @Test fun `closed losing trades trigger one note run with losses first`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(position("loss-old", r = -2.0, pnl = -10.0, closedAt = monday))
            store.savePosition(position("win-new", r = 2.0, pnl = 10.0, closedAt = monday + 1_000))
            repeat(4) { store.savePosition(position("win-$it", r = 1.0, pnl = 5.0, closedAt = monday + 2_000 + it)) }
            val prompts = mutableListOf<String>()
            store.savePosition(position("future", closedAt = monday + 4_000))
            loop(store, prompts, clock = { monday + 3_000 }).tick()
            assertEquals(1, prompts.size)
            assertFalse(prompts.single().contains("future ("))
            assertTrue(prompts.single().contains("futures_note"))
            assertTrue(prompts.single().indexOf("loss-old") < prompts.single().indexOf("win-3"))
            assertFalse(prompts.single().contains("win-new"))
        }

    @Test fun `no note run when nothing is pending`() =
        runBlocking {
            val prompts = mutableListOf<String>()
            loop(InMemoryFuturesStore(), prompts).tick()
            assertTrue(prompts.isEmpty())
        }

    @Test fun `a warning rule with enough losing hits starts blocking once`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.saveRule(LearnedRule("L1", "warning", Cond.SideIs(Side.LONG), RuleMode.WARN, null, monday))
            repeat(30) { index ->
                store.saveProposal(proposal("p$index", warnings = listOf(Finding("L1", "warning"))))
                val kind = if (index % 2 == 0) Kind.REAL else Kind.PAPER
                val trade = position("hit-$index", kind = kind, proposalId = "p$index").copy(openedAt = monday + index * 86_400_000L, closedAt = monday + index * 86_400_000L + 1)
                store.savePosition(trade)
                store.markNoted(trade.id)
            }
            val learning = loop(store, mutableListOf())
            learning.tick()
            learning.tick()
            assertEquals(RuleMode.BLOCK, store.rules().single().mode)
            val change = store.ruleChanges().single()
            assertEquals(ChangeEvidence(30, -1.0), change.evidence)
            // The user takes it back: the same hits must not turn it on again, today or next month.
            AgentRules(settings(store), store, { monday + 1 }).undo(change.id)
            loop(store, mutableListOf(), clock = { monday + 30 * 86_400_000L }).tick()
            assertEquals(RuleMode.WARN, store.rules().single().mode)
        }

    @Test fun `a threshold that did better in experiments takes over once`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val experiment = Experiment(RuleKey.R8B, 2.0)
            repeat(30) {
                val trade = position("exp-$it", kind = Kind.EXPERIMENT, r = 2.0, pnl = 10.0, experiment = experiment).spread(it)
                store.savePosition(trade)
                store.markNoted(trade.id)
                val normal = position("normal-$it", kind = Kind.PAPER, r = 1.0, pnl = 5.0).spread(it)
                store.savePosition(normal)
                store.markNoted(normal.id)
            }
            val settings = settings(store)
            val learning = loop(store, mutableListOf(), rules = { settings.rules.value }, settings = settings)
            learning.tick()
            learning.tick()
            assertEquals(2.0, settings.rules.value.r8bMinRr, 0.0)
            assertEquals(ChangeEvidence(30, 2.0, 1.0), store.ruleChanges().single().evidence)
            assertTrue(store.openCards().isEmpty())
        }

    @Test fun `weekly review runs once per week at sunday 20 Istanbul`() =
        runBlocking {
            var current = Instant.parse("2026-11-29T17:00:00Z").toEpochMilli()
            val prompts = mutableListOf<String>()
            val learning = loop(InMemoryFuturesStore(), prompts, clock = { current })
            learning.tick()
            learning.tick()
            current += 60_000L
            learning.tick()
            assertEquals(1, prompts.count { it.contains("weekly", ignoreCase = true) })
            current += 7 * 24 * 60 * 60_000L
            learning.tick()
            assertEquals(2, prompts.count { it.contains("weekly", ignoreCase = true) })
        }

    @Test fun `learning advice ignores other account contexts`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(position("current", kind = Kind.REAL, closedAt = null, contextId = "ctx"))
                    savePosition(position("other", kind = Kind.REAL, closedAt = null, contextId = "other"))
                }
            loop(
                store,
                mutableListOf(),
                market = { listOf(Candle(monday + 1_000, 116.0, 114.0, 115.0, 115.0, 1.0)) },
                contextId = { "ctx" },
            ).tick()
            val cards = store.openCards().filterIsInstance<Card.StopAdvice>()
            assertTrue(cards.isNotEmpty())
            assertTrue(cards.all { it.positionId == "current" })
        }

    @Test fun `adverse move does not create R9 profit advice`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position("real", kind = Kind.REAL, closedAt = null)) }
            loop(
                store,
                mutableListOf(),
                market = { listOf(Candle(monday + 1_000, 90.0, 91.0, 89.0, 90.0, 1.0)) },
            ).tick()
            assertTrue(store.openCards().none { it is Card.StopAdvice })
        }

    @Test fun `partial profit advice never carries a stop replacement`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position("real", kind = Kind.REAL, closedAt = null)) }
            loop(
                store,
                mutableListOf(),
                market = { listOf(Candle(monday + 1_000, 115.0, 116.0, 114.0, 115.0, 1.0)) },
            ).tick()
            val partial = store.openCards().filterIsInstance<Card.StopAdvice>().single { it.partialFraction != null }
            assertEquals(null, partial.newStop)
        }

    @Test fun `short favorable move creates profit advice`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(
                        Position(
                            "real-short",
                            Kind.REAL,
                            null,
                            "LINKUSDT",
                            Side.SHORT,
                            100.0,
                            1.0,
                            105.0,
                            90.0,
                            monday,
                            monday,
                        ),
                    )
                }
            loop(
                store,
                mutableListOf(),
                market = { listOf(Candle(monday + 1_000, 91.0, 92.0, 89.0, 90.0, 1.0)) },
            ).tick()
            assertTrue(store.openCards().any { it is Card.StopAdvice && it.partialFraction != null })
        }

    @Test fun `accepted R9 advice is not recreated`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position("real", kind = Kind.REAL, closedAt = null)) }
            val learning =
                loop(
                    store,
                    mutableListOf(),
                    market = { listOf(Candle(monday + 1_000, 115.0, 116.0, 114.0, 115.0, 1.0)) },
                    rules = { rules.copy(r9PartialRoi = 200.0) },
                )
            learning.tick()
            store.resolveCard(store.openCards().single().id, true)
            learning.tick()
            assertTrue(store.openCards().none { it is Card.StopAdvice })
        }

    @Test fun `r9 breakeven advice at roi 15`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position("real", kind = Kind.REAL, closedAt = null)) }
            val learning =
                loop(
                    store,
                    mutableListOf(),
                    market = {
                        listOf(Candle(monday + 1_000, 115.0, 116.0, 114.0, 115.0, 1.0))
                    },
                    rules = { rules.copy(r9PartialRoi = 200.0) },
                )
            learning.tick()
            val card = store.openCards().filterIsInstance<Card.StopAdvice>().single()
            assertEquals("real", card.positionId)
            assertEquals(100.0, card.newStop!!, 1e-9)
        }

    @Test fun `a waiting virtual entry fills from the minute candles, not the moment it was made`() =
        runBlocking {
            val waiting = position("w", closedAt = null).copy(pendingUntil = monday + 240 * 60_000L)
            val store = InMemoryFuturesStore().apply { savePosition(waiting) }
            val asked = mutableListOf<Long>()
            val minutes: suspend (String, Long) -> List<Candle> = { _, from ->
                asked += from
                listOf(Candle(monday + 60_000L, 101.0, 102.0, 101.0, 101.5, 1.0), Candle(monday + 120_000L, 101.0, 101.0, 99.9, 100.2, 1.0))
            }
            loop(store, mutableListOf(), clock = { monday + 180_000L }, minutes = minutes).tick()
            val filled = store.positions(Kind.PAPER, true).single()
            assertEquals(null, filled.pendingUntil)
            assertEquals(monday + 120_000L, filled.openedAt)
            assertEquals(listOf(monday - 60_000L), asked)
        }

    @Test fun `only a position whose stop is the user's to decide gets a card`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val real = { id: String -> position(id, kind = Kind.REAL, closedAt = null, proposalId = "p-$id") }
            store.savePosition(real("planned").copy(management = PositionPlan(0.3, 0.6, 0.5, 2.0, 3, 240)))
            store.savePosition(real("agent"))
            store.savePosition(real("user"))
            loop(
                store,
                mutableListOf(),
                market = { listOf(Candle(monday, 100.0, 105.0, 99.0, 104.0, 1.0)) },
                asks = { it.id != "agent" },
            ).tick()
            assertEquals(setOf("user"), store.openCards().map { (it as Card.StopAdvice).positionId }.toSet())
        }

    @Test fun onlyNewPaperFillsAnnounceOnce() =
        runBlocking {
            val store = InMemoryFuturesStore()
            for (kind in listOf(Kind.PAPER, Kind.SHADOW, Kind.EXPERIMENT)) {
                store.savePosition(position(kind.name, kind, closedAt = null).copy(pendingUntil = monday + 600_000L))
            }
            store.savePosition(position("expired", closedAt = null).copy(pendingUntil = monday + 30_000L))
            val opened = mutableListOf<String>()
            val task =
                loop(
                    store,
                    mutableListOf(),
                    clock = { monday + 180_000L },
                    minutes = { _, _ -> listOf(Candle(monday + 60_000L, 101.0, 102.0, 99.0, 100.0, 1.0)) },
                    onPaperOpened = { opened += it.id },
                )
            task.tick()
            task.tick()
            assertEquals(listOf("PAPER"), opened)
        }

    @Test fun longEntryFindsTouchBeyondFirstPageEvenAfterExpiry() =
        runBlocking {
            val waiting = position("long", closedAt = null).copy(pendingUntil = monday + 1440 * 60_000L)
            val store = InMemoryFuturesStore().apply { savePosition(waiting) }
            val candles =
                List(1200) { i ->
                    Candle(monday + i * 60_000L, 101.0, 102.0, if (i == 1100) 99.0 else 101.0, 101.5, 1.0)
                }
            val task =
                loop(store, mutableListOf(), clock = { monday + 1500 * 60_000L }, minutes = { _, from ->
                    candles.filter { it.openTime >= from }.take(1000)
                })
            task.tick()
            assertTrue(store.positions(Kind.PAPER, true).single().pendingUntil != null)
            task.tick()
            val filled = store.positions(Kind.PAPER, true).single()
            assertEquals(null, filled.pendingUntil)
            assertEquals(monday + 1100 * 60_000L, filled.openedAt)
        }

    @Test fun `without a touch the virtual entry keeps waiting`() =
        runBlocking {
            val waiting = position("w", closedAt = null).copy(pendingUntil = monday + 240 * 60_000L)
            val store = InMemoryFuturesStore().apply { savePosition(waiting) }
            val minutes: suspend (String, Long) -> List<Candle> = { _, _ -> listOf(Candle(monday + 60_000L, 101.0, 103.0, 100.5, 101.5, 1.0)) }
            loop(store, mutableListOf(), clock = { monday + 120_000L }, minutes = minutes).tick()
            assertTrue(store.positions(Kind.PAPER, true).single().pendingUntil != null)
        }

    /** Counts full-table loads across the [FuturesStore] interface, the only seam LearningLoop reads through. */
    private class CountingStore(private val delegate: FuturesStore) : FuturesStore by delegate {
        var journalLoads = 0
        var proposalLoads = 0

        override fun journal(limit: Int): List<JournalLine> {
            journalLoads++
            return delegate.journal(limit)
        }

        override fun proposals(limit: Int): List<Proposal> {
            proposalLoads++
            return delegate.proposals(limit)
        }
    }

    @Test fun `tick loads journal once for many positions and reuses it when nothing changed`() =
        runBlocking {
            val backing = InMemoryFuturesStore()
            listOf("r1", "r2", "r3").forEach { id ->
                backing.savePosition(position(id, kind = Kind.REAL, closedAt = null))
            }
            val store = CountingStore(backing)
            val learning =
                loop(
                    store,
                    mutableListOf(),
                    market = { listOf(Candle(monday + 1_000, 115.0, 116.0, 114.0, 115.0, 1.0)) },
                )

            learning.tick()
            assertEquals(6, backing.openCards().filterIsInstance<Card.StopAdvice>().size)
            assertTrue("journal loaded ${store.journalLoads}x in one tick", store.journalLoads <= 2)
            assertTrue("proposals loaded ${store.proposalLoads}x in one tick", store.proposalLoads <= 1)

            store.journalLoads = 0
            learning.tick()
            assertEquals(0, store.journalLoads)
            assertEquals(6, backing.openCards().filterIsInstance<Card.StopAdvice>().size)
        }
}
