package dev.clavent.tools.media

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** A provider's answer with its headers (names in lower case). */
class MediaReply(
    val code: Int,
    val text: String,
    val headers: Map<String, String> = emptyMap(),
)

/** Blocking HTTP for generation calls; the fake in tests records and replies without a network. */
interface MediaHttp {
    fun postJson(
        url: String,
        bearer: String,
        json: String,
    ): Pair<Int, String>

    fun getJson(
        url: String,
        bearer: String,
    ): Pair<Int, String> = throw UnsupportedOperationException("GET not supported")

    fun getBytes(url: String): ByteArray

    fun getBytes(
        url: String,
        bearer: String?,
    ): ByteArray = getBytes(url)

    /** One request with exactly these headers; a redirect is an answer, never followed (the key would go along). */
    fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        json: String?,
    ): MediaReply = throw UnsupportedOperationException("send not supported")

    fun getBytes(
        url: String,
        headers: Map<String, String>,
    ): ByteArray = getBytes(url)
}

class UrlConnectionMediaHttp : MediaHttp {
    override fun postJson(
        url: String,
        bearer: String,
        json: String,
    ): Pair<Int, String> = requestText("POST", url, bearer, json)

    override fun getJson(
        url: String,
        bearer: String,
    ): Pair<Int, String> = requestText("GET", url, bearer, null)

    private fun requestText(
        method: String,
        url: String,
        bearer: String,
        body: String?,
    ): Pair<Int, String> = request(method, url, mapOf("Authorization" to "Bearer $bearer"), body, follow = true).let { it.code to it.text }

    override fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        json: String?,
    ): MediaReply = request(method, url, headers, json, follow = false)

    private fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        follow: Boolean,
    ): MediaReply {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = follow
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 180_000
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        return try {
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val answered =
                connection.headerFields.orEmpty().entries
                    .mapNotNull { (name, values) -> name?.lowercase()?.let { it to values.lastOrNull().orEmpty() } }
                    .toMap()
            MediaReply(connection.responseCode, text, answered)
        } finally {
            connection.disconnect()
        }
    }

    override fun getBytes(url: String): ByteArray = getBytes(url, emptyMap())

    override fun getBytes(
        url: String,
        bearer: String?,
    ): ByteArray = getBytes(url, bearer?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty())

    override fun getBytes(
        url: String,
        headers: Map<String, String>,
    ): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 120_000
        // A file is often handed over to a storage site: that one is asked without the headers, so the key stays home.
        connection.instanceFollowRedirects = headers.isEmpty()
        headers.forEach(connection::setRequestProperty)
        try {
            val next = connection.getHeaderField("Location").takeIf { headers.isNotEmpty() && connection.responseCode in 300..399 }
            if (next != null) {
                val address = URL(URL(url), next)
                check(address.protocol == "https") { "the file moved to an address without https, which I do not open" }
                return getBytes(address.toString())
            }
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("download failed: HTTP ${connection.responseCode}")
            }
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_IMAGE_BYTES) throw IllegalStateException("downloaded file exceeds 20 MB")
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    }
}
