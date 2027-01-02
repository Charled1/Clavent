package dev.clavent.futures

import android.content.SharedPreferences
import dev.clavent.diag.DiagLog
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Where orders go: the real Binance account, or the Binance Demo exchange. Each keeps its own API key. */
enum class FuturesEnv { REAL, DEMO }

/** Who made a settings change, why, and how it was approved (only old approval cards carry an approval, ADR-0079). */
data class SettingsChangeMeta(
    val by: String = "user",
    val reason: String = "settings",
    val approval: String? = null,
    val oldText: String? = null,
    val newText: String? = null,
    val ruleKey: String? = null,
    val rejected: Boolean = false,
    val evidence: ChangeEvidence? = null,
    val undoes: String? = null,
    val lessonsUsed: List<String> = emptyList(),
)

class FuturesSettings(
    private val prefs: SharedPreferences,
    private val secrets: ProviderSecrets,
    private val store: FuturesStore,
    private val contextMutex: Mutex = Mutex(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // Defaults are written out, so a later version can tell what the user had from what the code assumed.
    private val json =
        Json {
            ignoreUnknownKeys = false
            encodeDefaults = true
        }

    /** The agent, the learning loop and the settings screen all write: one read-change-save at a time. */
    private val writeLock = Any()
    private var stored: RuleSet = loadRules()
    private val _rules = MutableStateFlow(stored.inForce())

    /** The rules in force: what is stored, with the leverage held under its ceiling. */
    val rules: StateFlow<RuleSet> = _rules.asStateFlow()

    /** The three limits that are plain rule fields (ADR-0103); risk per trade is [setThreshold] with R6. */
    fun setLossRule(
        setting: FuturesSetting,
        value: Double,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ): RuleChange? =
        synchronized(writeLock) {
            val canonical = setting.validate(FuturesSetting.canonicalNumber(value)).getOrThrow().toDouble()
            val old = currentSettingValue(setting).toDouble()
            if (canonical > old && !confirmed) throw IllegalStateException("a wider loss limit requires device confirmation")
            val change: (RuleSet) -> RuleSet =
                when (setting) {
                    FuturesSetting.DAILY_LOSS -> { r -> r.copy(h4DailyLossPct = canonical) }
                    FuturesSetting.DRAWDOWN -> { r -> r.copy(h9DrawdownPct = canonical) }
                    FuturesSetting.LEVERAGE_CEILING -> { r -> r.copy(leverageCeiling = canonical.toInt()) }
                    else -> throw IllegalArgumentException("$setting is no loss limit")
                }
            if (canonical == old) null else updateRules(change, setting.historyKey(), old, canonical, meta)
        }

    private val _useTestnet = MutableStateFlow(prefs.getBoolean(KEY_TESTNET, true))
    val useTestnet: StateFlow<Boolean> = _useTestnet.asStateFlow()
    private val _paperAnalysisLimit = MutableStateFlow(prefs.getInt(KEY_PAPER_LIMIT, 24))
    val paperAnalysisLimit: StateFlow<Int> = _paperAnalysisLimit.asStateFlow()
    private val _paperStart = MutableStateFlow(prefs.getInt(KEY_PAPER_START, 1_000))

    /** The virtual portfolio's limit in USDT. */
    val paperStart: StateFlow<Int> = _paperStart.asStateFlow()
    private val _paperResetAt = MutableStateFlow(prefs.getLong(KEY_PAPER_RESET, 0L))
    val paperResetAt: StateFlow<Long> = _paperResetAt.asStateFlow()

    // Local user preference only. Never expose this through FuturesSetting or agent rules.
    private val _autoEntryContext = MutableStateFlow(prefs.getString(KEY_AUTO_ENTRY, null))
    val autoEntryContext = _autoEntryContext.asStateFlow()

    fun setAutoEntry(
        contextId: String?,
        confirmed: Boolean = false,
    ) {
        require(contextId == null || (confirmed && contextId.isNotBlank()))
        _autoEntryContext.value = contextId
        prefs.edit().putString(KEY_AUTO_ENTRY, contextId).apply()
    }

    private val _scanEnabled = MutableStateFlow(prefs.getBoolean(KEY_SCAN_ENABLED, false))
    val scanEnabled: StateFlow<Boolean> = _scanEnabled.asStateFlow()
    private val _watchlist = MutableStateFlow(loadWatchlist())
    val watchlist: StateFlow<List<String>> = _watchlist.asStateFlow()
    private val _watchlistUpdatedAt = MutableStateFlow(prefs.getLong(KEY_AUTO_WATCHLIST_AT, -1L).takeIf { it >= 0 })

    /** When the automatic list was last fetched; null means never, or the endpoint changed since. */
    val watchlistUpdatedAt: StateFlow<Long?> = _watchlistUpdatedAt.asStateFlow()
    private val _scanIntervalMin = MutableStateFlow(prefs.getInt(KEY_SCAN_INTERVAL, 60))
    val scanIntervalMin: StateFlow<Int> = _scanIntervalMin.asStateFlow()

    val baseUrl: String
        get() = if (_useTestnet.value) TESTNET_URL else REAL_URL

    val activeEnv: FuturesEnv
        get() = if (_useTestnet.value) FuturesEnv.DEMO else FuturesEnv.REAL

    init {
        migrateLegacyKey()
    }

    fun setThreshold(
        key: RuleKey,
        value: Double,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ) {
        require(value.isFinite()) { "threshold must be finite" }
        applyThreshold(key, value, confirmed, meta)
    }

    fun tighten(
        key: RuleKey,
        value: Double,
    ) {
        require(value.isFinite()) { "threshold must be finite" }
        val old = _rules.value.value(key)
        if (!isTighter(key, value, old)) throw IllegalStateException("card change must tighten the rule")
        applyThreshold(key, value, true, SettingsChangeMeta(by = "promotion", reason = "promotion"))
    }

    /**
     * A threshold learned from experiments (user decision 2026-11-29): tightening applies directly, loosening only with
     * device confirmation. Recorded as a learning change, revertable from the history like any other.
     */
    fun applyLearned(
        key: RuleKey,
        value: Double,
        confirmed: Boolean,
    ) {
        require(value.isFinite()) { "threshold must be finite" }
        applyThreshold(key, value, confirmed, SettingsChangeMeta(by = "learning", reason = "experiment"))
    }

    suspend fun setUseTestnet(
        value: Boolean,
        confirmed: Boolean,
    ) {
        contextMutex.withLock {
            if (!value && !confirmed) throw IllegalStateException("real endpoint requires device confirmation")
            if (_useTestnet.value == value) return@withLock
            _useTestnet.value = value
            // The cached Top 20 came from the other endpoint: keep it as a fallback but fetch again.
            _watchlistUpdatedAt.value = null
            prefs.edit().putBoolean(KEY_TESTNET, value).remove(KEY_AUTO_WATCHLIST_AT).apply()
            invalidateApprovals()
        }
    }

    /** Stores [env]'s key. Only a change to the key orders currently use invalidates open approvals. */
    suspend fun setKey(
        env: FuturesEnv,
        apiKey: String,
        secret: String,
    ) {
        require(apiKey.isNotBlank() && secret.isNotBlank()) { "API key and secret are required" }
        contextMutex.withLock {
            val (keyName, secretName) = names(env)
            val normalizedKey = apiKey.trim()
            val normalizedSecret = secret.trim()
            if (secrets.get(keyName) == normalizedKey && secrets.get(secretName) == normalizedSecret) return@withLock
            secrets.put(keyName, normalizedKey)
            secrets.put(secretName, normalizedSecret)
            if (env == activeEnv) invalidateApprovals()
        }
    }

    /** Forgets [env]'s key. Removing the key orders currently use invalidates open approvals, like a change does. */
    suspend fun clearKey(env: FuturesEnv) {
        contextMutex.withLock {
            val (keyName, secretName) = names(env)
            if (secrets.get(keyName) == null && secrets.get(secretName) == null) return@withLock
            secrets.put(keyName, null)
            secrets.put(secretName, null)
            if (env == activeEnv) invalidateApprovals()
        }
    }

    fun hasCredentials(env: FuturesEnv = activeEnv): Boolean = credentials(env) != null

    fun credentials(env: FuturesEnv = activeEnv): Pair<String, String>? {
        val (keyName, secretName) = names(env)
        val key = secrets.get(keyName)
        val secret = secrets.get(secretName)
        return if (key.isNullOrBlank() || secret.isNullOrBlank()) null else key to secret
    }

    private fun names(env: FuturesEnv) =
        when (env) {
            FuturesEnv.REAL -> KEY_REAL_API to KEY_REAL_SECRET
            FuturesEnv.DEMO -> KEY_DEMO_API to KEY_DEMO_SECRET
        }

    /** The old single key belonged to whichever endpoint was selected when it was saved; it never overwrites a key. */
    private fun migrateLegacyKey() {
        val key = secrets.get(KEY_NAME_API)
        val secret = secrets.get(KEY_NAME_SECRET)
        if (key == null && secret == null) return
        if (!key.isNullOrBlank() && !secret.isNullOrBlank() && credentials(activeEnv) == null) {
            val (keyName, secretName) = names(activeEnv)
            secrets.put(keyName, key)
            secrets.put(secretName, secret)
        }
        secrets.put(KEY_NAME_API, null)
        secrets.put(KEY_NAME_SECRET, null)
    }

    // Carries no key material. The scheduler rechecks the active account on each change.
    private val _accountRevision = MutableStateFlow(0L)
    val accountRevision: StateFlow<Long> = _accountRevision.asStateFlow()

    private fun invalidateApprovals() {
        _accountRevision.value += 1
        setAutoEntry(null)
        store.proposals(Int.MAX_VALUE)
            .filter { it.status == ProposalStatus.OPEN }
            .forEach { proposal ->
                store.saveProposal(
                    proposal.copy(
                        status = ProposalStatus.BLOCKED,
                        gate =
                            GateResult(
                                false,
                                listOf(Finding("KEY", "account context changed")),
                                emptyList(),
                                emptyList(),
                                null,
                            ),
                    ),
                )
            }
        store.openCards().forEach { store.resolveCard(it.id, false) }
    }

    fun setLeverage(
        value: Int,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ): RuleChange? =
        synchronized(writeLock) {
            require(value in 1..FuturesCaps.MAX_LEVERAGE) {
                "leverage must be between 1 and ${FuturesCaps.MAX_LEVERAGE}"
            }
            val current = _rules.value
            require(value <= current.leverageCeiling) {
                "leverage is held at the ceiling of ${current.leverageCeiling}; raise LEVERAGE_CEILING first"
            }
            if (value > current.leverage && !confirmed) {
                throw IllegalStateException("increasing leverage requires device confirmation")
            }
            updateRules(
                { it.copy(leverage = value) },
                "leverage",
                current.leverage.toDouble(),
                value.toDouble(),
                meta,
            )
        }

    fun setMarginMode(
        value: String,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ): RuleChange? =
        synchronized(writeLock) {
            require(value == "cross" || value == "isolated") { "margin mode must be cross or isolated" }
            if (!confirmed) throw IllegalStateException("margin mode change requires device confirmation")
            val current = _rules.value
            updateRules(
                { it.copy(marginMode = value) },
                "marginMode",
                null,
                null,
                meta.copy(oldText = current.marginMode, newText = value),
            )
        }

    fun setLossLimit(
        losses: Int,
        pauseHours: Int,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ): RuleChange? =
        synchronized(writeLock) {
            require(losses > 0 && pauseHours > 0) { "loss limit and pause must be positive" }
            val current = _rules.value
            if ((losses > current.r5Losses || pauseHours > current.r5PauseHours) && !confirmed) {
                throw IllegalStateException("loosening the loss limit requires device confirmation")
            }
            save { it.copy(r5Losses = losses, r5PauseHours = pauseHours) }
            val count =
                if (current.r5Losses != losses) {
                    appendChange("R5_losses", current.r5Losses.toDouble(), losses.toDouble(), meta)
                } else {
                    null
                }
            val pause =
                if (current.r5PauseHours != pauseHours) {
                    appendChange("R5_pauseHours", current.r5PauseHours.toDouble(), pauseHours.toDouble(), meta)
                } else {
                    null
                }
            pause ?: count
        }

    fun setDailyTradeLimit(
        value: Int,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ): RuleChange? =
        synchronized(writeLock) {
            require(value > 0) { "daily trade limit must be positive" }
            val current = _rules.value
            if (value > current.r8aTradesPerDay && !confirmed) {
                throw IllegalStateException(
                    "increasing the daily limit requires device confirmation",
                )
            }
            updateRules(
                { it.copy(r8aTradesPerDay = value) },
                "R8a_tradesPerDay",
                current.r8aTradesPerDay.toDouble(),
                value.toDouble(),
                meta,
            )
        }

    fun setOpenPositionLimit(
        value: Int,
        confirmed: Boolean,
        meta: SettingsChangeMeta = SettingsChangeMeta(),
    ): RuleChange? =
        synchronized(writeLock) {
            require(value in 1..FuturesCaps.MAX_OPEN_POSITIONS) { "open positions must be between 1 and ${FuturesCaps.MAX_OPEN_POSITIONS}" }
            val current = _rules.value
            if (value > current.h1OpenPositions && !confirmed) {
                throw IllegalStateException("allowing more open positions requires device confirmation")
            }
            updateRules(
                { it.copy(h1OpenPositions = value) },
                "H1_openPositions",
                current.h1OpenPositions.toDouble(),
                value.toDouble(),
                meta,
            )
        }

    /** The canonical current value of [setting], the same form proposals carry. */
    fun currentSettingValue(setting: FuturesSetting): String = setting.currentValue(_rules.value, _scanIntervalMin.value, _paperStart.value, _paperAnalysisLimit.value)

    /**
     * Sets any futures setting to a canonical or raw value and records who did it and why. The same bounds apply to
     * everyone: the agent, an undo and an old approval card. Returns the history record, or null when the value already
     * is the current one.
     */
    fun applySetting(
        setting: FuturesSetting,
        newValue: String,
        meta: SettingsChangeMeta,
    ): RuleChange? {
        val canonical =
            setting.validate(newValue).getOrElse { throw IllegalArgumentException(it.message) }
        return synchronized(writeLock) {
            if (canonical == currentSettingValue(setting)) return@synchronized null
            when (setting) {
                FuturesSetting.LEVERAGE -> setLeverage(canonical.toInt(), true, meta)
                FuturesSetting.MARGIN_MODE -> setMarginMode(canonical, true, meta)
                FuturesSetting.DAILY_TRADE_LIMIT -> setDailyTradeLimit(canonical.toInt(), true, meta)
                FuturesSetting.OPEN_POSITION_LIMIT -> setOpenPositionLimit(canonical.toInt(), true, meta)
                FuturesSetting.DAILY_LOSS, FuturesSetting.DRAWDOWN, FuturesSetting.LEVERAGE_CEILING ->
                    setLossRule(setting, canonical.toDouble(), true, meta)
                FuturesSetting.LOSS_COUNT ->
                    setLossLimit(canonical.toInt(), _rules.value.r5PauseHours, true, meta)
                FuturesSetting.LOSS_PAUSE_HOURS ->
                    setLossLimit(_rules.value.r5Losses, canonical.toInt(), true, meta)
                FuturesSetting.SCAN_INTERVAL_MIN -> {
                    val old = _scanIntervalMin.value
                    setScanIntervalMin(canonical.toInt())
                    appendChange(setting.historyKey(), old.toDouble(), canonical.toDouble(), meta)
                }
                FuturesSetting.PAPER_START -> {
                    val old = _paperStart.value
                    setPaperStart(canonical.toInt())
                    appendChange(setting.historyKey(), old.toDouble(), canonical.toDouble(), meta)
                }
                FuturesSetting.PAPER_ANALYSIS_LIMIT -> {
                    val old = _paperAnalysisLimit.value
                    setPaperAnalysisLimit(canonical.toInt())
                    appendChange(setting.historyKey(), old.toDouble(), canonical.toDouble(), meta)
                }
                else -> applyThreshold(setting.ruleKey!!, canonical.toDouble(), true, meta)
            }
        }
    }

    /** True while the stored rules could not be read: trading stays blocked until the user saves them again. */
    fun rulesUnreadable(): Boolean = _rules.value == RuleSet.BLOCKED

    /** Records a setting card the user rejected (from before ADR-0079). Nothing is applied; the record says so. */
    fun recordSettingRejection(
        setting: FuturesSetting,
        oldValue: String,
        newValue: String,
        reason: String,
    ) {
        val numeric = setting.kind != FuturesSetting.Kind.TEXT
        appendChange(
            setting.historyKey(),
            if (numeric) oldValue.toDoubleOrNull() else null,
            if (numeric) newValue.toDoubleOrNull() else null,
            SettingsChangeMeta(
                by = "agent",
                reason = reason,
                ruleKey = setting.ruleKey?.name,
                oldText = if (numeric) null else oldValue,
                newText = if (numeric) null else newValue,
                rejected = true,
            ),
        )
    }

    fun setPaperAnalysisLimit(value: Int) {
        require(value > 0) { "paper analysis limit must be positive" }
        _paperAnalysisLimit.value = value
        prefs.edit().putInt(KEY_PAPER_LIMIT, value).apply()
    }

    fun setPaperStart(value: Int) {
        require(value > 0) { "virtual portfolio limit must be positive" }
        _paperStart.value = value
        prefs.edit().putInt(KEY_PAPER_START, value).apply()
    }

    /** Starts a new virtual portfolio at the full limit; past trades and lessons stay. */
    fun resetPaper(now: Long) {
        _paperResetAt.value = now
        prefs.edit().putLong(KEY_PAPER_RESET, now).apply()
    }

    /** When the agent last had time of its own to look for strategies (ADR-0080). */
    var strategyWorkshopAt: Long
        get() = prefs.getLong(KEY_WORKSHOP_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_WORKSHOP_AT, value).apply()

    fun setScanEnabled(value: Boolean) {
        _scanEnabled.value = value
        prefs.edit().putBoolean(KEY_SCAN_ENABLED, value).apply()
    }

    /** Stores the automatic Top 20 fetched at [at]. An empty list never replaces a working one. */
    fun setAutoWatchlist(
        symbols: List<String>,
        at: Long,
    ) {
        val normalized = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        if (normalized.isEmpty()) return
        _watchlist.value = normalized
        _watchlistUpdatedAt.value = at
        prefs.edit().putString(KEY_AUTO_WATCHLIST, normalized.joinToString(",")).putLong(KEY_AUTO_WATCHLIST_AT, at).apply()
    }

    fun setScanIntervalMin(value: Int) {
        require(value > 0) { "scan interval must be positive" }
        _scanIntervalMin.value = value
        prefs.edit().putInt(KEY_SCAN_INTERVAL, value).apply()
    }

    fun ruleChanges(): List<RuleChange> = store.ruleChanges()

    private fun applyThreshold(
        key: RuleKey,
        value: Double,
        confirmed: Boolean,
        meta: SettingsChangeMeta,
    ): RuleChange? =
        synchronized(writeLock) {
            val old = _rules.value.value(key)
            if (old == value) return@synchronized null
            if (!isTighter(key, value, old) && !confirmed) {
                throw IllegalStateException("loosening a rule requires device confirmation")
            }
            save { it.withValue(key, value) }
            appendChange(key.id, old, value, meta.copy(ruleKey = key.name))
        }

    /** Changes what is stored; a leverage above a lowered ceiling stays stored and is only held back. */
    private fun save(change: (RuleSet) -> RuleSet) {
        val updated = change(stored)
        if (updated == stored) return
        stored = updated
        _rules.value = updated.inForce()
        prefs.edit().putString(KEY_RULES, json.encodeToString(updated)).apply()
    }

    private fun updateRules(
        change: (RuleSet) -> RuleSet,
        key: String,
        old: Double?,
        value: Double?,
        meta: SettingsChangeMeta,
    ): RuleChange? {
        if (change(_rules.value) == _rules.value) return null
        save(change)
        return appendChange(key, old, value, meta)
    }

    private fun appendChange(
        key: String,
        old: Double?,
        value: Double?,
        meta: SettingsChangeMeta,
    ): RuleChange {
        val change =
            RuleChange(
                at = clock(),
                key = key,
                old = old,
                new = value,
                by = meta.by,
                reason = meta.reason,
                ruleKey = meta.ruleKey,
                oldText = meta.oldText,
                newText = meta.newText,
                approval = meta.approval,
                rejected = meta.rejected,
                evidence = meta.evidence,
                undoes = meta.undoes,
                lessonsUsed = meta.lessonsUsed,
            )
        store.appendRuleChange(change)
        return change
    }

    private fun isTighter(
        key: RuleKey,
        value: Double,
        old: Double,
    ): Boolean = if (key.tightenIsLower) value < old else value > old

    private fun loadRules(): RuleSet {
        val raw = prefs.getString(KEY_RULES, null) ?: return RuleSet()
        // G1/D6: broken stored rules fail closed — trading stays blocked (every gate
        // check reports RULE/thresholds invalid) until the user re-saves a daily limit,
        // instead of silently resetting stricter thresholds to the defaults. The raw
        // value itself is never logged (it may be partially a secret-adjacent blob).
        return runCatching {
            val rules = json.decodeFromString<RuleSet>(raw)
            val written = json.parseToJsonElement(raw).jsonObject.keys
            if ("leverageCeiling" in written) return@runCatching rules
            // Written before ADR-0103, when a value equal to its default was left out: what is missing was in force at the
            // old default. A leverage above the new ceiling stays in force too: the ceiling starts there.
            rules.copy(
                h4DailyLossPct = if ("h4DailyLossPct" in written) rules.h4DailyLossPct else OLD_DAILY_LOSS_PCT,
                r6RiskPct = if ("r6RiskPct" in written) rules.r6RiskPct else OLD_RISK_PCT,
                leverageCeiling = maxOf(rules.leverageCeiling, minOf(rules.leverage, FuturesCaps.MAX_LEVERAGE)),
            )
        }.getOrElse {
            DiagLog.error("futures-rules", "stored rules unreadable; trading blocked until rules are re-saved")
            RuleSet.BLOCKED
        }
    }

    /** Automatic list first, then the old manual list (migration only), then a fixed default; never empty. */
    private fun loadWatchlist(): List<String> =
        prefs.getString(KEY_AUTO_WATCHLIST, null)?.split(",")?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
            ?: prefs.getStringSet(KEY_WATCHLIST, null)?.toList()?.sorted()?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_WATCHLIST

    companion object {
        private const val TESTNET_URL = "https://demo-fapi.binance.com"
        private const val REAL_URL = "https://fapi.binance.com"
        private const val KEY_RULES = "rules"
        private const val OLD_DAILY_LOSS_PCT = 25.0
        private const val OLD_RISK_PCT = 5.0
        private const val KEY_TESTNET = "use_testnet"
        private const val KEY_PAPER_START = "paper_start"
        private const val KEY_PAPER_RESET = "paper_reset_at"
        private const val KEY_PAPER_LIMIT = "paper_analysis_limit"
        private const val KEY_AUTO_ENTRY = "auto_entry_context"
        private const val KEY_SCAN_ENABLED = "scan_enabled"
        private const val KEY_WORKSHOP_AT = "strategy_workshop_at"
        private const val KEY_WATCHLIST = "watchlist"
        private const val KEY_AUTO_WATCHLIST = "auto_watchlist"
        private const val KEY_AUTO_WATCHLIST_AT = "auto_watchlist_at"
        private const val KEY_SCAN_INTERVAL = "scan_interval_min"
        private const val KEY_NAME_API = "binance_futures_key"
        private const val KEY_NAME_SECRET = "binance_futures_secret"
        private const val KEY_REAL_API = "binance_real_key"
        private const val KEY_REAL_SECRET = "binance_real_secret"
        private const val KEY_DEMO_API = "binance_demo_key"
        private const val KEY_DEMO_SECRET = "binance_demo_secret"
        private val DEFAULT_WATCHLIST = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT")
    }
}
