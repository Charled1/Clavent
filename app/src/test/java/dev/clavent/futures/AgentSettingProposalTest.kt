package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** ADR-0079: the futures rule tool changes settings at once; only bounds and the user's undo stand in its way. */
class AgentSettingProposalTest {
    private val now = Instant.parse("2026-12-14T21:10:00Z").toEpochMilli()
    private val contextId =
        runBlocking {
            BinanceFutures(
                FakeFuturesHttp(),
                { "https://testnet.binancefuture.com" },
                { "key" to "secret" },
                { now },
            ).contextId()
        }
    private val context =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun fixture(store: FuturesStore = InMemoryFuturesStore()): Futures {
        val client =
            BinanceFutures(
                FakeFuturesHttp(),
                { "https://testnet.binancefuture.com" },
                { "key" to "secret" },
                { now },
            )
        val settings =
            FuturesSettings(FuturesSettingsTest.FakePrefs(), FuturesSettingsTest.FakeSecrets(), store, clock = { now })
        val agent = AgentRules(settings, store, { now })
        val rules = { settings.rules.value }
        val sync = AccountSync(client, store) { now }
        val account = AccountState(19.4, 19.4, 0, 0, null, 0, 0, emptySet())
        val market = GateInputData(10.36, 0.10, 0.5, 10.41, Trend.DOWN, 1.0, 0.01)
        val executor = OrderExecutor(client, store, rules, { _ -> account }, { market }, {}, {}) { now }
        return Futures(store, client, sync, executor, rules, { settings.paperAnalysisLimit.value }, {}, { now }).apply {
            this.scanIntervalMin = { settings.scanIntervalMin.value }
            agentRules = { agent }
        }
    }

    private fun tool(
        name: String,
        f: Futures,
    ): PhoneTool = futuresTools(f).first { it.name == name }

    private fun settingsFixture(store: FuturesStore = InMemoryFuturesStore()): Pair<FuturesSettings, FuturesStore> =
        FuturesSettings(FuturesSettingsTest.FakePrefs(), FuturesSettingsTest.FakeSecrets(), store) to store

    private fun change(
        f: Futures,
        vararg fields: Pair<String, Any>,
    ) = runBlocking {
        val args =
            buildJsonObject {
                fields.forEach { (key, value) ->
                    when (value) {
                        is Number -> put(key, value)
                        is Boolean -> put(key, value)
                        else -> put(key, value.toString())
                    }
                }
            }
        tool("futures_rule_propose", f).execute(args, context)
    }

    @Test fun aSettingChangeIsInForceWithoutACard() {
        val f = fixture()
        val result = change(f, "kind" to "SETTING", "setting" to "LEVERAGE", "new" to 10, "reason" to "Marj yetersiz kaldı.")
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(result.text, result.text.contains("LEVERAGE 5.0 -> 10.0") && result.text.contains("In force now"))
        assertEquals(10, f.rules().leverage)
        assertTrue(f.store.openCards().isEmpty())
        assertEquals("Marj yetersiz kaldı.", f.store.ruleChanges().single().reason)
    }

    @Test fun theLossLimitsGoThroughTheSameToolAndTheGateFollows() {
        val f = fixture()
        val why = "reason" to "Son iki haftada oynaklık arttı."
        for ((name, value) in listOf("DAILY_LOSS" to 3, "DRAWDOWN" to 25, "R6" to 1, "LEVERAGE_CEILING" to 4)) {
            assertEquals(name, Effect.CHANGED, change(f, "kind" to "SETTING", "setting" to name, "new" to value, why).effect)
        }
        val rules = f.rules()
        assertEquals(RuleSet(h4DailyLossPct = 3.0, h9DrawdownPct = 25.0, r6RiskPct = 1.0, leverageCeiling = 4, leverage = 4), rules)
        assertTrue(f.store.openCards().isEmpty())
        assertEquals(4, f.store.ruleChanges().count { it.reason == "Son iki haftada oynaklık arttı." })
        assertThrows(ToolArgumentException::class.java) { change(f, "kind" to "SETTING", "setting" to "AUTO_ENTRY", "new" to 1, why) }
    }

    @Test fun capsUnknownNoopAndMissingReasonChangeNothing() {
        val f = fixture()
        val why = "reason" to "Kanıta dayalı."
        val overCap = change(f, "kind" to "SETTING", "setting" to "LEVERAGE", "new" to 126, why)
        assertEquals(Effect.FAILED, overCap.effect)
        assertTrue(overCap.text, overCap.text.contains("125"))
        val noop = change(f, "kind" to "SETTING", "setting" to "LEVERAGE", "new" to 5, why)
        assertEquals(Effect.FAILED, noop.effect)
        assertTrue(noop.text, noop.text.contains("already"))
        assertThrows(ToolArgumentException::class.java) { change(f, "kind" to "SETTING", "setting" to "API_KEY", "new" to 1, why) }
        assertThrows(ToolArgumentException::class.java) { change(f, "kind" to "SETTING", "setting" to "LEVERAGE", "new" to 10) }
        assertThrows(ToolArgumentException::class.java) {
            change(f, "kind" to "SETTING", "setting" to "LEVERAGE", "new" to 10, why, "asked_by_user" to "yes")
        }
        assertEquals(RuleSet(), f.rules())
        assertTrue(f.store.ruleChanges().isEmpty())
    }

    @Test fun thresholdKindAndMarginModeWorkTheSameWay() {
        val f = fixture()
        change(f, "kind" to "THRESHOLD", "key" to "SCAN_INTERVAL_MIN", "new" to 30, "reason" to "Tarama geç kalıyor.")
        change(f, "kind" to "SETTING", "setting" to "MARGIN_MODE", "new_text" to "isolated", "reason" to "Teminat netleşsin.")
        assertEquals(30, f.scanIntervalMin())
        assertEquals("isolated", f.rules().marginMode)
    }

    @Test fun onlyTheUsersOwnRequestSkipsTheSettlingDay() {
        val f = fixture()
        val why = "reason" to "Kanıt."
        change(f, "kind" to "SETTING", "setting" to "R6", "new" to 4, why)
        val again = change(f, "kind" to "SETTING", "setting" to "R6", "new" to 3, why)
        assertEquals(Effect.FAILED, again.effect)
        assertTrue(again.text, again.text.contains("asked_by_user=true"))
        assertEquals(
            Effect.CHANGED,
            change(f, "kind" to "SETTING", "setting" to "R6", "new" to 3, why, "asked_by_user" to true).effect,
        )
    }

    @Test fun lessonsShowTheSettingsAndWhatChanged() =
        runBlocking {
            val f = fixture()
            change(f, "kind" to "SETTING", "setting" to "R8B", "new" to 1.5, "reason" to "Düşük hedefler kazandı.")
            val text = tool("futures_lessons", f).execute(buildJsonObject {}, context).text
            assertTrue(text, text.contains("\"LEVERAGE\":\"5\""))
            assertTrue(text, text.contains("\"what\":\"R8B\",\"old\":\"2.5\",\"new\":\"1.5\",\"by\":\"agent\""))
        }

    @Test fun rejectionIsRecordedAndChangesNothing() {
        val (settings, store) = settingsFixture()
        settings.recordSettingRejection(FuturesSetting.LEVERAGE, "5", "10", "Marj yetersizdi.")
        assertEquals(5, settings.rules.value.leverage)
        val change = store.ruleChanges().single()
        assertTrue(change.rejected)
        assertEquals("agent", change.by)
        assertEquals(5.0, change.old!!, 0.0)
        assertEquals(10.0, change.new!!, 0.0)
        assertEquals("Marj yetersizdi.", change.reason)
    }
}
