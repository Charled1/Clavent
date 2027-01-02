package dev.clavent.github

import kotlinx.serialization.json.JsonElement
import java.net.HttpURLConnection
import java.net.URL

/** [RepoHttp] over the JDK's own client, to api.github.com only: no redirects, short waits. */
object RepoWire : RepoHttp {
    private const val WAIT_MS = 15_000
    private const val MOST = 4 * 1024 * 1024

    override fun send(
        method: String,
        path: String,
        body: JsonElement?,
        bearer: String,
    ): GithubReply {
        val link = URL("https://api.github.com$path").openConnection() as HttpURLConnection
        try {
            link.instanceFollowRedirects = false
            link.useCaches = false
            link.connectTimeout = WAIT_MS
            link.readTimeout = WAIT_MS
            link.requestMethod = method
            link.setRequestProperty("Accept", "application/vnd.github+json")
            link.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            link.setRequestProperty("User-Agent", "Clavent-Android")
            link.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                link.doOutput = true
                link.setRequestProperty("Content-Type", "application/json")
                link.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = link.responseCode
            val stream = if (status >= HttpURLConnection.HTTP_BAD_REQUEST) link.errorStream else link.inputStream
            return GithubReply(status, stream?.use { it.readNBytes(MOST).decodeToString() }.orEmpty())
        } finally {
            link.disconnect()
        }
    }
}
