package dev.clavent.engine

import dev.clavent.brain.ModelPlace
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.runtime.McpUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Where the user's own model services can search the web, with the model that asks. */
class SearchPlace(val place: ModelPlace, val model: String)

/**
 * The web for the brain: a search done by a model service the user already has, and a page read as text.
 * [places] stand in the order they are asked: the chat's own service first.
 */
class WebReach(
    private val places: () -> List<SearchPlace>,
    private val check: (String) -> String? = { McpUrls.validate(it) },
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
) {
    val tools = listOf(Search(), Fetch())

    fun has(name: String) = tools.any { it.name == name }

    private inner class Search :
        SimpleTool(
            "web_search",
            "web",
            Risk.READ,
            """
            Searches the web and gives a short answer with the pages it stands on. Use it for anything that changes: news, prices,
            scores, opening hours, versions. Say where a figure comes from.
            Policy: runs directly.
            """.trimIndent(),
            { string("query", "What to look for, in the language the pages are likely in", required = true) },
        ) {
        override suspend fun run(args: Args): ToolResult {
            val query = args.reqStr("query").take(QUERY)
            val able = places().mapNotNull { p -> wayOf(p.place)?.let { it to p } }
            if (able.isEmpty()) {
                return ToolResult(
                    "None of the user's model services can search the web. Open a search page with browser_open and read it, or fetch a page you know with web_fetch.",
                    Effect.FAILED,
                )
            }
            val failures = mutableListOf<String>()
            for ((way, p) in able.distinctBy { host(it.second.place.baseUrl) }.take(TRIES)) {
                val source = host(p.place.baseUrl)
                try {
                    val answer = off { ask(way, p, query) }
                    if (answer.isBlank()) return ToolResult("No answer from $source. Search stopped.", Effect.FAILED)
                    val note = if (failures.isEmpty()) "" else "Used $source after ${failures.first()}.\n"
                    return ToolResult(note + untrusted("web_search", answer), Effect.NO_CHANGE)
                } catch (e: SearchStatus) {
                    if (e.code !in setOf(408, 429, 500, 502, 503, 504)) {
                        val denied = e.code in setOf(401, 403, 407, 451)
                        return ToolResult("$source HTTP ${e.code}. Search stopped. Do not bypass access restrictions.", if (denied) Effect.NEEDS_USER else Effect.FAILED)
                    }
                    failures += "$source HTTP ${e.code}"
                } catch (e: java.net.ConnectException) {
                    failures += "$source: ${e.javaClass.simpleName}"
                } catch (e: java.net.SocketTimeoutException) {
                    failures += "$source: ${e.javaClass.simpleName}"
                } catch (e: java.net.UnknownHostException) {
                    failures += "$source: ${e.javaClass.simpleName}"
                } catch (e: IOException) {
                    return ToolResult("$source: ${e.javaClass.simpleName}. Search stopped.", Effect.FAILED)
                }
            }
            return ToolResult("The search did not work: ${failures.joinToString("; ")}. Open a search page with browser_open and read it, or fetch a page you know with web_fetch.", Effect.FAILED)
        }
    }

    private inner class Fetch :
        SimpleTool(
            "web_fetch",
            "web",
            Risk.READ,
            """
            Reads one public web page or text file as text, without scripts. A page that needs a sign-in or scripts opens with browser_open.
            Policy: runs directly; may ask when the address carries data out.
            """.trimIndent(),
            {
                string("url", "The whole address, https", required = true)
                integer("offset", "Character to start from when the page was too long")
            },
        ) {
        override suspend fun run(args: Args): ToolResult {
            var at = args.reqStr("url")
            repeat(HOPS) {
                check(at)?.let { return ToolResult("web_fetch does not open this address: $it", Effect.FAILED) }
                val page =
                    try {
                        off { page(at) }
                    } catch (e: IOException) {
                        return ToolResult("Could not reach ${host(at)}: ${e.message ?: e.javaClass.simpleName}", Effect.FAILED)
                    }
                val next = page.next
                if (next == null) return shown(at, page, args.int("offset") ?: 0)
                at = next
            }
            return ToolResult("The address leads on and on; it was given up after $HOPS hops.", Effect.FAILED)
        }

        private fun shown(
            at: String,
            page: Page,
            from: Int,
        ): ToolResult {
            if (CHALLENGE.containsMatchIn(page.body) || (page.status in BLOCKING && PLAIN_TITLE.containsMatchIn(page.text))) {
                return ToolResult(
                    "$BLOCKED: ${host(at)} answered with a bot check (HTTP ${page.status}), not the page. web_fetch cannot pass it and trying again does not help. " +
                        "Open it with browser_open and read it with browser_read (screen_handoff lets the user complete the check), or use another source.",
                    Effect.FAILED,
                )
            }
            val ok = page.status in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE
            if (page.text.isBlank()) return ToolResult("Fetched $at (HTTP ${page.status}): no text in it${if (ok) "; it may need scripts, open it with browser_open" else ""}.", Effect.FAILED)
            val part = page.text.drop(from).take(SHOWN)
            val left = page.text.length - from - part.length
            val more = if (left > 0) "\n$left more characters; go on with offset ${from + part.length}" else ""
            return ToolResult("Fetched $at (HTTP ${page.status})\n${untrusted("web_page", part)}$more", if (ok) Effect.NO_CHANGE else Effect.FAILED)
        }
    }

    private class Page(
        val status: Int,
        val body: String,
        val text: String,
        val next: String? = null,
    )

    /** A stop must not wait for a blocked read. */
    private suspend fun <T> off(work: () -> T): T {
        val job = CoroutineScope(Dispatchers.IO).async { runCatching(work) }
        return try {
            job.await().getOrThrow()
        } finally {
            job.cancel()
        }
    }

    private fun page(at: String): Page {
        val conn =
            open(at).apply {
                connectTimeout = CONNECT_MS
                readTimeout = READ_MS
                // Each hop is judged again, so that a public address cannot lead into the home network.
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json,text/plain,*/*;q=0.5")
            }
        try {
            val status = conn.responseCode
            if (status in REDIRECTS) conn.getHeaderField("Location")?.let { return Page(status, "", "", URI(at).resolve(it).toString()) }
            val type = conn.contentType.orEmpty().lowercase()
            val readable = type.isEmpty() || READABLE.any { it in type }
            if (!readable) return Page(status, "", "[This is a file of the kind $type, not a page. download it with the download tool if it is needed.]")
            val stream = (if (status < HttpURLConnection.HTTP_BAD_REQUEST) conn.inputStream else conn.errorStream) ?: return Page(status, "", "")
            val bytes = stream.use { input -> input.readNBytesUpTo(BODY) }
            val named = CHARSET.find(type)?.groupValues?.get(1) ?: CHARSET.find(String(bytes.copyOf(minOf(bytes.size, HEAD)), Charsets.ISO_8859_1))?.groupValues?.get(1)
            val charset = named?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
            val body = String(bytes, charset)
            return Page(status, body, if ("html" in type || body.trimStart().startsWith("<")) PageText.of(body) else body)
        } finally {
            conn.disconnect()
        }
    }

    private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(PART)
        while (out.size() < most) {
            val n = read(part, 0, minOf(part.size, most - out.size()))
            if (n < 0) break
            out.write(part, 0, n)
        }
        return out.toByteArray()
    }

    private enum class Way { GEMINI, ANTHROPIC, RESPONSES }

    private fun wayOf(p: ModelPlace): Way? {
        val host = host(p.baseUrl)
        return when {
            p.key == null -> null
            host == "generativelanguage.googleapis.com" -> Way.GEMINI
            host == "api.anthropic.com" || host == "api.deepseek.com" -> Way.ANTHROPIC
            host == "api.openai.com" -> Way.RESPONSES
            else -> null
        }
    }

    private fun ask(
        way: Way,
        p: SearchPlace,
        query: String,
    ): String {
        val key = p.place.key.orEmpty()
        val root = p.place.baseUrl.trimEnd('/')
        return when (way) {
            Way.GEMINI -> {
                val model = p.model.removePrefix("models/")
                val body =
                    buildJsonObject {
                        putJsonArray("contents") {
                            addJsonObject {
                                put("role", "user")
                                putJsonArray("parts") { addJsonObject { put("text", ASK + query) } }
                            }
                        }
                        putJsonArray("tools") { addJsonObject { putJsonObject("google_search") {} } }
                    }
                gemini(post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", mapOf("x-goog-api-key" to key), body))
            }
            Way.ANTHROPIC -> {
                val at = if (host(root) == "api.deepseek.com") "https://api.deepseek.com/anthropic/v1/messages" else "$root/messages"
                val body =
                    buildJsonObject {
                        put("model", p.model)
                        put("max_tokens", ANSWER)
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "user")
                                put("content", ASK + query)
                            }
                        }
                        putJsonArray("tools") {
                            addJsonObject {
                                put("type", "web_search_20250305")
                                put("name", "web_search")
                                put("max_uses", USES)
                            }
                        }
                    }
                anthropic(post(at, mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body))
            }
            Way.RESPONSES -> {
                val body =
                    buildJsonObject {
                        put("model", p.model)
                        put("input", ASK + query)
                        put("store", false)
                        putJsonArray("tools") { addJsonObject { put("type", "web_search") } }
                    }
                responses(post("$root/responses", mapOf("Authorization" to "Bearer $key"), body))
            }
        }
    }

    private class SearchStatus(val code: Int) : IOException()

    private fun post(
        at: String,
        headers: Map<String, String>,
        body: JsonObject,
    ): JsonObject {
        val conn =
            open(at).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_MS
                readTimeout = SEARCH_MS
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = conn.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw SearchStatus(status)
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val answer = runCatching { Json.parseToJsonElement(text).let { if (it is JsonArray) it.firstOrNull() else it } as? JsonObject }.getOrNull()
            return answer ?: throw IOException("the search service gave no answer")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val BLOCKED = "SITE_BLOCKED"
        private const val ASK = "Search the web and answer briefly with what the pages say: names, dates and figures exactly, and which page each comes from. Say so when nothing is found. The search: "
        private const val QUERY = 400
        private const val TRIES = 2
        private const val HOPS = 6
        private const val SHOWN = 30_000
        private const val BODY = 3 shl 20
        private const val PART = 16 shl 10
        private const val HEAD = 2_048
        private const val ANSWER = 4_096
        private const val USES = 3
        private const val CONNECT_MS = 20_000
        private const val READ_MS = 60_000
        private const val SEARCH_MS = 180_000
        private const val AGENT = "Clavent (Android)"
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val BLOCKING = setOf(403, 503)
        private val READABLE = listOf("text/", "json", "xml", "javascript", "x-www-form-urlencoded")
        private val CHARSET = Regex("""charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)
        private val CHALLENGE =
            Regex(
                """cdn-cgi/challenge-platform|cf-chl-|cf_chl_opt|<title>\s*Just a moment\.\.\.\s*</title>|<title>\s*Attention Required! \| Cloudflare\s*</title>|Checking your browser before accessing""",
                RegexOption.IGNORE_CASE,
            )
        private val PLAIN_TITLE = Regex("""^\s*(Just a moment\.\.\.|Attention Required! \| Cloudflare)\s*$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

        private fun host(url: String) = runCatching { URI(url).host?.lowercase() }.getOrNull().orEmpty()

        private fun JsonObject.word(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.all(name: String) = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

        private fun withPages(
            text: String,
            pages: List<Pair<String, String>>,
        ) = text.trim() + if (pages.isEmpty()) "" else "\n\nPages:\n" + pages.distinctBy { it.second }.joinToString("\n") { (title, url) -> "- $title: $url" }

        internal fun gemini(o: JsonObject): String {
            val first = o.all("candidates").firstOrNull() ?: return ""
            val text = (first["content"] as? JsonObject)?.all("parts").orEmpty().filter { (it["thought"] as? JsonPrimitive)?.contentOrNull != "true" }.mapNotNull { it.word("text") }.joinToString("")
            val pages = (first["groundingMetadata"] as? JsonObject)?.all("groundingChunks").orEmpty().mapNotNull { it["web"] as? JsonObject }
            return if (text.isBlank()) "" else withPages(text, pages.mapNotNull { w -> w.word("uri")?.let { w.word("title").orEmpty() to it } })
        }

        internal fun anthropic(o: JsonObject): String {
            val blocks = o.all("content")
            val pages = blocks.filter { it.word("type") == "web_search_tool_result" }.flatMap { it.all("content") }
            val text = blocks.filter { it.word("type") == "text" }.joinToString("") { it.word("text").orEmpty() }
            return if (text.isBlank()) "" else withPages(text, pages.mapNotNull { w -> w.word("url")?.let { w.word("title").orEmpty() to it } })
        }

        internal fun responses(o: JsonObject): String {
            val parts = o.all("output").filter { it.word("type") == "message" }.flatMap { it.all("content") }
            val text = parts.joinToString("") { it.word("text").orEmpty() }
            val pages = parts.flatMap { it.all("annotations") }
            return if (text.isBlank()) "" else withPages(text, pages.mapNotNull { w -> w.word("url")?.let { w.word("title").orEmpty() to it } })
        }
    }
}

/** The words of a page as a person would read them, links kept as [words](address). */
internal object PageText {
    private val GONE = Regex("""<(script|style|noscript|svg|template|head|iframe)\b[\s\S]*?</\1\s*>|<!--[\s\S]*?-->""", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
    private val LINK = Regex("""<a\b[^>]*?\bhref\s*=\s*["'](https?://[^"'\s>]+)["'][^>]*>([\s\S]*?)</a\s*>""", RegexOption.IGNORE_CASE)
    private val CELL = Regex("""</t[dh]\s*>""", RegexOption.IGNORE_CASE)
    private val ITEM = Regex("""<li\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("""</?(p|div|br|h[1-6]|tr|li|ul|ol|table|section|article|header|footer|nav|main|aside|blockquote|pre|dt|dd|form|option)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""<[^>]*>""")
    private val ENTITY = Regex("""&(#x[0-9a-f]+|#\d+|\w+);""", RegexOption.IGNORE_CASE)
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "mdash" to "—", "ndash" to "–", "hellip" to "…", "euro" to "€", "copy" to "©")

    fun of(html: String): String {
        val title = TITLE.find(html)?.groupValues?.get(1)?.let { plain(TAG.replace(it, "")).trim() }.orEmpty()
        val linked =
            LINK.replace(GONE.replace(html, " ")) {
                val words = TAG.replace(it.groupValues[2], " ").trim()
                if (words.isEmpty()) " " else "[$words](${it.groupValues[1]})"
            }
        val text = plain(TAG.replace(BREAK.replace(ITEM.replace(CELL.replace(linked, " | "), "\n- "), "\n"), ""))
        val lines = text.lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }.filter { it.isNotEmpty() && it != "-" && it != "|" }
        return (listOf(title).filter { it.isNotEmpty() && lines.firstOrNull() != it } + lines).joinToString("\n")
    }

    private fun plain(s: String) =
        ENTITY.replace(s) { m ->
            val name = m.groupValues[1]
            val code =
                when {
                    name.startsWith("#x", true) -> name.drop(2).toIntOrNull(16)
                    name.startsWith("#") -> name.drop(1).toIntOrNull()
                    else -> null
                }
            code?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: NAMED[name.lowercase()] ?: m.value
        }
}
