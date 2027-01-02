package dev.clavent.futures

import android.content.SharedPreferences
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FuturesSettingsTest {
    internal class FakeSecrets : ProviderSecrets {
        val stored = mutableMapOf<String, String>()

        override fun get(name: String) = stored[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) stored.remove(name) else stored[name] = value
        }

        override fun has(name: String) = stored.containsKey(name)
    }

    internal class FakePrefs : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getAll(): Map<String, *> = values.toMap()

        override fun getString(
            key: String,
            defValue: String?,
        ): String? = values[key] as? String ?: defValue

        override fun getStringSet(
            key: String,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = (values[key] as? Set<*>)?.mapNotNull { it as? String }?.toMutableSet() ?: defValues

        override fun getInt(
            key: String,
            defValue: Int,
        ): Int = values[key] as? Int ?: defValue

        override fun getLong(
            key: String,
            defValue: Long,
        ): Long = values[key] as? Long ?: defValue

        override fun getFloat(
            key: String,
            defValue: Float,
        ): Float = values[key] as? Float ?: defValue

        override fun getBoolean(
            key: String,
            defValue: Boolean,
        ): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String) = values.containsKey(key)

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = Editor()

        private inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clear = false

            override fun putString(
                key: String,
                value: String?,
            ): SharedPreferences.Editor =
                apply {
                    if (value == null) removals += key else pending[key] = value
                }

            override fun putStringSet(
                key: String,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor =
                apply {
                    if (values == null) removals += key else pending[key] = values.toSet()
                }

            override fun putInt(
                key: String,
                value: Int,
            ): SharedPreferences.Editor = apply { pending[key] = value }

            override fun putLong(
                key: String,
                value: Long,
            ): SharedPreferences.Editor = apply { pending[key] = value }

            override fun putFloat(
                key: String,
                value: Float,
            ): SharedPreferences.Editor = apply { pending[key] = value }

            override fun putBoolean(
                key: String,
                value: Boolean,
            ): SharedPreferences.Editor = apply { pending[key] = value }

            override fun remove(key: String): SharedPreferences.Editor = apply { removals += key }

            override fun clear(): SharedPreferences.Editor = apply { clear = true }

            override fun commit(): Boolean {
                if (clear) values.clear()
                removals.forEach { values.remove(it) }
                values.putAll(pending)
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }

    private fun fixture(
        prefs: FakePrefs = FakePrefs(),
        secrets: FakeSecrets = FakeSecrets(),
        store: FuturesStore = InMemoryFuturesStore(),
    ) = FuturesSettings(prefs, secrets, store)

    @Test fun dayStartRechecksOnlyTheActiveAccount() =
        runBlocking {
            val settings = fixture()
            assertFalse(settings.hasCredentials())
            val before = settings.accountRevision.value
            settings.setKey(FuturesEnv.REAL, "other", "unused")
            assertEquals(before, settings.accountRevision.value)
            settings.setKey(FuturesEnv.DEMO, "sample", "sample")
            assertTrue(settings.hasCredentials())
            assertEquals(before + 1, settings.accountRevision.value)
            settings.clearKey(FuturesEnv.DEMO)
            assertFalse(settings.hasCredentials())
            assertEquals(before + 2, settings.accountRevision.value)
            settings.setUseTestnet(false, confirmed = true)
            assertTrue(settings.hasCredentials())
            assertEquals(before + 3, settings.accountRevision.value)
        }

    @Test fun `the virtual limit and its reset are kept`() {
        val settings = fixture()
        settings.setPaperStart(250)
        settings.resetPaper(42L)
        assertEquals(250, settings.paperStart.value)
        assertEquals(42L, settings.paperResetAt.value)
        assertTrue(runCatching { settings.setPaperStart(0) }.isFailure)
    }

    @Test fun `defaults match the spec`() {
        val settings = fixture()
        assertEquals(RuleSet(), settings.rules.value)
        assertTrue(settings.useTestnet.value)
        assertEquals("https://demo-fapi.binance.com", settings.baseUrl)
        assertEquals(24, settings.paperAnalysisLimit.value)
        assertEquals(1000, settings.paperStart.value)
        assertEquals(0L, settings.paperResetAt.value)
        assertFalse(settings.scanEnabled.value)
        assertEquals(listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT"), settings.watchlist.value)
        assertEquals(60, settings.scanIntervalMin.value)
    }

    @Test fun `loosening without confirmation throws`() {
        val settings = fixture()
        assertThrows(IllegalStateException::class.java) { settings.setThreshold(RuleKey.R8B, 2.0, false) }
        assertEquals(2.5, settings.rules.value.r8bMinRr, 0.0)
    }

    @Test fun `tightening from a card needs no device confirmation but is recorded`() {
        val store = InMemoryFuturesStore()
        val settings = fixture(store = store)
        settings.tighten(RuleKey.R8B, 3.0)
        assertEquals(3.0, settings.rules.value.r8bMinRr, 0.0)
        val change = store.ruleChanges().single()
        assertEquals("R8b", change.key)
        assertEquals(2.5, change.old!!, 0.0)
        assertEquals(3.0, change.new!!, 0.0)
        assertEquals("promotion", change.by)
    }

    @Test fun automaticEntryNeedsConfirmationAndResetsWithAccount() =
        runBlocking {
            val settings = fixture()
            assertEquals(null, settings.autoEntryContext.value)
            assertThrows(IllegalArgumentException::class.java) { settings.setAutoEntry("demo") }
            settings.setAutoEntry("demo", confirmed = true)
            assertEquals("demo", settings.autoEntryContext.value)
            settings.setUseTestnet(false, true)
            assertEquals(null, settings.autoEntryContext.value)
        }

    @Test fun `switching to the real endpoint needs confirmation`() =
        runBlocking {
            val settings = fixture()
            assertThrows(IllegalStateException::class.java) { runBlocking { settings.setUseTestnet(false, false) } }
            assertTrue(settings.useTestnet.value)
            settings.setUseTestnet(false, true)
            assertFalse(settings.useTestnet.value)
            assertEquals("https://fapi.binance.com", settings.baseUrl)
        }

    @Test fun `every change appends a rule change`() {
        val store = InMemoryFuturesStore()
        val settings = fixture(store = store)
        settings.setThreshold(RuleKey.R8B, 3.0, false)
        settings.setThreshold(RuleKey.R2, 0.25, true)
        assertEquals(2, store.ruleChanges().size)
    }

    /** The version before the loss limits left every value out that was its default: 25 and 5. */
    @Test fun `an update keeps the loss limits that were in force without being written down`() {
        val prefs = FakePrefs()
        prefs.values["rules"] = """{"leverage":8,"r8bMinRr":2.0}"""
        val rules = fixture(prefs = prefs).rules.value
        assertEquals(25.0 to 5.0, rules.h4DailyLossPct to rules.r6RiskPct)
        assertEquals(8 to 2.0, rules.leverage to rules.r8bMinRr)
        assertEquals("the new limit starts at its start value", 15.0, rules.h9DrawdownPct, 0.0)

        prefs.values["rules"] = """{"h4DailyLossPct":12.0,"r6RiskPct":1.5}"""
        fixture(prefs = prefs).rules.value.let { assertEquals("written values stay", 12.0 to 1.5, it.h4DailyLossPct to it.r6RiskPct) }
    }

    @Test fun `what an update kept is still in force after the next change and restart`() {
        val prefs = FakePrefs()
        prefs.values["rules"] = """{"leverage":8}"""
        fixture(prefs = prefs).setDailyTradeLimit(3, true)
        val rules = fixture(prefs = prefs).rules.value
        assertEquals(3, rules.r8aTradesPerDay)
        assertEquals(25.0 to 5.0, rules.h4DailyLossPct to rules.r6RiskPct)
        fixture(prefs = prefs).setLossRule(FuturesSetting.DAILY_LOSS, 5.0, confirmed = false)
        assertEquals("a five chosen later is a five", 5.0, fixture(prefs = prefs).rules.value.h4DailyLossPct, 0.0)
    }

    @Test fun `with nothing stored the limits begin at the start values`() {
        val rules = fixture().rules.value
        assertEquals(5.0 to 2.0, rules.h4DailyLossPct to rules.r6RiskPct)
        assertEquals(15.0 to 10, rules.h9DrawdownPct to rules.leverageCeiling)
    }

    @Test fun `an update keeps a leverage chosen before there was a ceiling and starts the other limits`() {
        val prefs = FakePrefs()
        prefs.values["rules"] = """{"leverage":25,"r6RiskPct":4.0}"""
        val settings = fixture(prefs = prefs)
        val rules = settings.rules.value
        assertEquals(25 to 25, rules.leverage to rules.leverageCeiling)
        assertEquals("a chosen risk stays", 4.0, rules.r6RiskPct, 0.0)
        assertEquals(25.0 to 15.0, rules.h4DailyLossPct to rules.h9DrawdownPct)
        settings.setLossRule(FuturesSetting.LEVERAGE_CEILING, 12.0, confirmed = false)
        assertEquals(12, fixture(prefs = prefs).rules.value.leverage)
        assertEquals("a small leverage starts under the usual ceiling", 10, fixture().rules.value.leverageCeiling)
    }

    @Test fun `the user widens a loss limit only with the phone lock and stays within the hard caps`() {
        val store = InMemoryFuturesStore()
        val settings = fixture(store = store)
        for (setting in listOf(FuturesSetting.DAILY_LOSS, FuturesSetting.DRAWDOWN, FuturesSetting.LEVERAGE_CEILING)) {
            settings.setLossRule(setting, 4.0, confirmed = false)
            assertEquals("4", settings.currentSettingValue(setting))
            assertThrows(IllegalStateException::class.java) { settings.setLossRule(setting, 9.0, confirmed = false) }
            settings.setLossRule(setting, 9.0, confirmed = true)
            assertEquals("9", settings.currentSettingValue(setting))
            assertThrows(IllegalArgumentException::class.java) { settings.setLossRule(setting, 126.0, confirmed = true) }
        }
        assertTrue(store.ruleChanges().all { it.by == "user" })
        assertEquals(6, store.ruleChanges().size)
    }

    @Test fun `leverage margin and count settings are persisted with history`() {
        val store = InMemoryFuturesStore()
        val settings = fixture(store = store)
        settings.setLeverage(10, true)
        settings.setMarginMode("isolated", true)
        settings.setLossLimit(3, 12, true)
        settings.setDailyTradeLimit(2, true)
        val current = settings.rules.value
        assertEquals(10, current.leverage)
        assertEquals("isolated", current.marginMode)
        assertEquals(3, current.r5Losses)
        assertEquals(12, current.r5PauseHours)
        assertEquals(2, current.r8aTradesPerDay)
        assertEquals(5, store.ruleChanges().map { it.id }.toSet().size)
        val margin = store.ruleChanges().single { it.key == "marginMode" }
        assertEquals("cross", margin.oldText)
        assertEquals("isolated", margin.newText)
        assertTrue(store.ruleChanges().any { it.key == "R5_pauseHours" && it.old == 24.0 && it.new == 12.0 })
    }

    @Test fun `changing account context invalidates open approvals and cards`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val settings = fixture(store = store)
            store.saveProposal(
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
                    contextId = "old-context",
                ),
            )
            store.saveCard(Card.NewRule("card-1", "L1"))
            settings.setKey(FuturesEnv.DEMO, "new-key", "new-secret")
            assertEquals(ProposalStatus.BLOCKED, store.proposal("p1")!!.status)
            assertTrue(store.openCards().isEmpty())
        }

    @Test fun `key is stored in secrets not prefs`() =
        runBlocking {
            val prefs = FakePrefs()
            val secrets = FakeSecrets()
            val settings = fixture(prefs, secrets)
            settings.setKey(FuturesEnv.DEMO, "api-key", "super-secret")
            assertEquals("api-key", secrets.stored["binance_demo_key"])
            assertEquals("super-secret", secrets.stored["binance_demo_secret"])
            assertFalse(prefs.values.toString().contains("api-key"))
            assertFalse(prefs.values.toString().contains("super-secret"))
            assertTrue(settings.hasCredentials())
        }

    @Test fun clearingAKeyRemovesOnlyThatEnvironmentsKey() =
        runBlocking {
            val secrets = FakeSecrets()
            val settings = fixture(secrets = secrets)
            settings.setKey(FuturesEnv.DEMO, "demo-key", "demo-secret")
            settings.setKey(FuturesEnv.REAL, "real-key", "real-secret")
            settings.clearKey(FuturesEnv.DEMO)
            assertFalse(settings.hasCredentials(FuturesEnv.DEMO))
            assertEquals(null, secrets.stored["binance_demo_key"])
            assertEquals(null, secrets.stored["binance_demo_secret"])
            assertEquals("real-key" to "real-secret", settings.credentials(FuturesEnv.REAL))
        }

    @Test fun clearingTheActiveKeyInvalidatesOpenCards() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val settings = fixture(store = store)
            settings.setKey(FuturesEnv.DEMO, "demo-key", "demo-secret")
            store.saveCard(Card.NewRule("card-1", "L1"))
            settings.clearKey(FuturesEnv.DEMO)
            assertTrue(store.openCards().isEmpty())
        }

    @Test fun legacyManualListIsFallback() {
        val prefs = FakePrefs()
        prefs.values["watchlist"] = setOf("ADAUSDT")
        assertEquals(listOf("ADAUSDT"), fixture(prefs).watchlist.value)
    }

    @Test fun autoListWinsAndKeepsOrder() {
        val prefs = FakePrefs()
        prefs.values["watchlist"] = setOf("ADAUSDT")
        val settings = fixture(prefs)
        settings.setAutoWatchlist(listOf("ETHUSDT", "BTCUSDT"), 5L)
        assertEquals(listOf("ETHUSDT", "BTCUSDT"), settings.watchlist.value)
        assertEquals(5L, settings.watchlistUpdatedAt.value)
        val reloaded = fixture(prefs)
        assertEquals(listOf("ETHUSDT", "BTCUSDT"), reloaded.watchlist.value)
        assertEquals(5L, reloaded.watchlistUpdatedAt.value)
    }

    @Test fun emptyAutoListIgnored() {
        val settings = fixture()
        settings.setAutoWatchlist(emptyList(), 5L)
        assertEquals(5, settings.watchlist.value.size)
        assertEquals(null, settings.watchlistUpdatedAt.value)
    }

    /** G1/D6: broken stored rules must fail closed (block trading), never reset to defaults. */
    @Test fun brokenStoredRulesFailClosed() {
        val prefs = FakePrefs()
        prefs.values["rules"] = "{not json"
        val settings = fixture(prefs)
        assertEquals(0, settings.rules.value.r8aTradesPerDay)
        val input =
            GateInput(
                symbol = "LINKUSDT",
                side = Side.SHORT,
                entry = 10.36,
                stop = 10.50,
                tp = 9.95,
                invalidation = null,
                trend4h = Trend.DOWN,
                atr1h = 0.115,
                atr3d = null,
                wick = 10.447,
                btc24hPct = 1.0,
                qtyStep = 0.01,
            )
        val account = AccountState(19.4, 19.4, 0, 0, null, 0, 0, emptySet())
        val gate = OrderGate.check(input, account, settings.rules.value, GateMode.REAL, 1_700_000_000_000L)
        assertFalse(gate.go)
        assertTrue(gate.blocks.toString(), gate.blocks.any { it.rule == "RULE" })
    }

    @Test fun missingStoredRulesUseDefaults() {
        val settings = fixture(FakePrefs())
        assertEquals(RuleSet(), settings.rules.value)
    }

    @Test fun resavingTheDailyLimitRecoversFromBlockedRules() {
        val prefs = FakePrefs()
        prefs.values["rules"] = "{not json"
        val settings = fixture(prefs)
        settings.setDailyTradeLimit(2, confirmed = true)
        assertEquals(2, settings.rules.value.r8aTradesPerDay)
        assertEquals(2, fixture(prefs).rules.value.r8aTradesPerDay)
    }

    @Test fun testnetSwitchInvalidatesCache() =
        runBlocking {
            val prefs = FakePrefs()
            val settings = fixture(prefs)
            settings.setAutoWatchlist(listOf("ETHUSDT"), 5L)
            settings.setUseTestnet(false, confirmed = true)
            assertEquals(null, settings.watchlistUpdatedAt.value)
            assertEquals(null, fixture(prefs).watchlistUpdatedAt.value)
            assertEquals(listOf("ETHUSDT"), settings.watchlist.value)
        }
}
