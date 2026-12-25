package dev.clavent.siteapi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.util.Locale

enum class CandidateKind { NETWORK, EMBEDDED, TABLE }

/** One value a candidate's rows carry: its path inside the row, its type guess and a short sample. */
data class ObservedLeaf(
    val path: String,
    val type: FieldType,
    val sample: String,
)

/**
 * Something the page itself loads or embeds that looks like data (ADR-0102 §1): a JSON answer, JSON inside the
 * HTML, or a plain table. All three can become a recipe.
 */
class SiteCandidate(
    val kind: CandidateKind,
    /** The address seen on the page (network) or the page itself (embedded, table). */
    val url: String,
    val rowsPath: String,
    val rowCount: Int,
    val leaves: List<ObservedLeaf>,
    /** The parsed rows, kept in memory only for matching; never recorded. */
    val rows: List<JsonObject>,
    val savable: Boolean,
    val reason: String = "",
    val score: Int = 0,
    /** See [RecipeRequest.part]. */
    val part: String = "",
) {
    fun key(): String = "${kind.name}|$url|$part|$rowsPath"
}

/** JSON arrays of objects inside an answer: each is a candidate with its row path. */
object SiteCandidates {
    private const val MAX_DEPTH = 4
    private const val MAX_ARRAYS = 6
    private const val MAX_GROUPS = 200
    private const val MAX_INDEXED = 2
    private const val LEAF_DEPTH = 3
    private const val SAMPLE_CHARS = 40
    private const val SAMPLE_ROWS = 5

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

    fun fromNetworkJson(
        url: String,
        body: String,
    ): List<SiteCandidate> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        return arraysOf(root, url, CandidateKind.NETWORK)
    }

    /** Every object-array reachable from [root], the root array and the arrays inside its rows (`a[*].b`) included. */
    fun arraysOf(
        root: JsonElement,
        url: String,
        kind: CandidateKind,
        part: String = "",
    ): List<SiteCandidate> {
        val found = mutableListOf<Pair<String, List<JsonObject>>>()
        collect(root, "", 0, found)
        return found
            .groupBy({ it.first }, { it.second })
            .map { (path, groups) -> path to groups.flatten() }
            .filter { (path, _) -> SitePath.parseRows(path) != null }
            .sortedByDescending { it.second.size }
            .take(MAX_ARRAYS)
            .map { (path, rows) ->
                SiteCandidate(
                    kind = kind,
                    url = url,
                    rowsPath = path,
                    rowCount = rows.size,
                    leaves = leavesOf(rows),
                    rows = rows,
                    savable = true,
                    part = part,
                )
            }
    }

    private fun collect(
        node: JsonElement,
        path: String,
        depth: Int,
        out: MutableList<Pair<String, List<JsonObject>>>,
    ) {
        if (depth > MAX_DEPTH) return
        when (node) {
            is JsonArray -> {
                val objects = node.filterIsInstance<JsonObject>()
                if (objects.isNotEmpty() && objects.size == node.size) {
                    out += path to objects
                    objects.take(MAX_GROUPS).forEach { group ->
                        for ((key, child) in group) if (child is JsonArray) collect(child, "$path[*].$key", depth + 1, out)
                    }
                }
            }
            is JsonObject ->
                for ((key, child) in node) {
                    if (child is JsonArray || child is JsonObject) {
                        collect(child, if (path.isEmpty()) key else "$path.$key", depth + 1, out)
                    }
                }
            else -> Unit
        }
    }

    /** Leaves of the first rows (up to [SAMPLE_ROWS]): each path once, typed by its first non-null value. */
    fun leavesOf(rows: List<JsonObject>): List<ObservedLeaf> {
        val seen = LinkedHashMap<String, ObservedLeaf>()
        for (row in rows.take(SAMPLE_ROWS)) flatten(row, "", 0) { path, primitive ->
            seen.getOrPut(path) {
                ObservedLeaf(path, SitePath.inferType(primitive), primitive.content.take(SAMPLE_CHARS))
            }
        }
        return seen.values.toList()
    }

    private fun flatten(
        obj: JsonObject,
        prefix: String,
        depth: Int,
        visit: (String, JsonPrimitive) -> Unit,
    ) {
        for ((key, value) in obj) {
            val path = if (prefix.isEmpty()) key else "$prefix.$key"
            when (value) {
                is JsonPrimitive -> if (value !is JsonNull) visit(path, value)
                is JsonObject -> if (depth < LEAF_DEPTH) flatten(value, path, depth + 1, visit)
                // Home and away often sit in a two-element list: its first elements are fields of the row as well.
                is JsonArray ->
                    if (depth < LEAF_DEPTH) {
                        value.take(MAX_INDEXED).forEachIndexed { i, el -> (el as? JsonObject)?.let { flatten(it, "$path[$i]", depth + 1, visit) } }
                    }
            }
        }
    }
}

/** Data embedded in the page HTML: `<script>` JSON (`__NEXT_DATA__`, JSON-LD and similar). */
object SiteEmbedded {
    private const val MAX_SCRIPT_CHARS = 512 * 1024
    private val SCRIPT = Regex("<script\\b([^>]*)>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
    private val ATTRIBUTE = Regex("([a-zA-Z-]+)\\s*=\\s*[\"']([^\"']*)[\"']")
    private val PLAIN_ID = Regex("[A-Za-z0-9_\\-]{1,60}")
    private val json = Json { ignoreUnknownKeys = true }

    fun candidates(
        pageUrl: String,
        html: String,
    ): List<SiteCandidate> = scripts(html).flatMap { (part, root) -> SiteCandidates.arraysOf(root, pageUrl, CandidateKind.EMBEDDED, part) }

    /** The JSON scripts of a page by their part name: the script's id, or its number among the JSON scripts. */
    fun scripts(html: String): List<Pair<String, JsonElement>> {
        var number = 0
        return SCRIPT.findAll(html).mapNotNull { match ->
            val body = match.groupValues[2].trim()
            if (body.length > MAX_SCRIPT_CHARS || !(body.startsWith("{") || body.startsWith("["))) return@mapNotNull null
            val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return@mapNotNull null
            number++
            val id = attributes(match.groupValues[1])["id"]?.takeIf { PLAIN_ID.matches(it) }
            "script:${id ?: number}" to root
        }.toList()
    }

    private fun attributes(attrs: String): Map<String, String> = ATTRIBUTE.findAll(attrs).associate { it.groupValues[1].lowercase(Locale.ROOT) to it.groupValues[2] }
}

/** Plain HTML tables: the header cells become the field names, every other row one object (ADR-0102 §2). */
object SiteTables {
    data class Table(
        val headers: List<String>,
        val rows: List<JsonObject>,
    ) {
        val rowCount: Int get() = rows.size
    }

    private const val MAX_ROWS = 1_000
    private const val MAX_TABLES = 20
    private const val MIN_COLUMNS = 2

    private val TABLE = Regex("<table\\b[^>]*>([\\s\\S]*?)</table>", RegexOption.IGNORE_CASE)
    private val ROW = Regex("<tr\\b[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE)
    private val CELL = Regex("<(th|td)\\b[^>]*>([\\s\\S]*?)</\\1>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]+>")

    fun parse(html: String): List<Table> =
        TABLE.findAll(html).map { table ->
            val rows = ROW.findAll(table.groupValues[1]).map { it.groupValues[1] }.toList()
            val headers = rows.firstOrNull()?.let { cells(it) }.orEmpty()
            val keys = keysOf(headers)
            val data =
                rows.drop(1).take(MAX_ROWS)
                    .filter { row -> CELL.findAll(row).any { it.groupValues[1].equals("td", true) } }
                    .map { row -> JsonObject(keys.zip(cells(row)).associate { (key, cell) -> key to JsonPrimitive(cell) }) }
            Table(headers, data)
        }.take(MAX_TABLES).toList()

    /** The tables worth offering, by their part name. */
    fun candidates(
        pageUrl: String,
        html: String,
    ): List<SiteCandidate> =
        parse(html).mapIndexedNotNull { i, table ->
            if (table.headers.size < MIN_COLUMNS || table.rows.isEmpty()) return@mapIndexedNotNull null
            SiteCandidate(
                CandidateKind.TABLE,
                pageUrl,
                rowsPath = "",
                rowCount = table.rowCount,
                leaves = SiteCandidates.leavesOf(table.rows),
                rows = table.rows,
                savable = true,
                part = "table:${i + 1}",
            )
        }

    /** Header words as plain keys; an empty or repeated header takes its column number. */
    private fun keysOf(headers: List<String>): List<String> {
        val used = mutableSetOf<String>()
        return headers.mapIndexed { i, header ->
            val plain = SiteRanking.fold(header).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(KEY_CHARS)
            val key = if (plain.isEmpty() || plain in used) "column_${i + 1}" else plain
            key.also { used += it }
        }
    }

    private const val KEY_CHARS = 40

    private fun cells(row: String): List<String> = CELL.findAll(row).map { decode(TAG.replace(it.groupValues[2], "")).trim() }.toList()

    private fun decode(text: String): String = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
}

/** Ranking of what a find listed: the wanted words in the address, the field names and the sample values. */
object SiteRanking {
    const val MAX_LISTED = 5
    private const val MIN_TOKEN = 3
    private const val URL_HIT = 4
    private const val FIELD_HIT = 2
    private const val VALUE_HIT = 1
    private const val MANY_ROWS = 2

    /** Lower case with Turkish letters folded to ASCII, so `Fikstür` and `fikstur` meet. */
    fun fold(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace('ı', 'i').replace('ğ', 'g').replace('ü', 'u').replace('ş', 's').replace('ö', 'o').replace('ç', 'c')

    fun tokens(text: String): Set<String> = fold(text).split(Regex("[^a-z0-9]+")).filter { it.length >= MIN_TOKEN }.toSet()

    fun rank(
        candidates: List<SiteCandidate>,
        wanted: String,
    ): List<SiteCandidate> {
        val words = tokens(wanted)
        return candidates
            .distinctBy { it.key() }
            .map { c -> c to score(c, words) }
            .sortedWith(compareByDescending<Pair<SiteCandidate, Int>> { it.second }.thenByDescending { it.first.rowCount }.thenBy { it.first.url })
            .take(MAX_LISTED)
            .map { (c, s) -> SiteCandidate(c.kind, c.url, c.rowsPath, c.rowCount, c.leaves, c.rows, c.savable, c.reason, s, c.part) }
    }

    private fun score(
        c: SiteCandidate,
        words: Set<String>,
    ): Int {
        if (words.isEmpty()) return if (c.rowCount >= MANY_ROWS) 1 else 0
        val url = fold(c.url)
        val fields = c.leaves.map { fold(it.path) }
        val values = c.rows.take(SiteRanking.VALUE_SAMPLE).flatMap { row -> row.values.mapNotNull { (it as? JsonPrimitive)?.content } }.map { fold(it) }
        var score = 0
        for (word in words) {
            if (url.contains(word)) score += URL_HIT
            if (fields.any { it.contains(word) }) score += FIELD_HIT
            if (values.any { it.contains(word) }) score += VALUE_HIT
        }
        if (c.rowCount >= MANY_ROWS) score += 1
        return score
    }

    private const val VALUE_SAMPLE = 10
}

/** Which of the addresses a page asked for are worth reading: its data first, never its scripts, pictures or visitor counters. */
object SiteAddresses {
    const val MAX_READ = 8
    private const val SAME_HOST = 3
    private const val SAME_SITE = 2
    private const val OLD_HOST = 3
    private const val WORD_HIT = 3
    private const val DATA_HIT = 1
    private const val SECOND_LEVEL = 3
    private val FILES = Regex("\\.(js|mjs|css|png|jpe?g|gif|svg|webp|avif|ico|woff2?|ttf|mp4|webm|mp3|map|wasm)$")
    private val DATA_WORDS = Regex("json|api|ajax|data|query|feed")
    private val COUNTERS =
        Regex(
            "(^|\\.)(google-analytics|googletagmanager|googlesyndication|doubleclick|google|gstatic|facebook|hotjar|clarity|sentry|criteo|" +
                "taboola|outbrain|adnxs|segment|mixpanel|amplitude|newrelic|nr-data|gemius|scorecardresearch|chartbeat|onesignal|cookielaw|onetrust)\\.",
        )

    fun pick(
        urls: List<String>,
        pageUrl: String,
        wanted: String,
        oldHost: String = "",
    ): List<String> {
        val page = hostOf(pageUrl)
        val words = SiteRanking.tokens(wanted)
        return urls.distinct()
            .filter { it != pageUrl && SiteBoundary.checkRequestUrl(it) == null }
            .filter { url -> !COUNTERS.containsMatchIn(hostOf(url)) && !FILES.containsMatchIn(pathOf(url)) }
            .sortedByDescending { score(it, page, words, oldHost) }
            .take(MAX_READ)
    }

    private fun score(
        url: String,
        page: String,
        words: Set<String>,
        oldHost: String,
    ): Int {
        val host = hostOf(url)
        val text = SiteRanking.fold(url)
        val near =
            if (host == page) {
                SAME_HOST
            } else if (siteOf(host) == siteOf(page)) {
                SAME_SITE
            } else {
                0
            }
        val old = if (oldHost.isNotEmpty() && host == oldHost) OLD_HOST else 0
        val data = if (DATA_WORDS.containsMatchIn(text)) DATA_HIT else 0
        return near + old + data + words.count { text.contains(it) } * WORD_HIT
    }

    /** `api.example.com.tr` and `www.example.com.tr` are one site. Used for the order only, never to allow anything. */
    private fun siteOf(host: String): String {
        val parts = host.split('.')
        val short = parts.size >= SECOND_LEVEL && parts[parts.size - 2].length <= SECOND_LEVEL
        return parts.takeLast(if (short) SECOND_LEVEL else 2).joinToString(".")
    }

    private fun hostOf(url: String): String = runCatching { URI(url).host.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")

    private fun pathOf(url: String): String = runCatching { URI(url).rawPath.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
}
