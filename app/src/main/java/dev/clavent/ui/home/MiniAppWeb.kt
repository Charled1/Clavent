package dev.clavent.ui.home

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.clavent.R
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.tools.miniapp.MiniAppManifests
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection

internal fun miniAppAsset(
    root: File,
    path: String,
): File? {
    val relative = path.removePrefix("/").ifEmpty { "index.html" }
    val parts = relative.split('/')
    val reserved = setOf("versions", "kv.json", "log.txt", ".incoming")
    val file = File(root.canonicalFile, relative)
    return file.takeIf {
        parts.none { it.isEmpty() || it.startsWith('.') || '\\' in it } &&
            parts.first().lowercase() !in reserved && it.canonicalFile == it.absoluteFile && it.isFile
    }
}

/** Exact hostnames only: a hand-edited manifest can never inject its own CSP directives by host name. */
private val HOST_NAME = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")

internal fun miniAppCsp(hosts: List<String>): String {
    val network = hosts.filter { HOST_NAME.matches(it) }.joinToString(" ") { "https://$it" }
    return "default-src 'self'; script-src 'self' 'unsafe-inline'; connect-src 'self' $network; " +
        "img-src 'self' data: $network; style-src 'self' 'unsafe-inline'; frame-src 'none'; " +
        "form-action 'self'; base-uri 'none'; object-src 'none'; worker-src 'none'"
}

private val bootstrap =
    """
    <script>
    (() => {
      for (const key of ['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel','WebTransport']) {
        Object.defineProperty(window, key, {value: undefined, configurable: false});
      }
      let seq = 0;
      const pending = new Map();
      const ready = new Promise(resolve => {
        window.addEventListener('message', function receive(e) {
          if (e.data !== 'clavent.port' || !e.ports.length) return;
          window.removeEventListener('message', receive);
          const port = e.ports[0];
          port.onmessage = event => {
            const {id, result, error} = JSON.parse(event.data);
            const task = pending.get(id);
            pending.delete(id);
            if (task) error ? task.reject(new Error(error)) : task.resolve(result);
          };
          resolve(port);
        });
      });
      // window.orion: the name mini apps written before the rename call.
      window.clavent = window.orion = {call: async (tool, args = {}) => {
        const port = await ready;
        const id = ++seq;
        const data = JSON.stringify({id, tool, args});
        return new Promise((resolve, reject) => {
          pending.set(id, {resolve, reject});
          port.postMessage(data);
        });
      }};
    })();
    </script>
    """.trimIndent()

private class MiniAppClient(
    private val root: File,
    private val manifest: MiniAppManifest,
    private val connect: (WebMessagePort) -> Unit,
    private val onError: () -> Unit,
) : WebViewClient() {
    val origin: Uri = Uri.parse("https://${manifest.id}.miniapp.clavent.local")
    private val hosts = manifest.network?.hosts.orEmpty()
    var port: WebMessagePort? = null

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean = true

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val uri = request.url
        val own = uri.scheme == "https" && uri.authority == origin.authority
        val remote = !request.isForMainFrame && uri.scheme == "https" && uri.authority in hosts
        return when {
            own -> runCatching { asset(uri.path.orEmpty()) }.getOrNull() ?: blocked()
            remote -> null
            else -> blocked()
        }
    }

    private fun blocked(): WebResourceResponse {
        val forbidden = HttpURLConnection.HTTP_FORBIDDEN
        return WebResourceResponse("text/plain", "utf-8", forbidden, "Forbidden", emptyMap(), null)
    }

    private fun asset(path: String): WebResourceResponse? {
        val file = miniAppAsset(root, path) ?: return null
        val bytes = file.readBytes()
        val current = MiniAppManifests.parse(File(root, "manifest.json").readText())
        return if (current == manifest) response(file, bytes) else null
    }

    private fun response(
        file: File,
        bytes: ByteArray,
    ): WebResourceResponse {
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
        val mime = type ?: "application/octet-stream"
        val body =
            if (mime == "text/html") {
                val html = bytes.toString(Charsets.UTF_8)
                val offset = Regex("(?i)^\\s*<!doctype[^>]*>").find(html)?.value?.length ?: 0
                (html.take(offset) + bootstrap + html.drop(offset)).byteInputStream()
            } else {
                bytes.inputStream()
            }
        val headers =
            mapOf(
                "Content-Security-Policy" to miniAppCsp(hosts),
                "Cache-Control" to "no-store",
                "X-Content-Type-Options" to "nosniff",
            )
        return WebResourceResponse(mime, "utf-8", HttpURLConnection.HTTP_OK, "OK", headers, body)
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        if (request.isForMainFrame) onError()
    }

    override fun onPageFinished(
        view: WebView,
        url: String,
    ) {
        if (url != "$origin/index.html" || port != null) return
        val channel = view.createWebMessageChannel()
        port = channel[0]
        connect(channel[0])
        view.postWebMessage(WebMessage("clavent.port", arrayOf(channel[1])), origin)
    }
}

private fun WebMessagePort.attach(
    scope: CoroutineScope,
    bridge: MiniAppBridge,
    blocked: String,
) {
    setWebMessageCallback(
        object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(
                port: WebMessagePort,
                message: WebMessage,
            ) {
                val request = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return
                val response = JSONObject().put("id", request.optLong("id"))
                scope.launch {
                    val result =
                        runCatching {
                            val args = Json.parseToJsonElement(request.getJSONObject("args").toString()) as JsonObject
                            bridge.call(request.getString("tool"), args)
                        }.getOrNull()
                    ensureActive()
                    if (result == null) {
                        response.put("error", blocked)
                    } else {
                        response.put("result", JSONObject().put("text", result.text).put("effect", result.effect.name))
                    }
                    port.postMessage(WebMessage(response.toString()))
                }
            }
        },
    )
}

@Composable
internal fun MiniAppWeb(
    bridge: MiniAppBridge,
    root: File,
    modifier: Modifier,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blocked = stringResource(R.string.mini_blocked)
    val client =
        remember(bridge) {
            MiniAppClient(root, bridge.manifest, { it.attach(scope, bridge, blocked) }, onError)
        }
    val web =
        remember(client) {
            WebView(context).apply {
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.allowUniversalAccessFromFileURLs = false
                settings.allowFileAccessFromFileURLs = false
                settings.domStorageEnabled = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.blockNetworkLoads = bridge.manifest.network?.hosts.isNullOrEmpty()
                settings.javaScriptEnabled = true
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webChromeClient =
                    object : WebChromeClient() {
                        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                    }
                webViewClient = client
                loadUrl("${client.origin}/index.html")
            }
        }
    AndroidView(factory = { web }, modifier = modifier)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(web, owner) {
        // Off the screen it rests: a mini app never works on its own.
        val watch =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) web.onPause()
                if (event == Lifecycle.Event.ON_RESUME) web.onResume()
            }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            client.port?.close()
            web.stopLoading()
            web.webViewClient = WebViewClient()
            web.destroy()
        }
    }
}
