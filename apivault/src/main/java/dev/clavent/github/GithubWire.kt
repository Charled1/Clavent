package dev.clavent.github

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** [GithubHttp] over the JDK's own client: no redirects, short waits, a small answer. */
object GithubWire : GithubHttp {
    private const val WAIT_MS = 10_000
    private const val MOST = 64 * 1024

    override fun send(
        url: String,
        form: Map<String, String>?,
        bearer: String?,
    ): GithubReply {
        val link = URL(url).openConnection() as HttpURLConnection
        try {
            link.instanceFollowRedirects = false
            link.useCaches = false
            link.connectTimeout = WAIT_MS
            link.readTimeout = WAIT_MS
            link.setRequestProperty("Accept", "application/json")
            link.setRequestProperty("User-Agent", "Clavent-Android")
            if (bearer != null) link.setRequestProperty("Authorization", "Bearer $bearer")
            if (form != null) {
                link.requestMethod = "POST"
                link.doOutput = true
                link.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                link.outputStream.use { it.write(encode(form).toByteArray()) }
            }
            val status = link.responseCode
            val stream = if (status >= HttpURLConnection.HTTP_BAD_REQUEST) link.errorStream else link.inputStream
            return GithubReply(status, stream?.use { String(read(it::read)) }.orEmpty())
        } finally {
            link.disconnect()
        }
    }

    private fun encode(form: Map<String, String>): String = form.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

    private fun read(next: (ByteArray, Int, Int) -> Int): ByteArray {
        val room = ByteArray(MOST)
        var filled = 0
        while (filled < MOST) {
            val n = next(room, filled, MOST - filled)
            if (n < 0) return room.copyOf(filled)
            filled += n
        }
        throw IOException("github: answer too long")
    }
}
