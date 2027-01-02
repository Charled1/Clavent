package dev.clavent.assistant

import dev.clavent.diag.DiagLog
import dev.clavent.memory.VaultStore
import dev.clavent.tools.notify.NotificationStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime

/** What the Haiku layer needs from the app; null in [SuggestionEngine] means rules only. */
class ClaudeLayer(
    val enabled: () -> Boolean,
    val notes: () -> List<VaultStore.Entry>,
    val appLabel: (String) -> String,
    /** One Claude call that leaves no chat behind; (ok, text). */
    val ask: suspend (String) -> Pair<Boolean, String>,
    val loadCache: () -> Pair<String, Long>,
    val saveCache: (String, Long) -> Unit,
)

/**
 * Builds the empty chat's suggestion cards (ADR-0015): on-device rules first, then Haiku's cached suggestions, minus
 * today's dismissed ones. [refresh] is cheap and runs when the empty chat shows and when a notification arrives; the
 * Haiku call itself runs at most hourly and only while the empty chat is visible.
 */
class SuggestionEngine(
    private val notifications: NotificationStore,
    private val hasTodayNotes: () -> Boolean,
    private val digestDoneToday: () -> Boolean,
    private val automationCount: () -> Int,
    private val dismissals: DismissStore,
    /** Finance-app bills kept without content (cards after a restart). */
    private val bankBills: BankBills? = null,
    private val budget: () -> BudgetSignal? = { null },
    /** What the user did with cards ([SuggestionLearning] JSON); resting types are left out of every list. */
    private val learnEvents: () -> String? = { null },
    private val saveLearnEvents: (String) -> Unit = {},
    private val claudeLayer: ClaudeLayer? = null,
    /** Called with every published list (notifications, widget). */
    private val onPublish: (List<Suggestion>) -> Unit = {},
) {
    // Tied to the keep-alive service (G-7/O12): a stopped engine stays dead until start() revives it, because
    // START_STICKY can restart the service inside the same, still-alive process.
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var collectJob: Job? = null
    private val mutex = Mutex()
    private val asking = Mutex()
    private val _suggestions = MutableStateFlow<List<Suggestion>>(emptyList())
    val suggestions: StateFlow<List<Suggestion>> = _suggestions

    @Volatile private var claude: List<Suggestion.Claude> = emptyList()

    // When Haiku was last asked (throttle) and when the shown cards were made (their age); a failed call moves only the first.
    @Volatile private var claudeAt = 0L

    @Volatile private var cardsAt = 0L

    /** Set by the empty chat; the Haiku call only runs while someone can see its result. */
    @Volatile var emptyChatVisible = false

    init {
        claudeLayer?.let { layer ->
            runCatching { layer.loadCache() }.getOrNull()?.let {
                    (json, at) ->
                claude = ClaventSuggestions.parse(json)
                claudeAt = at
                cardsAt = at
            }
        }
        start()
    }

    /**
     * (Re)ties the engine to its owner (G-7/O12): starts the notification-driven refresh. Called from
     * KeepAliveService.onCreate, so an in-process service restart brings a stopped engine back; a second
     * call while running does nothing.
     */
    fun start() {
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        if (collectJob?.isActive != true) collectJob = scope.launch { notifications.posted.collect { refresh() } }
    }

    /** Frees the engine's scope (G-7/O12): called from KeepAliveService.onDestroy; [refresh] is a no-op afterwards. */
    fun stop() {
        collectJob?.cancel()
        collectJob = null
        scope.cancel()
    }

    /** The rules' current inputs. */
    fun inputs(now: LocalDateTime = LocalDateTime.now()) =
        RuleInputs(
            now = now,
            notifications = notifications.recent(50),
            hasTodayNotes = runCatching(hasTodayNotes).getOrDefault(false),
            digestDoneToday = runCatching(digestDoneToday).getOrDefault(false),
            automationCount = automationCount(),
            messagingPackages = SuggestionRules.MESSAGING_PACKAGES,
            dialerPackages = SuggestionRules.DIALER_PACKAGES,
            bankBills = bankBills?.recent(System.currentTimeMillis()).orEmpty(),
            budget = runCatching(budget).getOrNull(),
        )

    fun refresh() {
        scope.launch {
            publish()
            maybeAskClaude()
        }
    }

    /** Records what the user did with a card; never for bills and missed calls. */
    @Synchronized
    fun learn(
        s: Suggestion,
        ev: LearnEvent,
    ) {
        val type = SuggestionLearning.typeOf(s) ?: return
        runCatching { saveLearnEvents(SuggestionLearning.record(learnEvents(), type, ev, LocalDate.now(), java.time.LocalTime.now().hour)) }
            .onFailure { DiagLog.error(TAG, "learn", it) }
    }

    /** Forgets everything learned; every type shows again. */
    fun resetLearning() {
        runCatching { saveLearnEvents("") }
        refresh()
    }

    fun dismiss(id: String) {
        _suggestions.value.firstOrNull { it.id == id }?.let { learn(it, LearnEvent.DISMISSED) }
        dismissals.dismiss(id)
        // Closing a bill card, live or restored, also forgets its content-free record, so it does not come back after a restart.
        SuggestionRules.billPackageOf(id)?.let { bankBills?.remove(it) }
        _suggestions.value = _suggestions.value.filterNot { it.id == id }
        refresh()
    }

    private fun shownClaude(): List<Suggestion.Claude> =
        claudeLayer?.let {
            ClaventSuggestions.visibleCache(claude, runCatching(it.enabled).getOrDefault(false), cardsAt, System.currentTimeMillis())
        } ?: emptyList()

    private suspend fun publish() =
        mutex.withLock {
            runCatching {
                val resting = SuggestionLearning.restingAt(runCatching(learnEvents).getOrNull(), LocalDate.now(), java.time.LocalTime.now().hour)
                mergeSuggestions(SuggestionRules.evaluate(inputs()), shownClaude(), dismissals::isDismissed).filter {
                    SuggestionLearning.typeOf(it) !in resting
                }
            }
                .onSuccess {
                    _suggestions.value = it
                    runCatching { onPublish(it) }.onFailure { e -> DiagLog.error(TAG, "publish", e) }
                }
                .onFailure { DiagLog.error(TAG, "refresh", it) }
        }

    private suspend fun maybeAskClaude() {
        val layer = claudeLayer ?: return
        if (!asking.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            val recent =
                ClaventSuggestions.remoteSafe(
                    notifications.recent(ClaventSuggestions.MAX_NOTIFICATIONS),
                    layer.appLabel,
                )
            val lastDataAt = recent.maxOfOrNull { it.postTime } ?: 0L
            if (!ClaventSuggestions.shouldRun(layer.enabled(), emptyChatVisible, now, claudeAt, lastDataAt)) return
            claudeAt = now
            val prompt =
                ClaventSuggestions.buildPrompt(
                    recent,
                    runCatching(layer.notes).getOrDefault(emptyList()),
                    LocalDateTime.now(),
                    appLabel = layer.appLabel,
                )
            val (ok, text) = layer.ask(prompt)
            val parsed = if (ok) ClaventSuggestions.parse(text) else emptyList()
            // Lengths and timing only, never the content (rule 6).
            DiagLog.log(
                TAG,
                "haiku ok=$ok in=${prompt.length} out=${text.length} cards=${parsed.size} ${System.currentTimeMillis() - now}ms",
            )
            if (ok) {
                claude = parsed
                cardsAt = now
                layer.saveCache(ClaventSuggestions.encode(parsed), now)
                publish()
            }
        } catch (e: Exception) {
            DiagLog.error(TAG, "haiku", e)
        } finally {
            asking.unlock()
        }
    }

    private companion object {
        const val TAG = "suggest"
    }
}
