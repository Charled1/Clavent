package dev.clavent.invest.price

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** A GET, or a POST when [body] is set. */
data class HttpRequest(
    val url: String,
    val body: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

fun interface HttpGet {
    suspend fun get(req: HttpRequest): Result<String>
}

object Http {
    private const val TIMEOUT_MS = 10_000

    /** `HttpURLConnection`, 10 s connect/read timeout, one attempt; a non-2xx status is a failure. */
    val default =
        HttpGet { req ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val c = URL(req.url).openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = TIMEOUT_MS
                        c.readTimeout = TIMEOUT_MS
                        c.setRequestProperty("User-Agent", "Mozilla/5.0")
                        req.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                        if (req.body != null) {
                            c.requestMethod = "POST"
                            c.doOutput = true
                            c.outputStream.use { it.write(req.body.toByteArray()) }
                        }
                        val code = c.responseCode
                        check(code in 200..299) { "HTTP $code" }
                        c.inputStream.bufferedReader().use { it.readText() }
                    } finally {
                        c.disconnect()
                    }
                }
            }
        }
}
