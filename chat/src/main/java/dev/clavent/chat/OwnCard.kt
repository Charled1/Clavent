package dev.clavent.chat

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One piece of a card the agent put together; which fields count depends on [kind]. */
@Serializable
data class CardPart(
    val kind: String,
    val text: String = "",
    val label: String = "",
    val value: String = "",
    val from: String = "",
    val to: String = "",
    val tone: String = "",
    val items: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val percent: Int = 0,
    val url: String = "",
    val action: String = "",
    val area: String = "",
) {
    internal fun words(): List<String> = listOf(text, label, value, from, to) + items + rows.flatten()

    internal fun map(change: (String) -> String) =
        copy(
            text = change(text),
            label = change(label),
            value = change(value),
            from = change(from),
            to = change(to),
            items = items.map(change),
            rows = rows.map { it.map(change) },
        )
}

/**
 * A card the agent puts together for one question (ADR-0153). It is words only: what a button does and is called belongs to
 * the app, and a tap says something in the chat that goes the same way as a typed message.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class OwnCard(
    @EncodeDefault val version: Int = VERSION,
    /** The card in one sentence, for where it cannot be drawn. */
    val plain: String = "",
    val parts: List<CardPart> = emptyList(),
) {
    val title: String get() = parts.firstOrNull { it.kind == "title" }?.text ?: plain
    val button: CardPart? get() = parts.firstOrNull { it.kind == "button" }

    fun line(): String = MARK + json.encodeToString(this)

    /** What is wrong with the card, said so that the agent can mend it; null when it can be drawn. */
    fun problem(): String? =
        when {
            version != VERSION -> "version is $VERSION"
            plain.isBlank() || plain.length > LONG -> "plain is one sentence of at most $LONG characters"
            parts.size !in 1..MOST_PARTS -> "a card has 1 to $MOST_PARTS parts"
            parts.count { it.kind == "title" } != 1 || parts.first().kind != "title" -> "the first part, and only that, is the title"
            parts.count { it.kind == "button" } > 1 -> "a card has one button at most"
            parts.count { it.kind == "choice" } > 1 -> "a card asks one choice at most"
            parts.count { it.kind == "input" } > MOST_INPUTS -> "a card has $MOST_INPUTS inputs at most"
            else -> parts.firstNotNullOfOrNull(::problemOf) ?: asked() ?: if (line().length > MOST_CHARS) "the card is too long; at most $MOST_CHARS characters" else null
        }

    private fun asked(): String? {
        val asks = parts.any { it.kind in ASKS }
        return when {
            asks && button?.action != "answer" -> "a choice or an input needs a button with action answer"
            !asks && button?.action == "answer" -> "the action answer needs a choice or an input"
            else -> null
        }
    }

    private fun problemOf(p: CardPart): String? {
        fun short(vararg fields: Pair<String, String>) = fields.firstOrNull { (_, v) -> v.isBlank() || v.length > SHORT }?.let { "${p.kind} needs ${it.first} of at most $SHORT characters" }
        if (p.words().any { w -> w.any(::hidden) }) return "${p.kind} holds characters that cannot be seen"
        return when (p.kind) {
            "title" -> short("text" to p.text)
            "text", "preview" -> "${p.kind} needs text of at most $LONG characters".takeIf { p.text.isBlank() || p.text.length > LONG }
            "status" -> short("text" to p.text) ?: "tone is one of ${TONES.joinToString()}".takeIf { p.tone !in TONES }
            "info", "number" -> short("label" to p.label, "value" to p.value)
            "change" -> short("label" to p.label, "from" to p.from, "to" to p.to)
            "list" -> many("items", p.items, 1)
            "choice" -> short("label" to p.label) ?: many("items", p.items, 2) ?: "the items differ".takeIf { p.items.toSet().size != p.items.size }
            "table" -> tableProblem(p)
            "progress" -> short("label" to p.label) ?: "percent is 0 to 100".takeIf { p.percent !in 0..WHOLE }
            "input" -> short("label" to p.label) ?: "never ask for a password, a code or a key on a card; the app asks for those itself".takeIf { SECRET.containsMatchIn(p.label) }
            "source" -> short("label" to p.label) ?: "url is an https address".takeIf { siteOf(p.url) == null }
            "button" -> buttonProblem(p)
            else -> "kind is one of ${KINDS.joinToString()}"
        }
    }

    private fun buttonProblem(p: CardPart) =
        when {
            p.action !in ACTIONS -> "action is one of ${ACTIONS.joinToString()}"
            p.action == "open" && p.area.isBlank() -> "open needs an area"
            else -> null
        }

    private fun many(
        name: String,
        items: List<String>,
        least: Int,
    ) = "$name are $least to $MOST_ROWS, each at most $SHORT characters".takeIf { items.size !in least..MOST_ROWS || items.any { it.isBlank() || it.length > SHORT } }

    private fun tableProblem(p: CardPart): String? {
        val wide = p.items.size
        return when {
            wide !in 2..MOST_COLUMNS -> "table needs 2 to $MOST_COLUMNS items as its column names"
            p.items.drop(1).any { it.isBlank() } -> "only the first column may go without a name"
            p.rows.size !in 1..MOST_ROWS || p.rows.any { it.size != wide } -> "table needs 1 to $MOST_ROWS rows of $wide cells"
            (p.items + p.rows.flatten()).any { it.length > CELL } || p.rows.any { it.first().isBlank() } -> "a cell has at most $CELL characters and a row begins with its name"
            else -> null
        }
    }

    companion object {
        const val TOOL = "card_show"
        const val VERSION = 1
        const val MOST_CHARS = 8_192
        const val MOST_PARTS = 16
        const val MOST_ROWS = 6
        private const val MOST_COLUMNS = 3
        private const val MOST_INPUTS = 2
        private const val SHORT = 80
        private const val CELL = 40
        private const val LONG = 600
        private const val WHOLE = 100
        private const val MARK = "OWN_CARD "
        val TONES = listOf("good", "warn", "bad", "plain")
        val ACTIONS = listOf("answer", "yes", "open")
        val KINDS = listOf("title", "text", "status", "info", "number", "change", "list", "table", "preview", "progress", "choice", "input", "source", "button")
        private val ASKS = setOf("choice", "input")
        private val SECRET =
            Regex(
                """parola|şifre|sifre|password|passwort|\bpin\b|\bcvv?c?\b|kart numaras|card number|anahtar|api.?key|secret|token|\botp\b|doğrulama kod|onay kodu|verification code""",
                RegexOption.IGNORE_CASE,
            )
        private val json = Json { ignoreUnknownKeys = true }

        /** Turns text round or hides in it, so that a card would read otherwise than it is. */
        private fun hidden(c: Char): Boolean = (c.isISOControl() && c != '\n') || Character.getType(c) == Character.FORMAT.toInt() && c != '\u200D'

        /** The site a source leads to; null for an address that is not plain https. */
        fun siteOf(url: String): String? =
            runCatching { java.net.URI(url) }.getOrNull()
                ?.takeIf { it.scheme.equals("https", true) && it.userInfo == null && !it.host.isNullOrBlank() }?.host?.removePrefix("www.")

        /** The card in a finished step of this tool; a page's words and a broken card draw none, one of another version is its sentence. */
        fun read(
            tool: String,
            result: String?,
        ): OwnCard? {
            if (tool.substringAfterLast("__") != TOOL || result?.startsWith(MARK) != true) return null
            return runCatching { json.decodeFromString<OwnCard>(result.substringAfter(MARK).substringBefore('\n')) }.getOrNull()?.let { c ->
                when {
                    c.version != VERSION -> OwnCard(plain = c.plain.take(LONG), parts = listOf(CardPart("text", c.plain.take(LONG)))).takeIf { c.plain.isNotBlank() }
                    else -> c.takeIf { it.problem() == null }
                }
            }
        }

        /** The step as the chat keeps it: a card whole, its words passed through [redact] one by one; null for any other step. */
        fun kept(
            tool: String,
            result: String,
            redact: (String) -> String,
        ): String? = read(tool, result)?.let { c -> c.copy(plain = redact(c.plain), parts = c.parts.map { it.map(redact) }).line() + "\n" + result.substringAfter('\n', "") }
    }
}

/** A result as a chat row holds it. */
fun rowResult(
    tool: String,
    result: String,
): String =
    OwnCard.kept(tool, result, dev.clavent.diag.ContentRedaction::text)
        ?: dev.clavent.mcp.clipToolResult(dev.clavent.diag.ContentRedaction.text(result), TOOL_RESULT_LIMIT)

private const val TOOL_RESULT_LIMIT = 4000
