package dev.clavent.browser

import dev.clavent.diag.ContentRedaction
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class BrowserPageSnapshot(
    val owner: String,
    val url: String,
    val title: String = "",
    val text: String = "",
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
    val loading: Boolean = false,
    val blocked: Boolean = false,
    val error: String? = null,
    /** The browser_open that produced this page (0 = opened by the user, not by a tool). */
    val tabId: Int = 0,
    /** Publish order, so a reader can tell a fresh DOM read from an older one. */
    val seq: Long = 0,
    /** The user touched the page (U1): agent work on this tab is paused until they resume it. */
    val pausedByUser: Boolean = false,
    /** Visible form fields and their current values (secrets hidden), for the Form fields read section. */
    val formFields: List<BrowserFormField> = emptyList(),
)

/** A controlled agent command for the page (U1b): fixed templates only, never agent-supplied JavaScript. */
sealed interface BrowserCommand {
    val tabId: Int

    /** Click the single visible element whose text matches [text] (case-insensitive, trimmed). */
    data class ClickText(
        override val tabId: Int,
        val text: String,
    ) : BrowserCommand

    /** Fill the single matching text field named by [label]; password and file fields are never filled. */
    data class FillField(
        override val tabId: Int,
        val label: String,
        val value: String,
    ) : BrowserCommand
}

/** What browser_read gets back (A1/H). */
sealed interface BrowserRead {
    data class Page(val page: BrowserPageSnapshot) : BrowserRead

    /** The page on screen is not the one that was opened: the open never loaded, or another page replaced it. */
    data class Mismatch(val tabId: Int, val requestedUrl: String, val shownUrl: String?) : BrowserRead

    data object NoPage : BrowserRead
}

/** Whether a queued controlled command may run against the page right now (see [BrowserStore.commandGate]). */
enum class BrowserCommandGate { RUN, WAIT, REFUSE }

/** A browser_open the already-open browser activity should adopt: its tab becomes current and loads. */
data class BrowserOpenTarget(
    val tabId: Int,
    val url: String,
)

/** App-process snapshot of the embedded page. No cookies, credentials or JavaScript bridge are exposed. */
object BrowserStore {
    /** Outcome when the page went away (activity destroyed) while a command was still pending. */
    const val DESTROYED_OUTCOME = "error:browser-destroyed"

    /** Outcome when the user paused the tab between enqueue and execution: a takeover, like the enqueue path. */
    const val PAUSED_OUTCOME = "paused:takeover"

    /** Outcome when the tab a command targeted is no longer the page on screen. */
    const val TAB_CHANGED_OUTCOME = "error:tab-changed"

    /** Outcome when the page never became ready within the retry budget. */
    const val NOT_READY_OUTCOME = "error:page-not-ready"

    /** The resource name tools register the browser under (TurnResources): released when its last turn ends. */
    const val RESOURCE_NAME = "browser"

    @Volatile private var owner: String? = null

    @Volatile var snapshot: BrowserPageSnapshot? = null
        private set

    private val _changes = MutableSharedFlow<BrowserPageSnapshot>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val changes: SharedFlow<BrowserPageSnapshot> = _changes

    private val tabs = AtomicInteger(0)
    private val seqs = AtomicLong(0)

    @Volatile private var requested: Pair<Int, String>? = null

    @Volatile private var refresh: Pair<String, () -> Unit>? = null

    /**
     * Who opened the showing page (activity-owned, like the pause flag): true for a tool's automated
     * browser_open, false for the user's own open. Only an agent-opened page may be finished by a turn
     * ending or by the idle safety net — the user's own browser is never closed under them.
     */
    @Volatile var agentOpened: Boolean = false
        private set

    @Volatile private var lastAgentActivityNanos = 0L

    @Volatile private var close: Pair<String, () -> Unit>? = null

    private val commandIds = AtomicInteger(0)
    private val commandOutcomes = ConcurrentHashMap<Int, String>()
    private val pendingCommandIds = ConcurrentHashMap.newKeySet<Int>()
    private val _commands =
        MutableSharedFlow<Pair<Int, BrowserCommand>>(
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** Controlled commands for the visible page (U1b); the activity executes and completes them. */
    val commands: SharedFlow<Pair<Int, BrowserCommand>> = _commands

    /**
     * Queues [command] for the page if it is this snapshot's tab and the user has not paused it;
     * returns the command id, or -1 when refused.
     */
    fun requestCommand(command: BrowserCommand): Int {
        val current = snapshot ?: return -1
        if (current.tabId != command.tabId || current.pausedByUser) return -1
        val id = commandIds.incrementAndGet()
        pendingCommandIds.add(id)
        _commands.tryEmit(id to command)
        return id
    }

    /**
     * Pure gate re-checked right before a queued command runs: run now, wait for the page, or refuse.
     * A missing snapshot (nothing published yet after browser_open) waits like a loading page, so a
     * command never runs against an empty DOM; a user pause or a different tab refuses outright.
     */
    fun commandGate(
        snapshot: BrowserPageSnapshot?,
        paused: Boolean,
        tabId: Int,
    ): BrowserCommandGate =
        when {
            paused || snapshot?.pausedByUser == true -> BrowserCommandGate.REFUSE
            snapshot != null && snapshot.tabId != tabId -> BrowserCommandGate.REFUSE
            snapshot == null || snapshot.loading -> BrowserCommandGate.WAIT
            else -> BrowserCommandGate.RUN
        }

    /** [commandGate] with the pause taken from [snapshot] itself. */
    fun commandGate(
        snapshot: BrowserPageSnapshot?,
        tabId: Int,
    ): BrowserCommandGate = commandGate(snapshot, snapshot?.pausedByUser == true, tabId)

    fun completeCommand(
        id: Int,
        result: String,
    ) {
        pendingCommandIds.remove(id)
        commandOutcomes[id] = result
    }

    /** Completes every still-pending command with [outcome] (activity destroyed mid-command). */
    fun failPendingCommands(outcome: String = DESTROYED_OUTCOME) {
        pendingCommandIds.toList().forEach { completeCommand(it, outcome) }
    }

    /** The outcome of command [id] once the page answers, or null on timeout. */
    suspend fun awaitCommand(
        id: Int,
        timeoutMs: Long,
    ): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            commandOutcomes[id]?.let { return it }
            delay(POLL_MS)
        }
        val outcome = commandOutcomes[id]
        if (outcome == null) pendingCommandIds.remove(id)
        return outcome
    }

    /** browser_open calls this before starting the page; the id travels to the activity and back on every snapshot. */
    fun request(url: String): Int {
        val id = tabs.incrementAndGet()
        requested = id to safeUrl(url)
        return id
    }

    /**
     * Decides what a browser_open delivered to the already-open activity (onNewIntent) does.
     * A new tab or URL is adopted: the new tab becomes current and its URL loads. An intent with
     * no URL (the user reopening the browser by hand) or a redelivery of the exact page already
     * showing keeps the current page, so adopting never reloads in a loop. In-page navigation
     * never goes through here: a followed link keeps the current tab and only its URL changes.
     */
    fun resolveOpenTarget(
        intentTabId: Int,
        intentUrl: String?,
        currentTabId: Int,
        currentUrl: String?,
    ): BrowserOpenTarget? {
        val url = safeUrl(intentUrl.orEmpty())
        val unchanged = intentTabId == currentTabId && safeUrl(currentUrl.orEmpty()) == url
        return if (url.isEmpty() || unchanged) null else BrowserOpenTarget(intentTabId, url)
    }

    /**
     * True when a DOM read that started on one page answers after the live page has moved on to
     * another URL (a clicked link is loading): its result describes the old document and must not
     * be published over the new page. A fragment-only difference is the same page.
     */
    fun isStaleDomRead(
        capturedUrl: String?,
        liveUrl: String?,
    ): Boolean {
        val captured = safeUrl(capturedUrl.orEmpty())
        val live = safeUrl(liveUrl.orEmpty())
        return captured.isNotEmpty() && live.isNotEmpty() && captured != live
    }

    /**
     * A finished-page publish for the previous URL arriving while the next page is still loading
     * is a late DOM read of the old document (e.g. the read issued right after a click): dropping
     * it keeps the snapshot loading the new page instead of flipping back to a settled old page.
     * Error and block publishes are never dropped: they describe the load that just failed.
     */
    private fun isStalePublish(
        previous: BrowserPageSnapshot?,
        incoming: BrowserPageSnapshot,
    ): Boolean =
        previous != null &&
            previous.loading &&
            !incoming.loading &&
            incoming.error == null &&
            !incoming.blocked &&
            incoming.httpStatus == null &&
            previous.tabId == incoming.tabId &&
            safeUrl(incoming.url) != previous.url

    fun begin(owner: String) {
        this.owner = owner
    }

    /** The page registers how to re-read its DOM, so a read is never answered from a stale snapshot (R2). */
    fun onRefresh(
        owner: String,
        block: () -> Unit,
    ) {
        refresh = owner to block
    }

    fun publish(snapshot: BrowserPageSnapshot) {
        if (owner != snapshot.owner) return
        val previous = this.snapshot
        if (isStalePublish(previous, snapshot)) return
        val clean =
            snapshot.copy(
                url = safeUrl(snapshot.url),
                title = ContentRedaction.text(snapshot.title),
                text = ContentRedaction.text(snapshot.text),
                error = snapshot.error?.let(ContentRedaction::text),
                seq = seqs.incrementAndGet(),
                // The pause flag is store-owned: a fresh DOM read of the same tab keeps it.
                pausedByUser = snapshot.pausedByUser || (previous?.tabId == snapshot.tabId && previous.pausedByUser),
                // Field values get the same redaction as page text; a secret value is never stored at all.
                formFields =
                    snapshot.formFields.map { field ->
                        field.copy(
                            label = ContentRedaction.text(field.label),
                            value =
                                if (field.secret) {
                                    BrowserScripts.HIDDEN_FORM_VALUE
                                } else {
                                    ContentRedaction.text(field.value)
                                },
                        )
                    },
            )
        this.snapshot = clean
        _changes.tryEmit(clean)
    }

    /** The user touched the page (U1): pause agent work on this tab until [resume]. */
    fun userTouch(tabId: Int) {
        val current = snapshot ?: return
        if (current.tabId != tabId || current.pausedByUser) return
        val paused = current.copy(pausedByUser = true)
        snapshot = paused
        _changes.tryEmit(paused)
    }

    /** The user handed the tab back to the agent (U1). */
    fun resume(tabId: Int) {
        val current = snapshot ?: return
        if (current.tabId != tabId || !current.pausedByUser) return
        val resumed = current.copy(pausedByUser = false)
        snapshot = resumed
        _changes.tryEmit(resumed)
    }

    /** The activity reports who opened it (a tool's automated intent, or the user's own open). */
    fun noteOpened(automated: Boolean) {
        agentOpened = automated
        if (automated) noteAgentActivity()
    }

    /** A tool drove the page just now (open or command): the idle safety net's clock restarts. */
    fun noteAgentActivity() {
        lastAgentActivityNanos = System.nanoTime()
    }

    /** How long since a tool last drove the page (forever when it never did), for the idle safety net. */
    fun idleMs(): Long {
        val since = lastAgentActivityNanos
        return if (since == 0L) Long.MAX_VALUE else (System.nanoTime() - since) / NANOS_PER_MS
    }

    /** The page registers how a turn-end release asks it to finish; the activity owns its window. */
    fun onClose(
        owner: String,
        block: () -> Unit,
    ) {
        close = owner to block
    }

    /**
     * Asks the showing page to finish itself because its turn ended — only when the agent opened it and
     * the user has not taken it over. Returns whether a close was actually requested.
     */
    fun requestAgentClose(): Boolean {
        val ask = close?.second
        if (!agentOpened || snapshot?.pausedByUser == true || ask == null) return false
        ask()
        return true
    }

    fun clear(owner: String) {
        if (this.owner != owner) return
        this.owner = null
        snapshot = null
        agentOpened = false
        lastAgentActivityNanos = 0L
        if (refresh?.first == owner) refresh = null
        if (close?.first == owner) close = null
        // The page is gone: pending commands (e.g. waiting for a retry) fail now instead of timing out.
        failPendingCommands()
    }

    /**
     * The page of [tabId] (default: the last browser_open), once it has finished loading and after a fresh DOM read.
     * Waits up to [timeoutMs] for the tab to appear and load (R1, R5); a tab that never shows is a [BrowserRead.Mismatch] (R3).
     */
    suspend fun read(
        tabId: Int?,
        timeoutMs: Long,
    ): BrowserRead {
        val target = tabId ?: requested?.first ?: snapshot?.tabId ?: return BrowserRead.NoPage
        val deadline = System.currentTimeMillis() + timeoutMs
        var page = snapshot
        while (System.currentTimeMillis() < deadline) {
            page = snapshot
            if (page != null && page.tabId == target && !page.loading) break
            delay(POLL_MS)
        }
        page = snapshot
        if (page == null && target == 0) return BrowserRead.NoPage
        if (page == null || page.tabId != target) {
            val wanted = requested?.takeIf { it.first == target }?.second.orEmpty()
            return BrowserRead.Mismatch(target, wanted, page?.url)
        }
        if (page.loading) return BrowserRead.Page(page)
        val ask = refresh?.takeIf { it.first == page.owner }?.second ?: return BrowserRead.Page(page)
        val before = page.seq
        ask()
        val freshBy = minOf(deadline, System.currentTimeMillis() + FRESH_MS).coerceAtLeast(System.currentTimeMillis() + POLL_MS)
        while (System.currentTimeMillis() < freshBy) {
            val now = snapshot
            if (now != null && now.tabId == target && now.seq > before && !now.loading) return BrowserRead.Page(now)
            delay(POLL_MS)
        }
        val now = snapshot
        return if (now != null && now.tabId == target) BrowserRead.Page(now) else BrowserRead.Mismatch(target, page.url, now?.url)
    }

    private const val POLL_MS = 50L
    private const val FRESH_MS = 3_000L
    private const val NANOS_PER_MS = 1_000_000L

    private val SECRET_PARAM = Regex("(?i)(token|key|secret|pass(word)?|auth|code|sig(nature)?|session|sid|access|credential|otp)")

    /** Drops the fragment and redacts secret-looking query values; ordinary parameters such as `?q=` stay (R4). */
    internal fun safeUrl(url: String): String {
        val noFragment = url.substringBefore('#')
        val q = noFragment.indexOf('?')
        if (q < 0) return noFragment
        val query =
            noFragment.substring(q + 1).split('&').filter { it.isNotEmpty() }.joinToString("&") { part ->
                val name = part.substringBefore('=')
                if (part.contains('=') && SECRET_PARAM.containsMatchIn(name)) "$name=REDACTED" else part
            }
        return noFragment.substring(0, q) + if (query.isEmpty()) "" else "?$query"
    }
}
