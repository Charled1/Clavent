package dev.clavent.siteapi

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.net.http.SslError
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * ADR-0102 §1: loads one public page and writes down what it asked for. It runs in the process `:siteprobe` with a
 * web data folder of its own, so it can neither see nor change what the app's browser holds: there is no sign-in to
 * send. Everything it stored is deleted after the visit and the process ends with it.
 */
class SiteProbeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val rules = SiteFetcher(HttpUrlSiteTransport)
    private val open = ConcurrentHashMap<String, Boolean>()
    private var view: WebView? = null
    private var finish: ((JsonObject) -> Unit)? = null
    private var status: Int? = null

    override fun onCreate() {
        super.onCreate()
        // Before any other web call in this process; a second call would throw.
        runCatching { WebView.setDataDirectorySuffix(PROCESS) }
    }

    override fun onBind(intent: Intent): IBinder =
        Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    val url = msg.data.getString(URL) ?: return
                    val out = msg.data.getString(OUT) ?: return
                    val answer = msg.replyTo ?: return
                    load(url) { result ->
                        val written = runCatching { File(out).writeText(result.toString()) }.isSuccess
                        runCatching { answer.send(Message.obtain(null, if (written) DONE else FAILED)) }
                    }
                }
            },
        ).binder

    override fun onDestroy() {
        close()
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun load(
        url: String,
        onDone: (JsonObject) -> Unit,
    ) {
        close()
        status = null
        finish = onDone
        forget()
        CookieManager.getInstance().setAcceptCookie(false)
        ServiceWorkerController.getInstance().serviceWorkerWebSettings.blockNetworkLoads = true
        val web = WebView(applicationContext)
        view = web
        web.settings.apply {
            javaScriptEnabled = true
            // Many pages stop at the first line without it; it lives in this process's own folder and is deleted.
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
        }
        web.webChromeClient = SilentChrome
        web.webViewClient = Client()
        // Pages load their lists only for what is on the screen: give this one a screen.
        val exactly = View.MeasureSpec.EXACTLY
        web.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, exactly), View.MeasureSpec.makeMeasureSpec(HEIGHT, exactly))
        web.layout(0, 0, WIDTH, HEIGHT)
        web.loadUrl(url)
        main.postDelayed({ if (view === web) collect(web) }, LAST_LOOK_MS)
    }

    private inner class Client : WebViewClient() {
        private var watching = false

        /** The page may forward to another allowed page (example.com to www.example.com) while it loads, and nowhere after that. */
        override fun shouldOverrideUrlLoading(
            v: WebView,
            request: WebResourceRequest,
        ): Boolean = watching || !request.isForMainFrame || SiteBoundary.checkPageUrl(request.url.toString()) != null

        override fun shouldInterceptRequest(
            v: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val url = request.url
            if (url.scheme == "data" || url.scheme == "blob" || url.scheme == "about") return null
            val host = url.host.orEmpty()
            val plain = url.scheme == "https" && (url.port == -1 || url.port == HTTPS_PORT)
            // Runs off the main thread, so the name lookup inside is fine here.
            val allowed = plain && open.getOrPut(host) { runCatching { rules.openToPage(host) }.getOrDefault(false) }
            return if (allowed) null else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }

        override fun onReceivedHttpError(
            v: WebView,
            request: WebResourceRequest,
            response: WebResourceResponse,
        ) {
            if (request.isForMainFrame) status = response.statusCode
        }

        override fun onReceivedError(
            v: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame && v === view) done(failure("the page could not be loaded"))
        }

        override fun onReceivedSslError(
            v: WebView,
            handler: SslErrorHandler,
            error: SslError,
        ) = handler.cancel()

        override fun onRenderProcessGone(
            v: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            if (v === view) done(failure("the page needed too much memory"))
            return true
        }

        override fun onPageFinished(
            v: WebView,
            url: String?,
        ) {
            if (watching || v !== view) return
            watching = true
            settle(v, seen = -1, quiet = 0)
        }
    }

    /** Waits until the page has stopped asking for more. */
    private fun settle(
        v: WebView,
        seen: Int,
        quiet: Int,
    ) {
        main.postDelayed({
            if (v !== view) return@postDelayed
            v.evaluateJavascript("performance.getEntriesByType('resource').length") { raw ->
                if (v !== view) return@evaluateJavascript
                val count = raw?.toIntOrNull() ?: 0
                val still = if (count == seen) quiet + 1 else 0
                if (still >= QUIET_LOOKS) collect(v) else settle(v, count, still)
            }
        }, LOOK_MS)
    }

    private fun collect(v: WebView) {
        v.evaluateJavascript(SCRIPT) { raw ->
            if (v !== view) return@evaluateJavascript
            val page = runCatching { Json.parseToJsonElement(Json.parseToJsonElement(raw).jsonPrimitive.content) as JsonObject }.getOrNull()
            if (page == null) {
                done(failure("the page could not be read"))
            } else {
                val extra = mapOf("url" to JsonPrimitive(v.url.orEmpty())) + status?.let { mapOf("status" to JsonPrimitive(it)) }.orEmpty()
                done(JsonObject(page + extra))
            }
        }
    }

    private fun failure(reason: String) = JsonObject(mapOf("error" to JsonPrimitive(reason)))

    private fun done(result: JsonObject) {
        val report = finish ?: return
        finish = null
        close()
        report(result)
    }

    private fun close() {
        val old = view ?: return
        view = null
        main.removeCallbacksAndMessages(null)
        old.stopLoading()
        old.destroy()
        forget()
    }

    private fun forget() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
    }

    /** Pages must not hang on a question nobody can see. */
    private object SilentChrome : WebChromeClient() {
        override fun onJsAlert(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult,
        ): Boolean = true.also { result.cancel() }

        override fun onJsConfirm(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult,
        ): Boolean = true.also { result.cancel() }

        override fun onJsBeforeUnload(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult,
        ): Boolean = true.also { result.confirm() }

        override fun onJsPrompt(
            view: WebView?,
            url: String?,
            message: String?,
            defaultValue: String?,
            result: JsPromptResult,
        ): Boolean = true.also { result.cancel() }
    }

    internal companion object {
        /** The process name's ending, also the name of its web data folder. */
        const val PROCESS = "siteprobe"
        const val URL = "url"
        const val OUT = "out"
        const val DONE = 1
        const val FAILED = 2
        private const val HTTPS_PORT = 443
        private const val WIDTH = 1080
        private const val HEIGHT = 2400
        private const val LOOK_MS = 700L
        private const val QUIET_LOOKS = 3
        private const val LAST_LOOK_MS = 18_000L

        /** Read-only: the addresses the page asked for with fetch or XHR, its title and its HTML, as one JSON string. */
        private const val SCRIPT =
            "(function(){var r=[];try{performance.getEntriesByType('resource').forEach(function(e){" +
                "if((e.initiatorType==='fetch'||e.initiatorType==='xmlhttprequest')&&e.name.length<2000){r.push(e.name);}});}catch(e){}" +
                "return JSON.stringify({resources:r.slice(0,80),title:document.title," +
                "html:document.documentElement.outerHTML.slice(0,1048576)});})()"
    }
}
