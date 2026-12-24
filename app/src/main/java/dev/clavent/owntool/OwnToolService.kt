package dev.clavent.owntool

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/**
 * ADR-0109: runs one tool the agent wrote, with the screen off if need be. It lives in the process `:owntools` with a web
 * data folder of its own, loads nothing from anywhere, and only passes messages: which phone tool may answer is decided
 * by the app's own process ([AndroidOwnSandbox]). The process ends with the run, and so does code that will not stop.
 */
class OwnToolService : Service() {
    private var view: WebView? = null
    private var port: WebMessagePort? = null

    override fun onCreate() {
        super.onCreate()
        // Before any other web call in this process; a second call would throw.
        runCatching { WebView.setDataDirectorySuffix(PROCESS) }
    }

    override fun onBind(intent: Intent): IBinder =
        Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    val text = msg.data.getString(TEXT) ?: return
                    when (msg.what) {
                        START -> msg.replyTo?.let { begin(text, it) }
                        ANSWER -> port?.postMessage(WebMessage(text))
                    }
                }
            },
        ).binder

    override fun onDestroy() {
        port?.close()
        view?.destroy()
        view = null
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun begin(
        job: String,
        app: Messenger,
    ) {
        if (view != null) return
        val box = assets.open(BOX).bufferedReader().use { it.readText() }
        val web = WebView(applicationContext)
        view = web
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
        }
        CookieManager.getInstance().setAcceptCookie(false)
        web.webViewClient = Client(job) { text -> runCatching { app.send(message(ASK, text)) } }
        web.loadDataWithBaseURL(ORIGIN, box, "text/html", "utf-8", null)
    }

    private inner class Client(
        private val job: String,
        private val tell: (String) -> Unit,
    ) : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean = true

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? =
            // The worker's own text is a blob made by the page; everything else gets an empty answer.
            if (request.url.scheme == "blob") null else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

        override fun onPageFinished(
            view: WebView,
            url: String?,
        ) {
            if (port != null) return
            val channel = view.createWebMessageChannel()
            port = channel[0]
            channel[0].setWebMessageCallback(
                object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(
                        port: WebMessagePort,
                        message: WebMessage,
                    ) {
                        val text = message.data.orEmpty()
                        tell(if (text.length <= MAX_TEXT) text else TOO_LONG)
                    }
                },
            )
            view.postWebMessage(WebMessage("port", arrayOf(channel[1])), Uri.parse(ORIGIN))
            channel[0].postMessage(WebMessage(job))
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            tell(GONE)
            return true
        }
    }

    internal companion object {
        /** The process name's ending, also the name of its web data folder. */
        const val PROCESS = "owntools"
        const val TEXT = "text"
        const val START = 1
        const val ANSWER = 2
        const val ASK = 3

        /** One message must fit the system's message buffer with room to spare. */
        const val MAX_TEXT = 120_000
        private const val BOX = "own-tools/box.html"
        private const val ORIGIN = "https://box.owntools.clavent.local"
        private const val TOO_LONG = """{"ask":"end","ok":false,"why":"it handed out more than fits"}"""
        private const val GONE = """{"ask":"end","ok":false,"why":"it needed too much memory"}"""

        fun message(
            what: Int,
            text: String,
        ): Message = Message.obtain(null, what).apply { data = Bundle().apply { putString(TEXT, text) } }
    }
}
