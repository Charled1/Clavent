package dev.clavent.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.TurnResources
import dev.clavent.settings.AppSettings
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.util.UUID

/**
 * Embedded browser v2: desktop WebView, persistent cookies, canonical http(s) navigation, per-host pacing for agent
 * starts, block-page takeover and a bounded read-only DOM snapshot. Page JavaScript never receives a native bridge.
 */
class BrowserActivity : Activity() {
    private var webView: WebView? = null
    private var status: TextView? = null
    private var action: Button? = null
    private val policy = BrowserNavigationPolicy()
    private val json = Json { ignoreUnknownKeys = true }
    private val handler = Handler(Looper.getMainLooper())
    private val owner = UUID.randomUUID().toString()

    // Mutable: the activity is singleTask, so a browser_open while it is open arrives via
    // onNewIntent and adopts its tab here (see onNewIntent); in-page navigation keeps both.
    private var automated = false
    private var tabId = 0

    /** Every snapshot carries the browser_open it belongs to, so browser_read can tell this page from an older one (A1). */
    private fun publishPage(snapshot: BrowserPageSnapshot) = BrowserStore.publish(snapshot.copy(tabId = tabId))

    @Volatile private var currentHttpStatus: Int? = null

    @Volatile private var currentRetryAfterMs: Long? = null

    /** Commands handed to [executeCommand] that have no outcome yet (main thread only). */
    private val pendingCommandIds = mutableSetOf<Int>()
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main +
                CoroutineExceptionHandler {
                        _,
                        e,
                    ->
                    DiagLog.error(TAG, "browser coroutine", e)
                },
        )

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        automated = intent.getBooleanExtra(EXTRA_AUTOMATED, false)
        tabId = intent.getIntExtra(EXTRA_TAB_ID, 0)
        val requested = savedInstanceState?.getString(STATE_URL) ?: intent.getStringExtra(EXTRA_URL)
        val url = BrowserNavigationPolicy.canonicalHttpUrl(requested.orEmpty()) ?: HOME
        val view = WebView(this)
        webView = view
        view.settings.apply {
            userAgentString = DESKTOP_UA
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            safeBrowsingEnabled = true
            mediaPlaybackRequiresUserGesture = true
            // A tool-opened page is always fetched fresh, never answered from the HTTP cache (A1, R2).
            if (automated) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        // U1: the user's own touch pauses agent work on this tab (never consumed: the page still gets it).
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) onUserTouch()
            false
        }
        val statusView =
            TextView(this).apply {
                visibility = View.GONE
                setPadding(dp(16), dp(12), dp(16), dp(8))
                setTextAppearance(android.R.style.TextAppearance_Material_Body2)
            }
        val actionButton =
            Button(this).apply {
                visibility = View.GONE
                isAllCaps = false
            }
        status = statusView
        action = actionButton
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(statusView)
                addView(actionButton)
                addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        setContentView(root)
        BrowserStore.begin(owner)
        BrowserStore.onRefresh(owner) { handler.post { webView?.let { readDom(it, it.url) } } }
        // A turn ending releases its resources (TurnResources): the agent-opened page finishes here.
        BrowserStore.onClose(owner) { handler.post { finishBrowser() } }
        BrowserStore.noteOpened(automated)
        scheduleIdleCheck()
        scope.launch { BrowserStore.commands.collect { (id, command) -> executeCommand(id, command) } }
        publishPage(BrowserPageSnapshot(owner, url, loading = true))
        view.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    v: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    if (!request.isForMainFrame) return false
                    val target = BrowserNavigationPolicy.canonicalHttpUrl(request.url.toString())
                    if (target == null) {
                        showBlocked(request.url.toString())
                        return true
                    }
                    if (request.isRedirect) return false
                    if (automated) {
                        return when (policy.decide(PageSignal(target))) {
                            NavigationVerdict.ALLOW -> {
                                policy.noteAllowed(PageSignal(target))
                                false
                            }
                            NavigationVerdict.THROTTLE -> {
                                showRateLimited(target)
                                true
                            }
                            NavigationVerdict.TAKEOVER -> {
                                showTakeover(target)
                                true
                            }
                            NavigationVerdict.BLOCK -> {
                                showBlocked(target)
                                true
                            }
                        }
                    }
                    return false
                }

                override fun onPageStarted(
                    v: WebView,
                    pageUrl: String?,
                    favicon: Bitmap?,
                ) {
                    currentHttpStatus = null
                    currentRetryAfterMs = null
                    statusView.visibility = View.GONE
                    actionButton.visibility = View.GONE
                    val safe = BrowserNavigationPolicy.canonicalHttpUrl(pageUrl.orEmpty()) ?: pageUrl.orEmpty()
                    publishPage(BrowserPageSnapshot(owner, safe, title = v.title.orEmpty(), loading = true))
                }

                override fun onPageFinished(
                    v: WebView,
                    pageUrl: String?,
                ) {
                    readDom(v, pageUrl)
                }

                override fun onReceivedHttpError(
                    v: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (!request.isForMainFrame) return
                    val safe = BrowserNavigationPolicy.canonicalHttpUrl(v.url.orEmpty()) ?: v.url.orEmpty()
                    val retryAfter = errorResponse.responseHeaders?.get("Retry-After")?.toLongOrNull()?.times(1000)
                    currentHttpStatus = errorResponse.statusCode
                    currentRetryAfterMs = retryAfter
                    if (BrowserNavigationPolicy.isBlockPage(v.title.orEmpty(), "", errorResponse.statusCode)) showTakeover(safe)
                    publishPage(
                        BrowserPageSnapshot(
                            owner,
                            safe,
                            v.title.orEmpty(),
                            httpStatus = errorResponse.statusCode,
                            retryAfterMs = retryAfter,
                            loading = false,
                        ),
                    )
                }

                override fun onReceivedError(
                    v: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (!request.isForMainFrame) return
                    val safe = BrowserNavigationPolicy.canonicalHttpUrl(v.url.orEmpty()) ?: v.url.orEmpty()
                    statusView.text = getString(R.string.browser_load_failed)
                    statusView.visibility = View.VISIBLE
                    publishPage(
                        BrowserPageSnapshot(
                            owner,
                            safe,
                            v.title.orEmpty(),
                            loading = false,
                            error = getString(R.string.browser_load_failed),
                        ),
                    )
                }
            }
        view.webChromeClient =
            object : WebChromeClient() {
                // Item 8 (reproduced 2026-12-10): an automated session must never sit on a pending
                // permission prompt — deny outright so no dialog can become a wall. Manual browsing
                // keeps the platform default.
                override fun onPermissionRequest(request: PermissionRequest) {
                    if (automated) request.deny()
                }
            }
        if (automated) policy.noteAllowed(PageSignal(url))
        view.loadUrl(url)
        DiagLog.log(TAG, "opened ${safeLogUrl(url)} (display ${displayNow()}, automated=$automated)")
    }

    /**
     * A browser_open while this activity is already open (singleTask) lands here instead of
     * onCreate: adopt the new tab (it becomes the tab every snapshot carries) and load its URL
     * in this WebView. A reopen with no URL, or a redelivery of the page already showing, is a
     * no-op (see [BrowserStore.resolveOpenTarget]).
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val view = webView ?: return
        val target =
            BrowserStore.resolveOpenTarget(
                intentTabId = intent.getIntExtra(EXTRA_TAB_ID, 0),
                intentUrl = intent.getStringExtra(EXTRA_URL),
                currentTabId = tabId,
                currentUrl = view.url,
            ) ?: return
        tabId = target.tabId
        automated = intent.getBooleanExtra(EXTRA_AUTOMATED, false)
        BrowserStore.noteOpened(automated)
        scheduleIdleCheck()
        view.settings.cacheMode =
            if (automated) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        publishPage(BrowserPageSnapshot(owner, target.url, loading = true))
        if (automated) policy.noteAllowed(PageSignal(target.url))
        view.loadUrl(target.url)
        DiagLog.log(TAG, "adopted ${safeLogUrl(target.url)} (tab ${target.tabId}, automated=$automated)")
    }

    private fun readDom(
        view: WebView,
        pageUrl: String?,
    ) {
        view.evaluateJavascript(BrowserScripts.domScript()) { encoded ->
            // The page moved on while this read was in flight (a clicked link is loading): the
            // result describes the old document, so drop it instead of publishing it over the
            // new page; onPageFinished of the new page publishes its own DOM.
            if (BrowserStore.isStaleDomRead(pageUrl, view.url)) return@evaluateJavascript
            val parsed = runCatching { json.parseToJsonElement(encoded.orEmpty()) as? JsonPrimitive }.getOrNull()
            val raw = parsed?.contentOrNull?.takeIf { it.length <= MAX_DOM_CHARS * 4 }
            val dom = raw?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            val safe = BrowserNavigationPolicy.canonicalHttpUrl(pageUrl.orEmpty()) ?: pageUrl.orEmpty()
            val title = dom?.get("title")?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val text = dom?.get("text")?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val formFields = BrowserScripts.parseFormFields(dom?.get("fields"))
            val takeover = BrowserNavigationPolicy.isBlockPage(title, text, currentHttpStatus)
            val snapshot =
                BrowserPageSnapshot(
                    owner,
                    safe,
                    title,
                    text.take(MAX_DOM_CHARS),
                    currentHttpStatus,
                    currentRetryAfterMs,
                    loading = false,
                    blocked = takeover,
                    formFields = formFields,
                )
            publishPage(snapshot)
            if (takeover) {
                showTakeover(safe)
                if (automated && displayNow() != Display.DEFAULT_DISPLAY) {
                    scope.launch { (application as? ClaventApp)?.agentScreen?.bringToFront() }
                }
            } else if (BrowserStore.snapshot?.pausedByUser == true) {
                showPaused()
            } else if (SignInPages.has(safe)) {
                showSignIn(safe)
            } else {
                status?.visibility = View.GONE
                action?.visibility = View.GONE
            }
        }
    }

    /** Google refuses sign-in inside an app's own browser, so the way on is said at once instead of after the refusal. */
    private fun showSignIn(url: String) {
        status?.text = getString(R.string.browser_sign_in)
        status?.visibility = View.VISIBLE
        action?.text = getString(R.string.browser_sign_in_chrome)
        action?.visibility = View.VISIBLE
        action?.setOnClickListener {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(Intent(view).setPackage("com.android.chrome")) }.onFailure { runCatching { startActivity(view) } }
        }
    }

    private fun showBlocked(url: String) {
        status?.text = getString(R.string.browser_blocked)
        status?.visibility = View.VISIBLE
        action?.visibility = View.GONE
        publishPage(BrowserPageSnapshot(owner, url, loading = false, blocked = true, error = getString(R.string.browser_blocked)))
    }

    private fun showRateLimited(url: String) {
        status?.text = getString(R.string.browser_rate_limited)
        status?.visibility = View.VISIBLE
        action?.text = getString(R.string.browser_retry)
        action?.visibility = View.VISIBLE
        action?.setOnClickListener {
            handler.postDelayed({ webView?.loadUrl(url) }, policy.minIntervalMs)
        }
    }

    private fun showTakeover(url: String) {
        status?.text = getString(R.string.browser_takeover)
        status?.visibility = View.VISIBLE
        action?.text = getString(R.string.browser_open_external)
        action?.visibility = View.VISIBLE
        action?.setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** U1: the user took the page; agent reads report the pause and work stops until they resume it. */
    private fun onUserTouch() {
        handler.removeCallbacks(idleCheck)
        BrowserStore.userTouch(tabId)
        if (status?.visibility != View.VISIBLE) showPaused()
    }

    private fun showPaused() {
        status?.text = getString(R.string.browser_paused)
        status?.visibility = View.VISIBLE
        action?.text = getString(R.string.browser_resume)
        action?.visibility = View.VISIBLE
        action?.setOnClickListener {
            BrowserStore.resume(tabId)
            status?.visibility = View.GONE
            action?.visibility = View.GONE
        }
    }

    /**
     * U1b: runs one controlled command with a fixed JavaScript template (arguments JSON-quoted,
     * never agent-supplied code), then reports the token outcome and refreshes the DOM snapshot.
     */
    private fun executeCommand(
        id: Int,
        command: BrowserCommand,
        retriesLeft: Int = 16,
    ) {
        handler.post {
            pendingCommandIds.add(id)
            BrowserStore.noteAgentActivity()
            scheduleIdleCheck()
            val view = webView
            if (view == null) {
                completePending(id, "error:no-webview")
                return@post
            }
            // Re-checked on every attempt, right before the JS runs: a command issued right after
            // browser_open can beat the DOM (no snapshot yet, or still loading), so wait — bounded
            // by the retry cap — instead of matching against an empty page. A user pause or a tab
            // change since enqueue refuses with the takeover outcome instead of executing.
            when (BrowserStore.commandGate(BrowserStore.snapshot, command.tabId)) {
                BrowserCommandGate.WAIT -> {
                    if (retriesLeft > 0) {
                        handler.postDelayed({ executeCommand(id, command, retriesLeft - 1) }, COMMAND_RETRY_MS)
                    } else {
                        completePending(id, BrowserStore.NOT_READY_OUTCOME)
                    }
                    return@post
                }
                BrowserCommandGate.REFUSE -> {
                    val outcome =
                        if (BrowserStore.snapshot?.pausedByUser == true) {
                            BrowserStore.PAUSED_OUTCOME
                        } else {
                            BrowserStore.TAB_CHANGED_OUTCOME
                        }
                    completePending(id, outcome)
                    return@post
                }
                BrowserCommandGate.RUN -> Unit
            }
            val script =
                when (command) {
                    is BrowserCommand.ClickText -> BrowserScripts.clickScript(command.text)
                    is BrowserCommand.FillField -> BrowserScripts.fillScript(command.label, command.value)
                }
            view.evaluateJavascript(script) { result ->
                if (!pendingCommandIds.remove(id)) return@evaluateJavascript
                val outcome =
                    result?.trim()?.removeSurrounding("\"")?.takeIf { it != "null" } ?: "error:no-result"
                BrowserStore.completeCommand(id, outcome)
                readDom(view, view.url)
            }
        }
    }

    private fun completePending(
        id: Int,
        outcome: String,
    ) {
        pendingCommandIds.remove(id)
        BrowserStore.completeCommand(id, outcome)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun safeLogUrl(url: String): String =
        runCatching {
            val uri = URI(url)
            "${uri.scheme}://${uri.host}${uri.path.orEmpty()}"
        }.getOrDefault("invalid-url")

    override fun onSaveInstanceState(outState: Bundle) {
        webView?.url?.let { outState.putString(STATE_URL, it) }
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = webView
        if (w != null && w.canGoBack()) w.goBack() else finish()
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean = super.onKeyDown(keyCode, event)

    /**
     * Safety net: an agent-opened page left in the background with no agent activity for
     * the configured idle limit finishes itself (its JS timers were heating the phone after
     * the turn). A page the user opened or took over, one on the user's screen, and one another turn
     * still drives are left alone; the check re-arms while the page stays agent-opened.
     */
    @Volatile private var activityResumed = false

    private val agentSettings by lazy { AppSettings(applicationContext) }

    /** The user's browser idle close minutes (Settings › Agent limits), in milliseconds. */
    private fun idleMs(): Long = agentSettings.currentAgentLimits().browserIdleMinutes * BrowserIdlePolicy.MINUTE_MS

    private val idleCheck: Runnable =
        object : Runnable {
            override fun run() {
                val backgrounded = displayNow() != Display.DEFAULT_DISPLAY || !activityResumed
                val otherTurn = TurnResources.shared.retainedBy(BrowserStore.RESOURCE_NAME).isNotEmpty()
                if (
                    BrowserIdlePolicy.shouldFinish(
                        BrowserIdlePolicy.IdleCheck(
                            agentOpened = BrowserStore.agentOpened,
                            pausedByUser = BrowserStore.snapshot?.pausedByUser == true,
                            backgrounded = backgrounded,
                            idleMs = BrowserStore.idleMs(),
                            otherTurnActive = otherTurn,
                            idleLimitMs = idleMs(),
                        ),
                    )
                ) {
                    finishBrowser()
                } else if (BrowserStore.agentOpened) {
                    handler.postDelayed(this, idleMs())
                }
            }
        }

    private fun scheduleIdleCheck() {
        handler.removeCallbacks(idleCheck)
        handler.postDelayed(idleCheck, idleMs())
    }

    /** Stops the page and finishes the activity; [onDestroy] destroys the WebView and clears the store. */
    private fun finishBrowser() {
        if (isFinishing) return
        handler.removeCallbacks(idleCheck)
        webView?.stopLoading()
        webView?.onPause()
        DiagLog.log(TAG, "finished by turn-end release or the idle safety net")
        finish()
    }

    override fun onPause() {
        activityResumed = false
        // A backgrounded WebView must not keep its JS timers running (the overheating report).
        webView?.onPause()
        scheduleIdleCheck()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        webView?.onResume()
    }

    override fun onDestroy() {
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        // A command still waiting for its retry must fail now, not leave its caller to time out.
        val pending = pendingCommandIds.toList()
        pendingCommandIds.clear()
        pending.forEach { BrowserStore.completeCommand(it, BrowserStore.DESTROYED_OUTCOME) }
        BrowserStore.clear(owner)
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "browser"
        const val EXTRA_URL = "url"
        const val EXTRA_AUTOMATED = "automated"
        const val EXTRA_TAB_ID = "tab_id"
        private const val STATE_URL = "state_url"
        const val HOME = "https://www.google.com"
        private const val MAX_DOM_CHARS = 50_000
        private const val COMMAND_RETRY_MS = 500L

        fun intent(
            context: Context,
            url: String?,
            automated: Boolean = false,
            tabId: Int = 0,
        ): Intent =
            Intent(context, BrowserActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_AUTOMATED, automated)
                .putExtra(EXTRA_TAB_ID, tabId)

        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }
}

/** The display the page is on; Android 10 knows it only through the window manager. */
private fun Activity.displayNow(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        display?.displayId ?: Display.DEFAULT_DISPLAY
    } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.displayId
    }
