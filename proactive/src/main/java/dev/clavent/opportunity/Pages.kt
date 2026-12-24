package dev.clavent.opportunity

import dev.clavent.assistant.SuggestionRules

/** The pages one look really opened, written down by the phone. It lives in memory only: after a restart there is no proof. */
class Pages {
    private var run: String? = null
    private val open = mutableMapOf<String, String>()
    private val texts = LinkedHashMap<String, String>()
    private var spent = 0L

    @Synchronized
    fun begin(id: String) {
        run = id
        open.clear()
        texts.clear()
        spent = 0
    }

    /** The engine starts one of its own tools; the name is kept until its result comes. */
    @Synchronized
    fun asked(
        id: String,
        call: String,
        tool: String,
    ) {
        if (id == run) open[call] = tool
    }

    /** Only a page that was opened counts; a line in a list of search results is not a source. */
    @Synchronized
    fun answered(
        id: String,
        call: String,
        text: String,
        ok: Boolean,
    ) {
        val tool = open.remove(call) ?: return
        if (id != run || !ok || tool != FETCH) return
        val head = HEAD.find(text) ?: return
        if (head.groupValues[2].toInt() !in OK || texts.size >= MOST) return
        texts[address(head.groupValues[1])] = plain(text.substring(head.range.last + 1).take(LONG))
    }

    @Synchronized
    fun cost(
        id: String,
        tokens: Long,
    ) {
        if (id == run) spent = tokens
    }

    @Synchronized
    fun tokens(id: String): Long = if (id == run) spent else 0

    @Synchronized
    fun count(id: String): Int = if (id == run) texts.size else 0

    /** [quote] stands on the page at [url], and this look opened that page. */
    @Synchronized
    fun proves(
        id: String,
        url: String,
        quote: String,
    ): Boolean {
        val key = plain(quote)
        return id == run && key.length >= LEAST && texts[address(url)]?.contains(key) == true
    }

    @Synchronized
    fun opened(
        id: String,
        url: String,
    ): Boolean = id == run && address(url) in texts

    companion object {
        const val FETCH = "web_fetch"

        /** Letters a quote needs, so that a single word proves nothing. */
        const val LEAST = 15
        private const val MOST = 80
        private const val LONG = 200_000
        private val OK = 200..299
        private val HEAD = Regex("^Fetched (\\S+) \\(HTTP (\\d{3})\\)")
        private val MARKS = Regex("[*_`#>\\[\\]\\\\|]")
        private val QUOTES = Regex("[\"'“”‘’«»]")
        private val SPACE = Regex("\\s+")

        fun plain(text: String): String =
            SuggestionRules.fold(text).replace(MARKS, "").replace(QUOTES, "").replace(SPACE, " ").trim()

        /** One page has one name: no scheme, no www, no last slash, no fragment and no campaign tags. */
        fun address(url: String): String {
            val bare = url.trim().substringBefore('#').substringAfter("://").removePrefix("www.")
            val path = bare.substringBefore('?')
            val query = bare.substringAfter('?', "").split('&').filter { it.isNotEmpty() && !it.startsWith("utm_") && !it.startsWith("fbclid") }
            val host = path.substringBefore('/').lowercase()
            val rest = path.substringAfter('/', "").trimEnd('/')
            return host + (if (rest.isEmpty()) "" else "/$rest") + if (query.isEmpty()) "" else "?" + query.joinToString("&")
        }

        fun host(url: String): String = address(url).substringBefore('/').substringBefore('?')
    }
}
