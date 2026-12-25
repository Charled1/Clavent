package dev.clavent.siteapi

import dev.clavent.apivault.HostResolver
import dev.clavent.apivault.SystemHostResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap

/** One HTTP answer as the transport saw it. Bodies are capped; [tooLarge] says the cap was hit. */
data class SiteReply(
    val status: Int,
    val location: String?,
    val contentType: String,
    val body: String,
    val retryAfterSeconds: Long? = null,
    val tooLarge: Boolean = false,
)

/** The network edge of the site fetcher. Redirects are never followed here; [SiteFetcher] re-checks each hop. */
interface SiteTransport {
    /** Blocking GET with exactly [headers]; throws [IOException] on network trouble. */
    fun get(
        url: String,
        headers: Map<String, String>,
    ): SiteReply
}

/** The `HttpURLConnection` transport: redirects off, 10 s timeouts, body capped at [MAX_BODY_BYTES]. */
object HttpUrlSiteTransport : SiteTransport {
    const val MAX_BODY_BYTES = 1024 * 1024
    private const val TIMEOUT_MS = 10_000
    private const val BUFFER = 8192

    override fun get(
        url: String,
        headers: Map<String, String>,
    ): SiteReply {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val status = connection.responseCode
            val location = connection.getHeaderField("Location")
            val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            val stream: InputStream? =
                when {
                    status in 300..399 -> null
                    status >= HttpURLConnection.HTTP_BAD_REQUEST -> connection.errorStream
                    else -> connection.inputStream
                }
            val type = connection.contentType.orEmpty()
            val (body, tooLarge) = readCapped(stream, charsetOf(type))
            return SiteReply(status, location, type, body, retryAfter, tooLarge)
        } finally {
            connection.disconnect()
        }
    }

    /** The charset the answer names; older Turkish sites still send windows-1254. */
    internal fun charsetOf(contentType: String): Charset {
        val name = CHARSET.find(contentType)?.groupValues?.get(1) ?: return Charsets.UTF_8
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }

    private val CHARSET = Regex("charset=[\"']?([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE)

    private fun readCapped(
        stream: InputStream?,
        charset: Charset,
    ): Pair<String, Boolean> {
        if (stream == null) return "" to false
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER)
        stream.use { input ->
            var remaining = MAX_BODY_BYTES + 1
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
        }
        val bytes = out.toByteArray()
        return if (bytes.size > MAX_BODY_BYTES) {
            String(bytes, 0, MAX_BODY_BYTES, charset) to true
        } else {
            String(bytes, charset) to false
        }
    }
}

/** What a fetch came back with. Only [Answer] carries data, and only when the status says it is an answer. */
sealed interface FetchResult {
    data class Answer(
        val status: Int,
        val body: String,
        val contentType: String,
        val finalUrl: String,
        val retryAfterMs: Long? = null,
    ) : FetchResult

    /** A rule says no: the boundary, robots.txt or a private address. Asking again would not change it. */
    data class Refused(val reason: String) : FetchResult

    data class TooSoon(val retryAfterMs: Long) : FetchResult

    /** Network or server trouble, also while reading robots.txt: the same call may work later. */
    data class Unavailable(val reason: String) : FetchResult
}

/** One call at a time per host with a gap between calls (ADR-0102 §4), and silence for as long as a site asks. */
class SitePacer(private val now: () -> Long) {
    private val next = HashMap<String, Long>()

    /** Books the next free moment of [host] and returns the wait until it; null (and nothing booked) when that is over [patienceMs]. */
    @Synchronized
    fun book(
        host: String,
        gapMs: Long,
        patienceMs: Long,
    ): Long? {
        val at = now()
        val start = maxOf(at, next[host] ?: 0L)
        if (start - at > patienceMs) return null
        next[host] = start + gapMs
        return start - at
    }

    @Synchronized
    fun waitFor(host: String): Long = ((next[host] ?: 0L) - now()).coerceAtLeast(0L)

    @Synchronized
    fun silence(
        host: String,
        ms: Long,
    ) {
        next[host] = maxOf(next[host] ?: 0L, now() + ms)
    }

    companion object {
        /** Between two calls of saved recipes to one host. */
        const val CALL_GAP_MS = 5_000L

        /** Between the addresses of one page visit; the page itself has just asked for all of them at once. */
        const val VISIT_GAP_MS = 1_000L

        /** A call waits this long for its turn; beyond it the caller is told to come back. */
        const val PATIENCE_MS = 15_000L
    }
}

/**
 * The only way a site recipe or a find reads the web (ADR-0102): boundary, robots.txt, host pacing,
 * public-address check on every hop, redirects re-checked, no cookies and no credentials ever sent.
 */
class SiteFetcher(
    private val transport: SiteTransport,
    private val resolver: HostResolver = SystemHostResolver,
    private val now: () -> Long = System::currentTimeMillis,
    private val audit: (String) -> Unit = {},
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val pacer = SitePacer(now)
    private val robots = ConcurrentHashMap<String, Pair<Long, SiteRobotsRules>>()

    /** Reads [url], waiting a short while for the host's turn. [visit] marks the addresses of a page that was just loaded. */
    suspend fun fetch(
        url: String,
        visit: Boolean = false,
    ): FetchResult {
        SiteBoundary.checkRequestUrl(url)?.let { return FetchResult.Refused(it) }
        gate(url)?.let { return it }
        val host = hostOf(url)
        val asked = robots[host]?.second?.delayMs ?: 0L
        val gap = maxOf(asked, if (visit) SitePacer.VISIT_GAP_MS else SitePacer.CALL_GAP_MS)
        val wait = pacer.book(host, gap, SitePacer.PATIENCE_MS) ?: return FetchResult.TooSoon(pacer.waitFor(host))
        if (wait > 0) sleep(wait)
        return withContext(Dispatchers.IO) { follow(url) }
    }

    /** Null when robots.txt lets [url] be read; otherwise why not, or that robots.txt could not be read just now. */
    suspend fun gate(url: String): FetchResult? = withContext(Dispatchers.IO) { gateNow(url) }

    /** Whether the page's own scripts may load from [host]: https hosts on public addresses that are no bank or identity site. */
    fun openToPage(host: String): Boolean = !SiteBoundary.isIdentityOrBank(host) && reach(host) == null

    private fun follow(start: String): FetchResult {
        var current = start
        var count = 0
        while (true) {
            val host = hostOf(current)
            reach(host)?.let { return it }
            val reply =
                try {
                    transport.get(current, HEADERS)
                } catch (e: IOException) {
                    return FetchResult.Unavailable("the request failed")
                }
            audit("site_api host=$host status=${reply.status}")
            val location = reply.location
            if (reply.status in REDIRECT && location != null) {
                if (++count > MAX_HOPS) return FetchResult.Unavailable("too many redirects")
                val next =
                    runCatching { URI(current).resolve(location).toString() }.getOrNull()
                        ?: return FetchResult.Refused("a redirect points nowhere usable")
                SiteBoundary.checkRequestUrl(next)?.let { return FetchResult.Refused(it) }
                gateNow(next)?.let { return it }
                current = next
                continue
            }
            if (reply.tooLarge) return FetchResult.Refused("the answer is larger than 1 MiB")
            val retryAfterMs = reply.retryAfterSeconds?.coerceIn(0, MAX_RETRY_AFTER_S)?.times(MS)
            if (reply.status == HTTP_TOO_MANY) pacer.silence(host, retryAfterMs ?: QUIET_MS)
            return when {
                reply.status in REDIRECT -> FetchResult.Unavailable("a redirect without a target")
                reply.status >= HTTP_SERVER_MIN -> FetchResult.Unavailable("the site is unavailable (HTTP ${reply.status})")
                else -> FetchResult.Answer(reply.status, reply.body, reply.contentType, current, retryAfterMs)
            }
        }
    }

    private fun gateNow(url: String): FetchResult? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return FetchResult.Refused("the address is not valid")
        val host = uri.host ?: return FetchResult.Refused("the address has no host")
        val rules =
            when (val read = rulesFor(host)) {
                is Robots.Known -> read.rules
                is Robots.Unknown -> return read.why
            }
        val path = (uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/") + (uri.rawQuery?.let { "?$it" }.orEmpty())
        return if (rules.allowed(path)) null else FetchResult.Refused("robots.txt disallows this path")
    }

    private sealed interface Robots {
        data class Known(val rules: SiteRobotsRules) : Robots

        data class Unknown(val why: FetchResult) : Robots
    }

    private fun rulesFor(host: String): Robots {
        val at = now()
        robots[host]?.let { (fetched, rules) -> if (at - fetched < ROBOTS_TTL_MS) return Robots.Known(rules) }
        var url = "https://$host/robots.txt"
        repeat(MAX_HOPS + 1) {
            reach(hostOf(url))?.let { return Robots.Unknown(it) }
            val reply =
                try {
                    transport.get(url, HEADERS)
                } catch (e: IOException) {
                    return Robots.Unknown(FetchResult.Unavailable("the site could not be reached"))
                }
            val location = reply.location
            if (reply.status in REDIRECT && location != null) {
                val next = runCatching { URI(url).resolve(location).toString() }.getOrDefault("")
                SiteBoundary.checkPageUrl(next)?.let { return Robots.Unknown(FetchResult.Refused("robots.txt could not be read for this host")) }
                url = next
                return@repeat
            }
            val rules =
                when {
                    reply.status == HTTP_OK -> SiteRobots.parse(reply.body)
                    reply.status == HTTP_NOT_FOUND || reply.status == HTTP_GONE -> SiteRobots.parse("")
                    reply.status == HTTP_TOO_MANY || reply.status >= HTTP_SERVER_MIN ->
                        return Robots.Unknown(FetchResult.Unavailable("robots.txt cannot be read just now (HTTP ${reply.status})"))
                    else -> return Robots.Unknown(FetchResult.Refused("robots.txt could not be read for this host (HTTP ${reply.status})"))
                }
            robots[host] = at to rules
            return Robots.Known(rules)
        }
        return Robots.Unknown(FetchResult.Refused("robots.txt redirects too often"))
    }

    /** Null when [host] resolves to public addresses only. No answer from DNS is trouble, a private address is a refusal. */
    private fun reach(host: String): FetchResult? {
        val addresses: List<InetAddress> =
            try {
                resolver.resolve(host)
            } catch (e: IOException) {
                return FetchResult.Unavailable("the host name could not be resolved")
            }
        return if (SiteBoundary.allPublic(addresses)) null else FetchResult.Refused("the host does not resolve to public addresses")
    }

    private fun hostOf(url: String): String = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")

    companion object {
        const val MAX_HOPS = 3
        const val ROBOTS_TTL_MS = 24L * 60 * 60 * 1000
        private const val MS = 1000L
        private const val QUIET_MS = 10 * 60 * MS
        private const val MAX_RETRY_AFTER_S = 24L * 60 * 60
        private const val HTTP_OK = 200
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_GONE = 410
        private const val HTTP_TOO_MANY = 429
        private const val HTTP_SERVER_MIN = 500
        private val REDIRECT = 300..399
        val HEADERS =
            mapOf(
                "Accept" to "application/json, text/html;q=0.8",
                "User-Agent" to "ClaventSiteApi/1 (public data, no login)",
            )
    }
}
