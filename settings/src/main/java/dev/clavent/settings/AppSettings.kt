package dev.clavent.settings

import android.content.Context
import dev.clavent.policy.WorkMode
import dev.clavent.selfadb.PrivilegedBackendChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** User preferences shown in the Settings tab. */
// Public prefs constructor: the :settings test seam (DecisionPersistenceTest in :app).
class AppSettings(private val prefs: android.content.SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("settings", Context.MODE_PRIVATE))

    init {
        // The tablet portfolio link is gone (investment core); drop its old keys.
        prefs.edit().remove("portfolioUrl").remove("portfolioFetchedOn").apply()
    }

    enum class Theme { SYSTEM, LIGHT, DARK }

    /** Chat approval posture. Ask is the safe default; Autonomous only enables AutoPolicy-covered tools. */
    private val _workMode =
        MutableStateFlow(runCatching { WorkMode.valueOf(prefs.getString("workMode", WorkMode.ASK.name)!!) }.getOrDefault(WorkMode.ASK))
    val workMode: StateFlow<WorkMode> = _workMode

    fun setWorkMode(mode: WorkMode) {
        _workMode.value = mode
        prefs.edit().putString("workMode", mode.name).apply()
    }

    private val _theme = MutableStateFlow(runCatching { Theme.valueOf(prefs.getString("theme", "SYSTEM")!!) }.getOrDefault(Theme.SYSTEM))
    val theme: StateFlow<Theme> = _theme

    fun setTheme(t: Theme) {
        _theme.value = t
        prefs.edit().putString("theme", t.name).apply()
    }

    /** What the whole app looks like; the colours, corners and letters live with the theme. */
    enum class Look { CLAVENT, GLASS, PLAIN, NOTEBOOK, CONTRAST }

    private val _look = MutableStateFlow(runCatching { Look.valueOf(prefs.getString("look", Look.CLAVENT.name)!!) }.getOrDefault(Look.CLAVENT))
    val look: StateFlow<Look> = _look

    fun setLook(look: Look) {
        _look.value = look
        prefs.edit().putString("look", look.name).apply()
    }

    enum class LaunchScreen { PERSONAL_AGENT, HOME }

    private val _launchScreen =
        MutableStateFlow(
            runCatching {
                LaunchScreen.valueOf(prefs.getString("launchScreen", LaunchScreen.PERSONAL_AGENT.name)!!)
            }.getOrDefault(LaunchScreen.PERSONAL_AGENT),
        )
    val launchScreen: StateFlow<LaunchScreen> = _launchScreen

    fun setLaunchScreen(screen: LaunchScreen) {
        _launchScreen.value = screen
        prefs.edit().putString("launchScreen", screen.name).apply()
    }

    /** Read replies aloud when the question was spoken. */
    private val _speakReplies = MutableStateFlow(prefs.getBoolean("speakReplies", true))
    val speakReplies: StateFlow<Boolean> = _speakReplies

    fun setSpeakReplies(on: Boolean) {
        _speakReplies.value = on
        prefs.edit().putBoolean("speakReplies", on).apply()
    }

    /** Offer to fill an SMS one-time code into the open code field (each fill is a tap on the offer). */
    private val _otpOffer = MutableStateFlow(prefs.getBoolean("otpOffer", true))
    val otpOffer: StateFlow<Boolean> = _otpOffer

    fun setOtpOffer(on: Boolean) {
        _otpOffer.value = on
        prefs.edit().putBoolean("otpOffer", on).apply()
    }

    /** The setup wizard was finished or dismissed; it never opens by itself again. */
    private val _setupWizardDone = MutableStateFlow(prefs.getBoolean("setupWizardDone", false))
    val setupWizardDone: StateFlow<Boolean> = _setupWizardDone

    fun setSetupWizardDone(on: Boolean) {
        _setupWizardDone.value = on
        prefs.edit().putBoolean("setupWizardDone", on).apply()
    }

    /** The one-time "is this an install already in use?" check before the wizard has run. */
    val setupFirstRunChecked: Boolean get() = prefs.getBoolean("setupFirstRunChecked", false)

    fun markSetupFirstRunChecked() {
        prefs.edit().putBoolean("setupFirstRunChecked", true).apply()
    }

    private val _userName = MutableStateFlow(prefs.getString("userName", "") ?: "")

    /** How the assistant greets the user; empty = no name. */
    val userName: StateFlow<String> = _userName

    fun setUserName(name: String) {
        _userName.value = name.trim()
        prefs.edit().putString("userName", name.trim()).apply()
    }

    private val _suggestionNotifications = MutableStateFlow(prefs.getBoolean("suggestionNotifications", true))
    val suggestionNotifications: StateFlow<Boolean> = _suggestionNotifications

    fun setSuggestionNotifications(on: Boolean) {
        _suggestionNotifications.value = on
        prefs.edit().putBoolean("suggestionNotifications", on).apply()
    }

    // İş 6: Proactive (spec 2026-11-28-proactive-design §5.7).
    private val _proactiveEnabled = MutableStateFlow(prefs.getBoolean("proactiveEnabled", false))
    val proactiveEnabled: StateFlow<Boolean> = _proactiveEnabled

    fun setProactiveEnabled(on: Boolean) {
        _proactiveEnabled.value = on
        prefs.edit().putBoolean("proactiveEnabled", on).apply()
    }

    // E6 (spec 2026-11-28-proactive-consent-design): chosen apps (null: the consent sheet was never saved = none) and the
    // daily cap on Proactive's decision-model requests.
    private val _proactiveApps = MutableStateFlow(prefs.getStringSet("proactiveApps", null)?.toSet())
    val proactiveApps: StateFlow<Set<String>?> = _proactiveApps

    fun setProactiveApps(apps: Set<String>) {
        _proactiveApps.value = apps
        prefs.edit().putStringSet("proactiveApps", apps).apply()
    }

    private val _proactiveDailyRequests =
        MutableStateFlow(prefs.getInt("proactiveDailyRequests", dev.clavent.proactive.ProactiveBudget.DEFAULT_DAILY))
    val proactiveDailyRequests: StateFlow<Int> = _proactiveDailyRequests

    fun setProactiveDailyRequests(n: Int) {
        val v = n.coerceIn(dev.clavent.proactive.ProactiveBudget.RANGE)
        _proactiveDailyRequests.value = v
        prefs.edit().putInt("proactiveDailyRequests", v).apply()
    }

    private fun requestDay() =
        dev.clavent.proactive.RequestDay(
            prefs.getString("proactiveReqDay", null),
            prefs.getInt("proactiveReqCount", 0),
        )

    /** Counts one Proactive model request for today; false (and nothing counted) once today's cap is reached. */
    @Synchronized
    fun takeProactiveRequest(today: java.time.LocalDate = java.time.LocalDate.now()): Boolean {
        val next = dev.clavent.proactive.ProactiveBudget.take(requestDay(), today, _proactiveDailyRequests.value) ?: return false
        prefs.edit().putString("proactiveReqDay", next.day).putInt("proactiveReqCount", next.count).apply()
        return true
    }

    fun proactiveRequestsToday(today: java.time.LocalDate = java.time.LocalDate.now()): Int =
        dev.clavent.proactive.ProactiveBudget.used(requestDay(), today)

    private val _proactiveSources =
        MutableStateFlow(prefs.getStringSet("proactiveSources", null)?.toSet() ?: dev.clavent.proactive.ProactiveEngine.ALL_SOURCES)
    val proactiveSources: StateFlow<Set<String>> = _proactiveSources

    fun setProactiveSource(
        source: String,
        on: Boolean,
    ) {
        val next = if (on) _proactiveSources.value + source else _proactiveSources.value - source
        _proactiveSources.value = next
        prefs.edit().putStringSet("proactiveSources", next).apply()
    }

    /** ADR-0100: which area Proaktif may read, and which of them the model may see. An area switched off earlier stays off. */
    private val _mindShares =
        MutableStateFlow(
            dev.clavent.signal.Area.entries.associateWith { area ->
                prefs.getString("mindShare_${area.setting}", null)
                    ?.let { v -> dev.clavent.signal.Share.entries.firstOrNull { it.name == v } }
                    ?: defaultMindShare(area)
            },
        )
    val mindShares: StateFlow<Map<dev.clavent.signal.Area, dev.clavent.signal.Share>> = _mindShares

    private fun defaultMindShare(area: dev.clavent.signal.Area): dev.clavent.signal.Share =
        when {
            area.setting in dev.clavent.proactive.ProactiveEngine.ALL_SOURCES && area.setting !in _proactiveSources.value ->
                dev.clavent.signal.Share.OFF
            area in MODEL_AREAS -> dev.clavent.signal.Share.MODEL
            else -> dev.clavent.signal.Share.PHONE
        }

    /** Whether health numbers may reach the model at all, the agent's own tools included. */
    fun modelSeesHealth(): Boolean = _mindShares.value[dev.clavent.signal.Area.HEALTH] == dev.clavent.signal.Share.MODEL

    fun setMindShare(
        area: dev.clavent.signal.Area,
        share: dev.clavent.signal.Share,
    ) {
        _mindShares.value = _mindShares.value + (area to share)
        prefs.edit().putString("mindShare_${area.setting}", share.name).apply()
        // The notification-born cards of the same area follow the same switch.
        if (area.setting in dev.clavent.proactive.ProactiveEngine.ALL_SOURCES) {
            setProactiveSource(area.setting, share != dev.clavent.signal.Share.OFF)
        }
    }

    private val _mindNight = MutableStateFlow(prefs.getBoolean("mindNight", true))
    val mindNight: StateFlow<Boolean> = _mindNight

    fun setMindNight(on: Boolean) {
        _mindNight.value = on
        prefs.edit().putBoolean("mindNight", on).apply()
    }

    private val _mindDayWakes = MutableStateFlow(prefs.getInt("mindDayWakes", dev.clavent.signal.MindWake.DAY_LIMIT))
    val mindDayWakes: StateFlow<Int> = _mindDayWakes

    fun setMindDayWakes(n: Int) {
        val v = n.coerceIn(0, dev.clavent.signal.MindWake.MAX_DAY_LIMIT)
        _mindDayWakes.value = v
        prefs.edit().putInt("mindDayWakes", v).apply()
    }

    /** ADR-0109: how many new tools of its own a week the agent may write by night; 0 is off. */
    private val _ownToolsPerWeek = MutableStateFlow(prefs.getInt("ownToolsPerWeek", OWN_TOOLS_PER_WEEK))
    val ownToolsPerWeek: StateFlow<Int> = _ownToolsPerWeek

    fun setOwnToolsPerWeek(n: Int) {
        val v = n.coerceIn(0, MAX_OWN_TOOLS_PER_WEEK)
        _ownToolsPerWeek.value = v
        prefs.edit().putInt("ownToolsPerWeek", v).apply()
    }

    /** ADR-0106. */
    val goals = GoalPrefs(prefs)

    private val _proactiveNotifyLimit =
        MutableStateFlow(prefs.getInt("proactiveNotifyLimit", dev.clavent.proactive.ProactiveEngine.DEFAULT_LIMIT))
    val proactiveNotifyLimit: StateFlow<Int> = _proactiveNotifyLimit

    fun setProactiveNotifyLimit(n: Int) {
        val v = n.coerceIn(0, dev.clavent.proactive.ProactiveEngine.MAX_LIMIT)
        _proactiveNotifyLimit.value = v
        prefs.edit().putInt("proactiveNotifyLimit", v).apply()
    }

    /** The stock-earnings watcher's symbols as typed ("THYAO, AAPL"). */

    fun proactiveSent(): Set<String> = prefs.getStringSet("proactiveSent", emptySet()).orEmpty().toSet()

    fun setProactiveSent(ids: Set<String>) {
        prefs.edit().putStringSet("proactiveSent", ids).apply()
    }

    fun proactiveMonthSavingShown(): java.time.LocalDate? =
        prefs.getString("proactiveMonthSavingShown", null)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }

    fun setProactiveMonthSavingShown(d: java.time.LocalDate) {
        prefs.edit().putString("proactiveMonthSavingShown", d.toString()).apply()
    }

    fun proactiveLastEquity(): Double? = prefs.getString("proactiveLastEquity", null)?.toDoubleOrNull()

    fun setProactiveLastEquity(v: Double) {
        prefs.edit().putString("proactiveLastEquity", v.toString()).apply()
    }

    fun notifiedSuggestions(): Set<String> = prefs.getStringSet("notifiedSuggestions", emptySet()).orEmpty().toSet()

    fun setNotifiedSuggestions(ids: Set<String>) {
        prefs.edit().putStringSet("notifiedSuggestions", ids).apply()
    }

    fun bankBills(): String? = prefs.getString("bankBills", null)

    fun setBankBills(json: String) {
        prefs.edit().putString("bankBills", json).apply()
    }

    fun suggestionEvents(): String? = prefs.getString("suggestionEvents", null)

    fun setSuggestionEvents(json: String) {
        prefs.edit().putString("suggestionEvents", json).apply()
    }

    fun seenSuggestions(): Set<String> = prefs.getStringSet("seenSuggestions", emptySet()).orEmpty().toSet()

    fun setSeenSuggestions(ids: Set<String>) {
        prefs.edit().putStringSet("seenSuggestions", ids).apply()
    }

    /** Suggestions closed today ("yyyy-MM-dd|id"), see DismissStore. */
    fun dismissedSuggestions(): Set<String> = prefs.getStringSet("dismissedSuggestions", emptySet()).orEmpty().toSet()

    fun setDismissedSuggestions(ids: Set<String>) {
        prefs.edit().putStringSet("dismissedSuggestions", ids).apply()
    }

    /** Haiku suggestion cache (JSON) and when it was last asked, see ClaventSuggestions. */
    fun claudeSuggestions(): String = prefs.getString("claudeSuggestions", "") ?: ""

    fun claudeSuggestionsAt(): Long = prefs.getLong("claudeSuggestionsAt", 0L)

    fun setClaventSuggestions(
        json: String,
        at: Long,
    ) {
        prefs.edit().putString("claudeSuggestions", json).putLong("claudeSuggestionsAt", at).apply()
    }

    /** Tool groups the user turned off; the policy engine refuses their tools (they stay listed so Claude can explain). */
    private val _disabledGroups = MutableStateFlow(prefs.getStringSet("disabledGroups", emptySet())!!.toSet())
    val disabledGroups: StateFlow<Set<String>> = _disabledGroups

    fun setGroupEnabled(
        group: String,
        on: Boolean,
    ) {
        val next = if (on) _disabledGroups.value - group else _disabledGroups.value + group
        _disabledGroups.value = next
        prefs.edit().putStringSet("disabledGroups", next).apply()
    }

    /** Keep our accessibility service enabled through Shizuku when another app drops it from the list. */
    private val _guardA11y = MutableStateFlow(prefs.getBoolean("guardA11y", false))
    val guardA11y: StateFlow<Boolean> = _guardA11y

    fun setGuardA11y(on: Boolean) {
        _guardA11y.value = on
        prefs.edit().putBoolean("guardA11y", on).apply()
    }

    /** Which privileged shell Clavent uses: Shizuku, its own ADB link, or both (Shizuku first, the default). */
    private val _privilegedBackend =
        MutableStateFlow(
            runCatching {
                PrivilegedBackendChoice.valueOf(
                    prefs.getString("privilegedBackend", PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST.name)!!,
                )
            }.getOrDefault(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST),
        )
    val privilegedBackend: StateFlow<PrivilegedBackendChoice> = _privilegedBackend

    fun setPrivilegedBackend(choice: PrivilegedBackendChoice) {
        _privilegedBackend.value = choice
        prefs.edit().putString("privilegedBackend", choice.name).apply()
    }

    // Declared before [_decision]: its initializer reads the saved value with it (4c: declared after, it was still
    // null at start, so the saved "on" always read back as the default "off" after every restart or update).
    private val decisionJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /** Decision model (ADR-0037): one JSON pref; an unreadable value falls back to the default (off). */
    private val _decision =
        MutableStateFlow(
            prefs.getString("decision", null)?.let {
                runCatching { decisionJson.decodeFromString(dev.clavent.decision.DecisionConfig.serializer(), it) }.getOrNull()
            } ?: dev.clavent.decision.DecisionConfig(),
        )
    val decision: StateFlow<dev.clavent.decision.DecisionConfig> = _decision

    /** Why the app turned the decision model off by itself (4c); null when the user did, or it is on. */
    private val _decisionOffReason = MutableStateFlow(prefs.getString("decisionOffReason", null))
    val decisionOffReason: StateFlow<String?> = _decisionOffReason

    fun turnDecisionOff(reason: String) {
        setDecision(_decision.value.copy(enabled = false))
        _decisionOffReason.value = reason
        prefs.edit().putString("decisionOffReason", reason).apply()
    }

    fun setDecision(c: dev.clavent.decision.DecisionConfig) {
        if (c.enabled && _decisionOffReason.value != null) {
            _decisionOffReason.value = null
            prefs.edit().remove("decisionOffReason").apply()
        }
        _decision.value = c
        prefs.edit().putString("decision", decisionJson.encodeToString(dev.clavent.decision.DecisionConfig.serializer(), c)).apply()
    }

    /** Which agent engine new chats and tasks run on. */
    private val initialEngine =
        EngineSelection.initial(
            prefs.getString("engine", null),
            prefs.getBoolean("engineMigratedToDsh", false),
        ).also { selected ->
            if (selected.changed) {
                prefs.edit().putString("engine", selected.engine).putBoolean("engineMigratedToDsh", true).apply()
            }
        }
    private val _engine = MutableStateFlow(initialEngine.engine)
    val engine: StateFlow<String> = _engine

    fun setEngine(e: String) {
        if (e != ENGINE_DSH) return
        _engine.value = e
        prefs.edit().putString("engine", e).putBoolean("engineMigratedToDsh", true).apply()
    }

    /** A dsh chat's own model route (D.13); null = it follows the Settings default. */
    fun sessionRoute(sessionId: String): dev.clavent.engine.DshRoute? =
        dev.clavent.engine.SessionRouteCodec.decode(prefs.getString("sessionRoute.$sessionId", null))

    fun rememberSessionRoute(
        sessionId: String,
        route: dev.clavent.engine.DshRoute?,
    ) {
        if (sessionId.isBlank()) return
        val edit = prefs.edit()
        if (route == null) {
            edit.remove("sessionRoute.$sessionId")
        } else {
            edit.putString("sessionRoute.$sessionId", dev.clavent.engine.SessionRouteCodec.encode(route))
        }
        edit.apply()
    }

    private val _dshProvider = MutableStateFlow(prefs.getString("dshProvider", dev.clavent.engine.DshRoute.DEFAULT.provider)!!)
    val dshProvider: StateFlow<String> = _dshProvider

    fun setDshProvider(provider: String) {
        _dshProvider.value = provider
        prefs.edit().putString("dshProvider", provider).apply()
    }

    private val _dshModel = MutableStateFlow(prefs.getString("dshModel", dev.clavent.engine.DshRoute.DEFAULT.model)!!)
    val dshModel: StateFlow<String> = _dshModel

    fun setDshModel(model: String) {
        _dshModel.value = model
        prefs.edit().putString("dshModel", model).apply()
    }

    private val _dshEffort = MutableStateFlow(prefs.getString("dshEffort", "") ?: "")
    val dshEffort: StateFlow<String> = _dshEffort

    fun setDshEffort(effort: String) {
        _dshEffort.value = effort
        prefs.edit().putString("dshEffort", effort).apply()
    }

    /** Packages exempted from the finance-app hardline heuristic. Only editable here, never by the agent. */
    private val _financeExempt = MutableStateFlow(prefs.getStringSet("financeExempt", emptySet())!!.toSet())
    val financeExempt: StateFlow<Set<String>> = _financeExempt

    fun setFinanceExempt(
        pkg: String,
        exempt: Boolean,
    ) {
        val next = if (exempt) _financeExempt.value + pkg else _financeExempt.value - pkg
        _financeExempt.value = next
        prefs.edit().putStringSet("financeExempt", next).apply()
    }

    // ---- Konuşma (Tasarım 5 · Ayarlar): tone for the engine (read when it starts) and the 30-day chat archive. ----
    private val _personality = MutableStateFlow(prefs.getString("personality", null) ?: "short")
    val personality: StateFlow<String> = _personality

    fun setPersonality(key: String) {
        if (PERSONALITIES.none { it.first == key }) return
        _personality.value = key
        prefs.edit().putString("personality", key).apply()
    }

    private val _autoArchive = MutableStateFlow(prefs.getBoolean("autoArchive", true))
    val autoArchive: StateFlow<Boolean> = _autoArchive

    fun setAutoArchive(on: Boolean) {
        _autoArchive.value = on
        prefs.edit().putBoolean("autoArchive", on).apply()
    }

    // ---- Gece vardiyası (Tasarım 5): on by default; the last night it ran, so it runs once per night. ----

    /** Tasarım 5 · ses: a spoken message sends itself after 1.5 s (on by default). */
    private val _sendOnSilence = MutableStateFlow(prefs.getBoolean("sendOnSilence", true))
    val sendOnSilence: StateFlow<Boolean> = _sendOnSilence

    fun setSendOnSilence(on: Boolean) {
        _sendOnSilence.value = on
        prefs.edit().putBoolean("sendOnSilence", on).apply()
    }

    /** Öğrenen hafıza: after a turn, extract candidate facts/preferences (on by default). */
    private val _autoLearn = MutableStateFlow(prefs.getBoolean("autoLearn", true))
    val autoLearn: StateFlow<Boolean> = _autoLearn

    fun setAutoLearn(on: Boolean) {
        _autoLearn.value = on
        // The use of saved memories no longer follows this switch: keep what it is now.
        prefs.edit().putBoolean("autoLearn", on).putBoolean("useSavedMemory", useSavedMemory.value).apply()
    }

    /** Whether saved memories go with messages; until first set it is what "learn automatically" used to mean. */
    private val _useSavedMemory =
        MutableStateFlow(prefs.getBoolean("useSavedMemory", prefs.getBoolean("autoLearn", true)))
    val useSavedMemory: StateFlow<Boolean> = _useSavedMemory

    fun setUseSavedMemory(on: Boolean) {
        _useSavedMemory.value = on
        prefs.edit().putBoolean("useSavedMemory", on).apply()
    }

    /** Öğrenen hafıza: save extracted candidates without asking (off by default; needs [autoLearn]). */
    private val _autoLearnSilently = MutableStateFlow(prefs.getBoolean("autoLearnSilently", false))
    val autoLearnSilently: StateFlow<Boolean> = _autoLearnSilently

    fun setAutoLearnSilently(on: Boolean) {
        _autoLearnSilently.value = on
        prefs.edit().putBoolean("autoLearnSilently", on).apply()
    }

    /** Spec 2026-12-06 (round 3): how much the full-screen voice mode says aloud; Short summary by default. */
    private val _narration =
        MutableStateFlow(
            runCatching { dev.clavent.assistant.Narration.valueOf(prefs.getString("narration", null) ?: "SHORT") }
                .getOrDefault(dev.clavent.assistant.Narration.SHORT),
        )
    val narration: StateFlow<dev.clavent.assistant.Narration> = _narration

    fun setNarration(level: dev.clavent.assistant.Narration) {
        _narration.value = level
        prefs.edit().putString("narration", level.name).apply()
    }

    /** Round 4: approval cards in voice mode are read aloud and answered with "onaylıyorum" / "hayır". */
    private val _voiceApproval = MutableStateFlow(prefs.getBoolean("voiceApproval", true))
    val voiceApproval: StateFlow<Boolean> = _voiceApproval

    fun setVoiceApproval(on: Boolean) {
        _voiceApproval.value = on
        prefs.edit().putBoolean("voiceApproval", on).apply()
    }

    /** ADR-0052: which voice reads replies aloud; Android until the user picks Piper. */
    private val _readVoice = MutableStateFlow(dev.clavent.voice.ReadVoice.parse(prefs.getString("readVoice", null)))
    val readVoice: StateFlow<dev.clavent.voice.ReadVoice> = _readVoice

    fun setReadVoice(voice: dev.clavent.voice.ReadVoice) {
        _readVoice.value = voice
        prefs.edit().putString("readVoice", voice.name).apply()
    }

    /** ADR-0055: saying "Clavent" opens the assistant; off by default (lasting microphone notification, battery). */
    private val _wakeWord = MutableStateFlow(prefs.getBoolean("wakeWord", false))
    val wakeWord: StateFlow<Boolean> = _wakeWord

    fun setWakeWord(on: Boolean) {
        _wakeWord.value = on
        prefs.edit().putBoolean("wakeWord", on).apply()
    }

    /** ADR-0054: in voice mode the user's voice stops Clavent mid-sentence and it listens. */
    private val _bargeIn = MutableStateFlow(prefs.getBoolean("bargeIn", true))
    val bargeIn: StateFlow<Boolean> = _bargeIn

    fun setBargeIn(on: Boolean) {
        _bargeIn.value = on
        prefs.edit().putBoolean("bargeIn", on).apply()
    }

    /** The background screen shows in the middle of voice mode while a job runs there. */
    private val _liveMinutes = MutableStateFlow(prefs.getInt("liveMinutes", 10).coerceIn(LIVE_MINUTES))

    /** Live use (ADR-0105): the longest one talk may last. */
    val liveMinutes: StateFlow<Int> = _liveMinutes

    fun setLiveMinutes(n: Int) {
        val v = n.coerceIn(LIVE_MINUTES)
        _liveMinutes.value = v
        prefs.edit().putInt("liveMinutes", v).apply()
    }

    private val _liveBehind = MutableStateFlow(prefs.getBoolean("liveBehind", true))

    /** Live use: apps open on the background screen when the phone allows it, not over what the user looks at. */
    val liveBehind: StateFlow<Boolean> = _liveBehind

    fun setLiveBehind(on: Boolean) {
        _liveBehind.value = on
        prefs.edit().putBoolean("liveBehind", on).apply()
    }

    private val _liveQuick = MutableStateFlow(prefs.getBoolean("liveQuick", true))

    /** Turns of a live talk think briefly. */
    val liveQuick: StateFlow<Boolean> = _liveQuick

    fun setLiveQuick(on: Boolean) {
        _liveQuick.value = on
        prefs.edit().putBoolean("liveQuick", on).apply()
    }

    private val _liveTouchTakes = MutableStateFlow(prefs.getBoolean("liveTouchTakes", true))

    /** Live use: a touch of the user on the screen Clavent works on gives them the phone. */
    val liveTouchTakes: StateFlow<Boolean> = _liveTouchTakes

    fun setLiveTouchTakes(on: Boolean) {
        _liveTouchTakes.value = on
        prefs.edit().putBoolean("liveTouchTakes", on).apply()
    }

    private val _voiceShowScreen = MutableStateFlow(prefs.getBoolean("voiceShowScreen", true))
    val voiceShowScreen: StateFlow<Boolean> = _voiceShowScreen

    fun setVoiceShowScreen(on: Boolean) {
        _voiceShowScreen.value = on
        prefs.edit().putBoolean("voiceShowScreen", on).apply()
    }

    /** Tasarım 5 · elsiz sohbet: after a spoken reply the microphone opens again. */
    private val _handsFree = MutableStateFlow(prefs.getBoolean("handsFree", false))
    val handsFree: StateFlow<Boolean> = _handsFree

    fun setHandsFree(on: Boolean) {
        _handsFree.value = on
        prefs.edit().putBoolean("handsFree", on).apply()
    }

    /** The code of the coffee page was entered; then it is never mentioned again (ADR-0118). */
    private val _coffeeGiven = MutableStateFlow(prefs.getBoolean("coffeeGiven", false))
    val coffeeGiven: StateFlow<Boolean> = _coffeeGiven

    fun setCoffeeGiven(on: Boolean) {
        _coffeeGiven.value = on
        prefs.edit().putBoolean("coffeeGiven", on).apply()
    }

    private val _coffeeNextAt = MutableStateFlow(prefs.getLong("coffeeNextAt", 0L))
    val coffeeNextAt: StateFlow<Long> = _coffeeNextAt

    fun setCoffeeNextAt(at: Long) {
        _coffeeNextAt.value = at
        prefs.edit().putLong("coffeeNextAt", at).apply()
    }

    /** Tasarım 5 · uygulama turu: shown once on an empty chat; Hakkında turns it back on. */
    private val _tourDone = MutableStateFlow(prefs.getBoolean("tourDone", false))
    val tourDone: StateFlow<Boolean> = _tourDone

    fun setTourDone(done: Boolean) {
        _tourDone.value = done
        prefs.edit().putBoolean("tourDone", done).apply()
    }

    private val _nightShift = MutableStateFlow(prefs.getBoolean("nightShift", true))
    val nightShift: StateFlow<Boolean> = _nightShift

    fun setNightShift(on: Boolean) {
        _nightShift.value = on
        prefs.edit().putBoolean("nightShift", on).apply()
    }

    var nightShiftLast: java.time.LocalDate?
        get() = prefs.getString("nightShiftLast", null)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        set(v) = prefs.edit().putString("nightShiftLast", v?.toString()).apply()

    // Backup model chain (ROADMAP 3b-1): up to two fallback routes tried in order when the primary model fails with
    // a retryable error. One prefs value, one encoded route per line; the primary route settings above stay the
    // authority for what "primary" is, so the saved chain is cleaned against the current primary on every save.
    private val _backupRoutes =
        MutableStateFlow(dev.clavent.engine.BackupRoutesCodec.decode(prefs.getString("dshBackupRoutes", null)))
    val backupRoutes: StateFlow<List<dev.clavent.engine.DshRoute>> = _backupRoutes

    fun setBackupRoutes(routes: List<dev.clavent.engine.DshRoute>) {
        val primary =
            dev.clavent.engine.DshRoute(
                _dshProvider.value,
                _dshModel.value,
                _dshEffort.value.ifBlank { null },
            )
        val clean = dev.clavent.engine.cleanBackupRoutes(primary, routes)
        _backupRoutes.value = clean
        prefs.edit().putString("dshBackupRoutes", dev.clavent.engine.BackupRoutesCodec.encode(clean)).apply()
    }

    // Offline on-device fallback (ADR-0071): when there is no network at all, a plain chat text may be
    // answered by Gemini Nano on this phone instead of parking. On by default; tasks never use it.
    private val _offlineNanoFallback = MutableStateFlow(prefs.getBoolean("offlineNanoFallback", true))
    val offlineNanoFallback: StateFlow<Boolean> = _offlineNanoFallback

    fun setOfflineNanoFallback(on: Boolean) {
        _offlineNanoFallback.value = on
        prefs.edit().putBoolean("offlineNanoFallback", on).apply()
    }

    // Model role cards (ROADMAP 3b-2): the Hafif (light) and Görme (vision) routes. Both optional — unset they
    // fall back to the main route at every use (resolveRoleRoute in :engine); the main route stays the
    // dshProvider/dshModel settings above. One encoded route per prefs value, like a session route.
    private val _lightRoute =
        MutableStateFlow(dev.clavent.engine.SessionRouteCodec.decode(prefs.getString("dshLightRoute", null)))
    val lightRoute: StateFlow<dev.clavent.engine.DshRoute?> = _lightRoute

    fun setLightRoute(route: dev.clavent.engine.DshRoute?) {
        val clean = dev.clavent.engine.cleanRoleRoute(route)
        _lightRoute.value = clean
        prefs.edit().putString("dshLightRoute", clean?.let(dev.clavent.engine.SessionRouteCodec::encode)).apply()
    }

    private val _visionRoute =
        MutableStateFlow(dev.clavent.engine.SessionRouteCodec.decode(prefs.getString("dshVisionRoute", null)))
    val visionRoute: StateFlow<dev.clavent.engine.DshRoute?> = _visionRoute

    fun setVisionRoute(route: dev.clavent.engine.DshRoute?) {
        val clean = dev.clavent.engine.cleanRoleRoute(route)
        _visionRoute.value = clean
        prefs.edit().putString("dshVisionRoute", clean?.let(dev.clavent.engine.SessionRouteCodec::encode)).apply()
    }

    // ---- Screen unlock (ADR-0042). Off until the user saves a PIN and switches it on; a wrong PIN turns it off. ----
    private val _unlockEnabled = MutableStateFlow(prefs.getBoolean("unlockEnabled", false))
    val unlockEnabled: StateFlow<Boolean> = _unlockEnabled

    fun setUnlockEnabled(on: Boolean) {
        _unlockEnabled.value = on
        prefs.edit().putBoolean("unlockEnabled", on).apply()
    }

    /** Last unlock attempt: "<epochMs>|ok|<method>" or "<epochMs>|failed|<reason>|<detail>"; never the PIN. */
    private val _lastUnlock = MutableStateFlow(prefs.getString("lastUnlock", null))
    val lastUnlock: StateFlow<String?> = _lastUnlock

    fun setLastUnlock(line: String) {
        _lastUnlock.value = line
        prefs.edit().putString("lastUnlock", line).apply()
    }

    // ---- Screen memory (ADR-0013). Off until the user switches it on. ----
    private val _memoryEnabled = MutableStateFlow(prefs.getBoolean("memoryEnabled", false))
    val memoryEnabled: StateFlow<Boolean> = _memoryEnabled

    fun setMemoryEnabled(on: Boolean) {
        _memoryEnabled.value = on
        prefs.edit().putBoolean("memoryEnabled", on).apply()
    }

    /** Recording is paused until this time (0 = not paused, Long.MAX_VALUE = until resumed). */
    private val _memoryPausedUntil = MutableStateFlow(prefs.getLong("memoryPausedUntil", 0))
    val memoryPausedUntil: StateFlow<Long> = _memoryPausedUntil

    fun setMemoryPausedUntil(t: Long) {
        _memoryPausedUntil.value = t
        prefs.edit().putLong("memoryPausedUntil", t).apply()
    }

    /** Day notes older than this are deleted (0 = keep forever). */
    private val _memoryKeepDays = MutableStateFlow(prefs.getInt("memoryKeepDays", 30))
    val memoryKeepDays: StateFlow<Int> = _memoryKeepDays

    fun setMemoryKeepDays(days: Int) {
        _memoryKeepDays.value = days
        prefs.edit().putInt("memoryKeepDays", days).apply()
    }

    /** Apps the user chose never to record, on top of the built-in ones (finance, passwords, this app, Obsidian). */
    private val _memoryExcluded = MutableStateFlow(prefs.getStringSet("memoryExcluded", emptySet())!!.toSet())
    val memoryExcluded: StateFlow<Set<String>> = _memoryExcluded

    fun setMemoryExcluded(
        pkg: String,
        excluded: Boolean,
    ) {
        val next = if (excluded) _memoryExcluded.value + pkg else _memoryExcluded.value - pkg
        _memoryExcluded.value = next
        prefs.edit().putStringSet("memoryExcluded", next).apply()
    }

    /** Investment notes at 10:00 and 20:00 (spec 2026-11-26), on by default. */
    private val _investAlerts = MutableStateFlow(prefs.getBoolean("investAlerts", true))
    val investAlerts: StateFlow<Boolean> = _investAlerts

    fun setInvestAlerts(on: Boolean) {
        _investAlerts.value = on
        prefs.edit().putBoolean("investAlerts", on).apply()
    }

    /** The last 10:00/20:00 slot that ran, e.g. "2026-11-26T10". */
    fun investNotesRanAt(): String? = prefs.getString("investNotesRanAt", null)

    fun setInvestNotesRanAt(slot: String) = prefs.edit().putString("investNotesRanAt", slot).apply()

    /** Daily summary of screen memory; off by default because it sends the day's screen text to the assistant. */
    private val _memoryDigest = MutableStateFlow(prefs.getBoolean("memoryDigest", false))
    val memoryDigest: StateFlow<Boolean> = _memoryDigest

    fun setMemoryDigest(on: Boolean) {
        _memoryDigest.value = on
        prefs.edit().putBoolean("memoryDigest", on).apply()
    }

    private val _memoryDir = MutableStateFlow(prefs.getString("memoryDir", DEFAULT_MEMORY_DIR) ?: DEFAULT_MEMORY_DIR)
    val memoryDir: StateFlow<String> = _memoryDir

    fun setMemoryDir(path: String) {
        val clean = path.trim().trimEnd('/').ifEmpty { DEFAULT_MEMORY_DIR }
        _memoryDir.value = clean
        prefs.edit().putString("memoryDir", clean).apply()
    }

    /** When the user last made a backup on this phone, 0 for never. */
    private val _lastBackupAt = MutableStateFlow(prefs.getLong("lastBackupAt", 0L))
    val lastBackupAt: StateFlow<Long> = _lastBackupAt

    fun setLastBackupAt(at: Long) {
        _lastBackupAt.value = at
        prefs.edit().putLong("lastBackupAt", at).apply()
    }

    /** A3: a screen look shows its preview and waits for Send; on by default, the user can skip it. */
    private val _screenLookShowPreview = MutableStateFlow(prefs.getBoolean("screenLookShowPreview", true))
    val screenLookShowPreview: StateFlow<Boolean> = _screenLookShowPreview

    fun setScreenLookShowPreview(on: Boolean) {
        _screenLookShowPreview.value = on
        prefs.edit().putBoolean("screenLookShowPreview", on).apply()
    }

    // ---- Agent limits (Settings › Agent limits): the parametric guard budgets, one JSON pref. ----
    private val _agentLimits =
        MutableStateFlow(dev.clavent.engine.AgentLimits.decodeStored(prefs.getString("agentLimits", null)))
    val agentLimits: StateFlow<dev.clavent.engine.AgentLimits> = _agentLimits

    fun setAgentLimits(limits: dev.clavent.engine.AgentLimits) {
        val clamped = limits.clamped()
        _agentLimits.value = clamped
        prefs.edit().putString("agentLimits", clamped.encodeStored()).apply()
    }

    /** The persisted limits read fresh from prefs (another AppSettings instance may have written them). */
    fun currentAgentLimits(): dev.clavent.engine.AgentLimits =
        dev.clavent.engine.AgentLimits.decodeStored(prefs.getString("agentLimits", null))

    fun resetAgentLimits() = setAgentLimits(dev.clavent.engine.AgentLimits())

    // ---- Agent-created jobs (B7 master switch, Automation centre): on by default. While off, agent tasks
    // never wake automatically and task_create is refused; user tasks are untouched (ruling: gates are agent-only).
    private val _agentJobsEnabled = MutableStateFlow(prefs.getBoolean("agentJobsEnabled", true))
    val agentJobsEnabled: StateFlow<Boolean> = _agentJobsEnabled

    fun setAgentJobsEnabled(on: Boolean) {
        _agentJobsEnabled.value = on
        prefs.edit().putBoolean("agentJobsEnabled", on).apply()
    }

    companion object {
        /** Minutes one live talk may be allowed. */
        val LIVE_MINUTES = 2..30

        /** The model may see these areas unless the user says otherwise; health, messages and screen time stay on the phone. */
        private val MODEL_AREAS =
            setOf(dev.clavent.signal.Area.BUDGET, dev.clavent.signal.Area.CALENDAR, dev.clavent.signal.Area.FUTURES)

        /** Kişilik: Kısa ve net (default), Sıcak, Ayrıntılı; the key goes to the engine as DSH_ANDROID_PERSONALITY. */
        val PERSONALITIES =
            listOf(
                "short" to dev.clavent.settings.R.string.talk_short,
                "warm" to dev.clavent.settings.R.string.talk_warm,
                "detailed" to dev.clavent.settings.R.string.talk_detailed,
            )

        const val DEFAULT_MEMORY_DIR = "/sdcard/SecondBrain/Ekran Hafızası"
        const val OWN_TOOLS_PER_WEEK = 2
        const val MAX_OWN_TOOLS_PER_WEEK = 3
        const val ENGINE_CLAUDE = "claude"
        const val ENGINE_OPENCODE = "opencode"

        /** The embedded dsh engine (`:engine` process, no Linux add-on needed). */
        const val ENGINE_DSH = "dsh"

        /** The only user-selectable engine: embedded dsh, no Linux add-on. */
        val ENGINES = listOf(ENGINE_DSH to dev.clavent.settings.R.string.engine_dsh)

        /** Groups the user can switch off, in display order. */
        val GROUPS = listOf("screen", "apps", "notify", "system", "automation", "memory")
    }

    // Capability providers (ROADMAP 3b-3): one JSON pref for the speech-to-text, read-aloud and
    // memory-search picks. Unset means the on-phone path (Android voice, keyword recall), which is also
    // the automatic fallback when a picked provider fails.
    private val _capabilityPicks =
        MutableStateFlow(dev.clavent.engine.CapabilityPicksCodec.decode(prefs.getString("capabilityPicks", null)))
    val capabilityPicks: StateFlow<dev.clavent.engine.CapabilityPicks> = _capabilityPicks

    fun setCapabilityPick(
        capability: dev.clavent.engine.Capability,
        pick: dev.clavent.engine.CapabilityPick?,
    ) {
        val next = _capabilityPicks.value.with(capability, pick)
        _capabilityPicks.value = next
        prefs.edit()
            .putString("capabilityPicks", dev.clavent.engine.CapabilityPicksCodec.encode(next))
            .apply()
    }

    // ---- Personal archive files (ADR-0073). Everything off until the user opts in and picks a source:
    // the master switch alone scans nothing, and without a picked source the indexer never runs. ----
    private val _archiveFilesEnabled = MutableStateFlow(prefs.getBoolean("archiveFilesEnabled", false))
    val archiveFilesEnabled: StateFlow<Boolean> = _archiveFilesEnabled

    fun setArchiveFilesEnabled(on: Boolean) {
        _archiveFilesEnabled.value = on
        prefs.edit().putBoolean("archiveFilesEnabled", on).apply()
    }

    private val _archiveFilesCamera = MutableStateFlow(prefs.getBoolean("archiveFilesCamera", false))
    val archiveFilesCamera: StateFlow<Boolean> = _archiveFilesCamera

    fun setArchiveFilesCamera(on: Boolean) {
        _archiveFilesCamera.value = on
        prefs.edit().putBoolean("archiveFilesCamera", on).apply()
    }

    private val _archiveFilesScreenshots = MutableStateFlow(prefs.getBoolean("archiveFilesScreenshots", false))
    val archiveFilesScreenshots: StateFlow<Boolean> = _archiveFilesScreenshots

    fun setArchiveFilesScreenshots(on: Boolean) {
        _archiveFilesScreenshots.value = on
        prefs.edit().putBoolean("archiveFilesScreenshots", on).apply()
    }

    private val _archiveFilesPdfFolder = MutableStateFlow(prefs.getString("archiveFilesPdfFolder", null))
    val archiveFilesPdfFolder: StateFlow<String?> = _archiveFilesPdfFolder

    fun setArchiveFilesPdfFolder(uri: String?) {
        _archiveFilesPdfFolder.value = uri
        prefs.edit().putString("archiveFilesPdfFolder", uri).apply()
    }

    /** Whether the user picked at least one source (a gallery bucket or the PDF folder). */
    fun archiveFilesSourcesSelected(): Boolean =
        _archiveFilesCamera.value || _archiveFilesScreenshots.value || _archiveFilesPdfFolder.value != null

    // ---- Written morning/evening digest: master switch, per-slot switches and their times (HH:mm). ----
    private val digestTimeFormat = java.time.format.DateTimeFormatter.ofPattern("H:mm")

    private val _writtenDigestEnabled = MutableStateFlow(prefs.getBoolean("writtenDigestEnabled", true))
    val writtenDigestEnabled: StateFlow<Boolean> = _writtenDigestEnabled

    fun setWrittenDigestEnabled(on: Boolean) {
        _writtenDigestEnabled.value = on
        prefs.edit().putBoolean("writtenDigestEnabled", on).apply()
    }

    private val _writtenDigestMorningOn = MutableStateFlow(prefs.getBoolean("writtenDigestMorningOn", true))
    val writtenDigestMorningOn: StateFlow<Boolean> = _writtenDigestMorningOn

    fun setWrittenDigestMorningOn(on: Boolean) {
        _writtenDigestMorningOn.value = on
        prefs.edit().putBoolean("writtenDigestMorningOn", on).apply()
    }

    private val _writtenDigestEveningOn = MutableStateFlow(prefs.getBoolean("writtenDigestEveningOn", true))
    val writtenDigestEveningOn: StateFlow<Boolean> = _writtenDigestEveningOn

    fun setWrittenDigestEveningOn(on: Boolean) {
        _writtenDigestEveningOn.value = on
        prefs.edit().putBoolean("writtenDigestEveningOn", on).apply()
    }

    private val _writtenDigestMorningTime =
        MutableStateFlow(digestStoredTime("writtenDigestMorningTime", "08:00"))
    val writtenDigestMorningTime: StateFlow<String> = _writtenDigestMorningTime

    fun setWrittenDigestMorningTime(value: String) {
        digestParsedTime(value)?.let { parsed ->
            _writtenDigestMorningTime.value = parsed
            prefs.edit().putString("writtenDigestMorningTime", parsed).apply()
        }
    }

    private val _writtenDigestEveningTime =
        MutableStateFlow(digestStoredTime("writtenDigestEveningTime", "21:00"))
    val writtenDigestEveningTime: StateFlow<String> = _writtenDigestEveningTime

    fun setWrittenDigestEveningTime(value: String) {
        digestParsedTime(value)?.let { parsed ->
            _writtenDigestEveningTime.value = parsed
            prefs.edit().putString("writtenDigestEveningTime", parsed).apply()
        }
    }

    /** The morning slot's time, or null when the digest (or the morning slot) is off. */
    fun digestMorningTimeOrNull(): java.time.LocalTime? =
        digestParsedTime(_writtenDigestMorningTime.value)?.let { java.time.LocalTime.parse(it) }
            ?.takeIf { _writtenDigestEnabled.value && _writtenDigestMorningOn.value }

    /** The evening slot's time, or null when the digest (or the evening slot) is off. */
    fun digestEveningTimeOrNull(): java.time.LocalTime? =
        digestParsedTime(_writtenDigestEveningTime.value)?.let { java.time.LocalTime.parse(it) }
            ?.takeIf { _writtenDigestEnabled.value && _writtenDigestEveningOn.value }

    private fun digestStoredTime(
        key: String,
        fallback: String,
    ): String = digestParsedTime(prefs.getString(key, null)) ?: fallback

    private fun digestParsedTime(value: String?): String? {
        val time =
            value?.trim()?.let { runCatching { java.time.LocalTime.parse(it, digestTimeFormat) }.getOrNull() }
        return time?.let { "%02d:%02d".format(it.hour, it.minute) }
    }

    /** Habit-proposal memory (JSON, see HabitMemoryCodec in :proactive); the app owns the meaning. */
    fun habitMemoryJson(): String? = prefs.getString("habitMemory", null)

    fun setHabitMemoryJson(json: String) {
        prefs.edit().putString("habitMemory", json).apply()
    }
}
