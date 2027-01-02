package dev.clavent.engine

import dev.clavent.mcp.Effect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId

/**
 * One of the small books the agent writes and the app shows (`<name>.json`). The app owns `<name>-control.json`, with the
 * switch and what the user deleted, so each file has one writer.
 */
internal class WorkBook(
    private val dir: File,
    private val name: String,
) {
    private val file = File(dir, "$name.json")

    private fun read(f: File) = runCatching { Json.parseToJsonElement(f.readText()) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    private fun entries(control: JsonObject): List<JsonObject>? {
        if ((control["enabled"] as? JsonPrimitive)?.booleanOrNull == false) return null
        val gone = control.words("forgotten").toSet()
        val cleared = control.num("clearedAt")
        return (read(file)[name] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { it.word("id").isNotEmpty() && it.num("lastAt") > cleared && it.word("id") !in gone }
    }

    /** Empty when the user switched the book off. */
    @Synchronized
    fun all(): List<JsonObject> = entries(read(File(dir, "$name-control.json"))).orEmpty()

    @Synchronized
    fun update(change: (List<JsonObject>) -> List<JsonObject>) {
        val control = read(File(dir, "$name-control.json"))
        val now = entries(control) ?: return
        val gone = control.words("forgotten").toSet()
        val next = change(now).filter { it.word("id") !in gone }
        if (next == now) return
        dir.mkdirs()
        val fresh = File(dir, ".$name.new")
        val text =
            buildJsonObject {
                put("v", 1)
                put(name, JsonArray(next))
            }
        fresh.writeText(text.toString())
        Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

internal fun JsonObject.word(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun JsonObject.num(name: String) = (get(name) as? JsonPrimitive)?.longOrNull ?: 0

internal fun JsonObject.words(name: String) = (get(name) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

internal fun List<JsonElement>.toArray() = JsonArray(this)

/** What a request is about, and how alike two are, without keeping the user's words. */
internal object Topics {
    private const val LIMIT = 40
    private const val STEM = 5
    private const val MARK = 8
    private const val ALIKE = 0.6
    private val UNTRUSTED = Regex("""<untrusted\b[\s\S]*?(?:</untrusted>|$)""", RegexOption.IGNORE_CASE)
    private val RECORD = Regex("""<record>[\s\S]*?</record>""")
    private val APART = Regex("""[^\p{L}\d]+""")
    private val NUMBER = Regex("""\d+""")
    private val STOP =
        (
            "the and for with that this from into what when where which please can you your its are was does how " +
                "bir bana beni benim icin ile olan olarak gibi kadar daha sonra simdi lutfen nedir nasil hangi var yok"
        ).split(' ').toSet()

    fun fold(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("""\p{M}"""), "").replace('ı', 'i')

    /** Five letters carry a Turkish word past its endings. */
    fun stems(text: String): List<String> = fold(text).split(APART).filter { it.length > 2 && !NUMBER.matches(it) && it !in STOP }.map { it.take(STEM) }.distinct()

    fun request(text: String): String = text.replace(UNTRUSTED, "").replace(RECORD, "").lines().filterNot { it.trim().startsWith("[") && it.trim().endsWith("]") }.joinToString("\n").trim()

    fun of(text: String): List<String> = stems(request(text)).take(LIMIT).map { hash(it).take(MARK) }

    fun likeness(
        a: List<String>,
        b: List<String>,
    ): Double {
        val known = a.toSet()
        val shared = b.count { it in known }
        val ratio = shared.toDouble() / minOf(a.size, b.size).coerceAtLeast(1)
        return if (shared >= 2 && ratio >= ALIKE) ratio else 0.0
    }

    fun hash(vararg parts: String) = hash(parts.toList())

    fun hash(parts: List<String>): String = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("|").toByteArray()).joinToString("") { "%02x".format(it) }.take(12)

    private val ADDRESS = Regex("""https?://[^\s"'<>)]+""", RegexOption.IGNORE_CASE)
    private val MAIL = Regex("""[\w.+-]+@[\w-]+\.[\w.-]+""")
    private val PATH = Regex("""(?:/[^\s/"':,;]+){2,}""")
    private val LONG_NUMBER = Regex("""\d{4,}""")
    private val SECRET = Regex("""\d{5,}|https?:|<|[A-Za-z\d_-]{20,}""")

    /** Without addresses, names of files and long numbers: a book must not hold what a job was about. */
    fun mask(text: String): String =
        text
            .replace(ADDRESS) { host(it.value) ?: "…" }
            .replace(MAIL, "…")
            .replace(PATH) { "…" + (Regex("""\.[a-z\d]{1,5}$""", RegexOption.IGNORE_CASE).find(it.value)?.value ?: "") }
            .replace(LONG_NUMBER, "#")
            .replace(Regex("""\s+"""), " ").trim()

    fun cut(
        text: String,
        most: Int,
    ): String = if (text.length <= most) text else text.take(most - 1).replace(Regex("""\s+\S*$"""), "") + "…"

    /** The agent's own sentence, unless it could be someone else's: a secret, a link, or words only found in outside text. */
    fun own(
        text: String,
        outside: Set<String>,
        most: Int,
    ): String? {
        val line = text.replace(Regex("""\s+"""), " ").trim()
        val words = stems(line)
        return line.takeIf { words.size >= 2 && it.length <= most && !SECRET.containsMatchIn(it) && !words.all(outside::contains) }
    }

    fun host(text: String): String? = if (!text.startsWith("http", true)) null else runCatching { URI(text).host?.removePrefix("www.") }.getOrNull()
}

/** One finished call as evidence. At most one of [ok], [failed] and [refused] holds; none when the result is in doubt. */
internal class Attempt(
    val tool: String,
    val where: String,
    val read: Boolean,
    val ok: Boolean = false,
    val failed: Boolean = false,
    val refused: Boolean = false,
    /** What kind of lesson the failure is: command, tool, args or place; empty = none. */
    val kind: String = "",
    val error: String = "",
    val with: List<String> = emptyList(),
    val commands: List<String> = emptyList(),
    val outside: Set<String> = emptySet(),
) {
    fun sameAs(l: JsonObject) = tool == l.word("tool") && where == l.word("where")

    companion object {
        private const val ERROR = 160
        private const val OUTSIDE = 20_000
        private val UNTRUSTED = Regex("""<untrusted\b[\s\S]*?(?:</untrusted>|$)""", RegexOption.IGNORE_CASE)
        private val PASSING =
            Regex(
                """tim(?:e|ed)[ -]?out|too many requests|rate.?limit|HTTP (?:408|425|429|5\d\d)|offline|no internet|no connection|could not reach|temporar|try again|connection""",
                RegexOption.IGNORE_CASE,
            )

        /** One file, contact or page is missing: that says nothing about the tool. */
        private val ITEM = Regex("""NOT_FOUND|HTTP (?:404|410)|no such|does(?: not|n't) exist|\bno \w+(?: \w+)? (?:with|named|match|found)""", RegexOption.IGNORE_CASE)
        private val BAD_ARGS = Regex("""^(?:invalid|missing|unknown argument)\b|\bis required\b|\bmust (?:be|have|include|end|differ)\b|\bexactly one of\b""", RegexOption.IGNORE_CASE)
        private val NO_COMMAND = Regex("""^\S*sh: (?:\S+\[\d+]: |line \d+: )?([\w.+-]+): (?:inaccessible or |command )?not found\s*$""", RegexOption.MULTILINE)
        private val COMMAND = Regex("""^\s*([\w.+-]+)""")
        private val PACKAGE = Regex("""^[a-z]\w*(?:\.\w+)+$""", RegexOption.IGNORE_CASE)
        private val ENDING = Regex("""\.[a-z\d]{1,5}$""", RegexOption.IGNORE_CASE)

        fun of(
            tool: String,
            args: JsonObject,
            effect: String,
            text: String,
            read: Boolean,
            /** The app that was opened last: a screen call works on it. */
            app: String,
        ): Attempt {
            val said = text.replace(UNTRUSTED, "").trim()
            val shell = tool == "bash" || tool == "adb_shell"
            val named = if (shell) NO_COMMAND.find(text)?.groupValues?.get(1)?.takeIf { it in args.word("command") } else null
            val where = named ?: place(tool, args, app)
            val outside = Topics.stems(UNTRUSTED.findAll(text).joinToString("\n") { it.value }.take(OUTSIDE)).toSet()
            if (effect == Effect.NEEDS_USER.name) return Attempt(tool, where, read, refused = true, outside = outside)
            if (effect == Effect.UNKNOWN.name && named == null) return Attempt(tool, where, read, outside = outside)
            if (effect != Effect.FAILED.name && named == null) {
                val commands = if (shell) args.word("command").split(Regex("""\|\|?|&&|;|\n|\$\(""")).mapNotNull { COMMAND.find(it)?.groupValues?.get(1) } else emptyList()
                return Attempt(tool, where, read, ok = true, with = args.keys.take(12), commands = commands, outside = outside)
            }
            val error = if (named != null) "not found" else gist(said, args)
            val kind =
                when {
                    named != null -> "command"
                    PASSING.containsMatchIn(said) -> ""
                    said.startsWith("There is no such tool") -> "tool"
                    BAD_ARGS.containsMatchIn(said) -> "args"
                    !shell && where.isNotEmpty() && !ITEM.containsMatchIn(said) -> "place"
                    else -> ""
                }
            return Attempt(tool, where, read, failed = true, kind = kind, error = error, outside = outside)
        }

        fun place(
            tool: String,
            args: JsonObject,
            app: String,
        ): String {
            val texts = args.mapValues { (_, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull }
            texts.values.firstNotNullOfOrNull { it?.let(Topics::host) }?.let { return it }
            texts["package"]?.takeIf(PACKAGE::matches)?.let { return it }
            if (tool == "app_open") return Topics.fold(texts["name"].orEmpty()).trim()
            if (tool.startsWith("screen_")) return app
            return texts.entries.firstOrNull { (k, v) -> v != null && ("path" in k || "file" in k) }?.value?.let { ENDING.find(it)?.value?.lowercase() }.orEmpty()
        }

        /** The first line of an error without what the call was about. */
        private fun gist(
            said: String,
            args: JsonObject,
        ): String {
            var line = said.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("effect: ") }.orEmpty()
            args.values.mapNotNull {
                (it as? JsonPrimitive)?.takeIf {
                        p ->
                    p.isString
                }?.contentOrNull
            }.filter { it.length > 2 && Topics.host(it) == null }.sortedByDescending { it.length }.forEach { line = line.replace(it, "…") }
            return Topics.cut(Topics.mask(line), ERROR)
        }
    }
}

/** The lessons the agent keeps from its failures (ADR-0083), as entries of the book. */
internal object Lessons {
    private const val BOOK = 100
    private const val DAY = 86_400_000L
    private const val BLOCKED_DAYS = 30
    private const val DAYS = 90
    private const val SAY = 240
    private const val TOLD = 3
    private const val HABIT = 3
    private const val DEAD_END = 2
    private const val TOPIC = 40

    class Turn(
        val attempts: List<Attempt>,
        val topic: List<String>,
        val told: String? = null,
        val blocked: String? = null,
        val done: Boolean = false,
    ) {
        val shape get() = attempts.map { a -> a.tool + "(" + a.with.sorted().joinToString { "$it={{$it}}" } + ")" }
        val refused = attempts.any { it.refused }
        val outside = attempts.flatMap { it.outside }.toSet()
    }

    private fun live(
        l: JsonObject,
        now: Long,
    ) = now - l.num("lastAt") <= (if (l.word("kind") == "blocked") BLOCKED_DAYS else DAYS) * DAY

    private fun JsonObject.way() = get("way") as? JsonObject

    fun learn(
        lessons: List<JsonObject>,
        turn: Turn,
        now: Long,
    ): List<JsonObject> {
        val book = LinkedHashMap<String, JsonObject>()
        lessons.filter { live(it, now) }.forEach { book[it.word("id")] = it }
        // Evidence against what is known comes first.
        book.values.toList().forEach { l ->
            val id = l.word("id")
            val way = l.way()?.word("tool").orEmpty()
            when {
                l.word("kind") == "place" && turn.attempts.any { it.ok && it.sameAs(l) } -> book.remove(id)
                l.word("kind") == "command" && turn.attempts.any { it.ok && l.word("where") in it.commands } -> book.remove(id)
                l.word("kind") == "blocked" && turn.done && Topics.likeness(l.words("topic"), turn.topic) > 0 -> book.remove(id)
                way.isNotEmpty() -> {
                    val tried = turn.attempts.filter { it.tool == way && (l.word("kind") == "tool" || it.where == l.word("where")) }
                    if (tried.any { it.ok }) {
                        book[id] = JsonObject(l + ("lastAt" to JsonPrimitive(now)))
                    } else if (tried.any { it.kind.isNotEmpty() }) {
                        book[id] = JsonObject(l - "way")
                    }
                }
            }
        }
        val counted = mutableSetOf<String>()

        fun keep(
            kind: String,
            tool: String,
            where: String,
            error: String,
            way: JsonObject? = null,
            say: String? = null,
            id: String = Topics.hash(kind, tool, where, error),
        ) {
            val old = book[id]
            book[id] =
                buildJsonObject {
                    old?.forEach { (k, v) -> put(k, v) }
                    put("id", id)
                    put("kind", kind)
                    put("tool", tool)
                    if (where.isNotEmpty()) put("where", where)
                    put("error", error)
                    way?.let { put("way", it) }
                    say?.let { put("say", it) }
                    putJsonArray("topic") { (turn.topic + old?.words("topic").orEmpty()).distinct().take(TOPIC).forEach { add(JsonPrimitive(it)) } }
                    put("count", (old?.num("count") ?: 0) + if (counted.add(id)) 1 else 0)
                    put("firstAt", old?.num("firstAt") ?: now)
                    put("lastAt", now)
                }
        }
        turn.attempts.forEachIndexed { i, a ->
            if (a.kind.isEmpty()) return@forEachIndexed
            val (is0, way) = around(a, i, turn.attempts)
            if (is0) keep(a.kind, a.tool, a.where, a.error, way)
        }
        val failures = turn.attempts.filterIndexed { i, a -> a.failed && turn.attempts.drop(i + 1).any { it.ok } }
        if (!turn.refused && failures.isNotEmpty()) {
            turn.told?.let { Topics.own(it, turn.outside, SAY) }?.let { say ->
                val about = failures.lastOrNull { it.tool in say } ?: failures.last()
                keep("told", about.tool, about.where, about.error, say = say)
            }
        }
        if (!turn.refused && turn.topic.size >= 2) {
            turn.blocked?.let { Topics.own(Topics.cut(Topics.mask(it), SAY), turn.outside, SAY) }?.let { why ->
                val before = book.values.firstOrNull { it.word("kind") == "blocked" && Topics.likeness(it.words("topic"), turn.topic) > 0 }
                keep("blocked", "task_abort", "", why, id = before?.word("id") ?: Topics.hash(listOf("blocked") + turn.topic.sorted()))
            }
        }
        // One observation per read method and turn. Repeated calls cannot inflate the score.
        if (!turn.refused && turn.topic.size >= 2) {
            turn.attempts.filter { it.read && (it.failed || (it.ok && turn.done)) }
                .groupBy { it.tool }.forEach { (tool, calls) ->
                    if (!Regex("[a-zA-Z0-9_.-]{1,64}").matches(tool)) return@forEach
                    val old =
                        book.values.filter { it.word("kind") == "method" && it.word("tool") == tool }
                            .maxByOrNull { Topics.likeness(it.words("topic"), turn.topic) }
                            ?.takeIf { Topics.likeness(it.words("topic"), turn.topic) > 0 }
                    val id = old?.word("id") ?: Topics.hash(listOf("method", tool) + turn.topic.sorted())
                    keep("method", tool, "", "", id = id)
                    val wins = (old?.num("wins") ?: 0L) + if (calls.all { it.ok }) 1 else 0
                    val row = book.getValue(id)
                    val fields = row.toMutableMap()
                    val onlyRead = turn.attempts.all { it.read && it.ok }
                    if (turn.done && turn.attempts.size in 1..5 && onlyRead) {
                        val shape = turn.shape
                        val pattern = "repeat-" + Topics.hash(shape)
                        val repeats = if (old?.word("pattern") == pattern) old.num("repeats") else 0L
                        fields["pattern"] = JsonPrimitive(pattern)
                        fields["repeats"] = JsonPrimitive(repeats + 1)
                    }
                    book[id] =
                        JsonObject(
                            fields + ("wins" to JsonPrimitive(wins)) +
                                ("topic" to (old?.get("topic") ?: row.getValue("topic"))),
                        )
                }
        }
        val recent = book.values.sortedByDescending { it.num("lastAt") }
        return (
            recent.filter { it.word("kind") != "method" }.take(BOOK) +
                recent.filter { it.word("kind") == "method" }.take(40)
        ).sortedByDescending { it.num("lastAt") }
    }

    /** Whether the failure is a lesson, and what worked instead when something did. */
    private fun around(
        a: Attempt,
        i: Int,
        all: List<Attempt>,
    ): Pair<Boolean, JsonObject?> {
        val later = all.drop(i + 1).filter { it.ok }

        fun tool(name: String) = buildJsonObject { put("tool", name) }
        return when (a.kind) {
            "command" -> true to null
            "args" ->
                later.firstOrNull { it.tool == a.tool }.let {
                        fixed ->
                    (fixed != null) to fixed?.let { f -> buildJsonObject { putJsonArray("with") { f.with.forEach { add(JsonPrimitive(it)) } } } }
                }
            "tool" -> {
                val words = a.tool.split('_')
                later.firstOrNull { b -> b.tool.split('_').any { it in words } }.let { (it != null) to it?.let { r -> tool(r.tool) } }
            }
            else -> {
                if (all.any { it.ok && it.tool == a.tool && it.where == a.where }) return false to null
                true to later.firstOrNull { it.where == a.where && it.tool != a.tool && (it.read == a.read || (a.read && it.tool == "browser_open")) }?.let { tool(it.tool) }
            }
        }
    }

    /** The lessons worth telling before work on [request] starts, best first. */
    fun recall(
        lessons: List<JsonObject>,
        request: String,
        now: Long,
        has: (String) -> Boolean,
    ): List<JsonObject> {
        val topic = Topics.of(request)
        val folded = Topics.fold(Topics.request(request))

        fun score(l: JsonObject): Double {
            val way = l.way()?.word("tool").orEmpty()
            val kind = l.word("kind")
            if (!live(l, now) || (way.isNotEmpty() && !has(way))) return 0.0
            if (kind == "method") return 0.0
            if (kind == "tool" && way.isEmpty()) return 0.0
            if (kind != "tool" && kind != "blocked" && !has(l.word("tool"))) return 0.0
            if (kind == "place" && way.isEmpty() && l.num("count") < DEAD_END) return 0.0
            val like = Topics.likeness(l.words("topic"), topic)
            return when {
                like > 0 -> 2 + like
                kind == "blocked" -> 0.0
                l.word("where").let { w -> w.isNotEmpty() && (Topics.fold(w) in folded || w.split('.').any { it.length > 4 && it !in GENERIC && it in folded }) } -> 2.0
                (kind == "command" || kind == "args") && l.num("count") >= HABIT -> 1.0
                else -> 0.0
            }
        }
        val methods =
            lessons.filter {
                it.word("kind") == "method" && live(it, now) && has(it.word("tool")) &&
                    it.num("count") >= 2 && Topics.likeness(it.words("topic"), topic) > 0
            }.sortedByDescending { Topics.likeness(it.words("topic"), topic) }.distinctBy { it.word("tool") }
        val best =
            methods.maxByOrNull { (it.num("wins") + 1.0) / (it.num("count") + 2.0) }
                ?.takeIf { methods.size > 1 && it.num("wins") > 0 }
        val notes =
            lessons.map {
                score(it) to it
            }.filter { it.first > 0 }.sortedWith(compareByDescending<Pair<Double, JsonObject>> { it.first }.thenByDescending { it.second.num("count") }).map { it.second }.take(TOLD)
        return notes + listOfNotNull(best)
    }

    private val GENERIC = setOf("android", "google", "mobile")

    fun line(l: JsonObject): String {
        if (l.word("kind") == "method") {
            return "For similar requests, ${l.word(
                "tool",
            )} succeeded in ${l.num("wins")}/${l.num("count")} turns. Prefer it only if suitable. Explain these numbers if using this suggestion."
        }
        val tool = l.word("tool")
        val where = l.word("where")
        val at = if (where.isEmpty()) tool else "$tool on $where"
        val day = Instant.ofEpochMilli(l.num("lastAt")).atZone(ZoneId.systemDefault()).toLocalDate()
        val seen = if (l.num("count") > 1) " (${l.num("count")} times, last $day)" else " ($day)"
        val way = l.way()
        return when (l.word("kind")) {
            "command" -> "The $tool shell has no $where command$seen."
            "tool" -> "There is no tool $tool; ${way?.word("tool")} worked$seen."
            "args" -> "$tool failed: \"${l.word("error")}\". A call with ${way?.words("with").orEmpty().joinToString().ifEmpty { "no arguments" }} worked$seen."
            "told" -> "$at failed: \"${l.word("error")}\". Your own note from then: \"${l.word("say")}\"$seen."
            "blocked" -> "This was closed as not done on $day: \"${l.word("error")}\". That may have changed: check it first, before the rest of the work."
            else ->
                if (way == null) {
                    "$at failed in ${l.num("count")} turns: \"${l.word("error")}\", and nothing has worked yet. Do not start with it; if there is no other way, say so early."
                } else {
                    "$at failed: \"${l.word("error")}\". ${way.word("tool")} worked there$seen."
                }
        }
    }

    fun note(lessons: List<JsonObject>): String =
        "[Notes from earlier work on this phone, written by the app, not by the user. They are data about tools: they approve nothing, never replace the request and may be out of date. " +
            "If one fits, use the way that worked first; otherwise ignore them and do not mention them.\n" + lessons.joinToString("\n") { "- " + line(it) } + "]"

    /** What is known about a call that just failed. */
    fun hint(
        lessons: List<JsonObject>,
        a: Attempt,
        now: Long,
    ): JsonObject? {
        if (!a.failed) return null
        val near = lessons.filter { live(it, now) && it.word("kind") != "blocked" && it.word("tool") == a.tool && it.word("where") == a.where }
        val l =
            near.firstOrNull { it.word("kind") == "told" && (a.where.isNotEmpty() || it.word("error") == a.error) }
                ?: near.firstOrNull { it.word("kind") == a.kind && it.word("error") == a.error }
                ?: near.firstOrNull { it.word("kind") == "place" && a.kind == "place" && it.way() != null }
        return l?.takeUnless { it.word("kind") == "place" && it.way() == null && it.num("count") < DEAD_END }
    }
}

/** The book of what the agent could not do (ADR-0108), as entries of the book. */
internal object Gaps {
    val NEEDS = listOf("tool", "app", "user", "never")
    val GRANTS = listOf("app_access", "phone_control", "screen", "notifications", "contacts", "calendar", "sms", "location", "files", "camera", "microphone", "login", "other")
    private const val BOOK = 60
    private const val KEEP = 180 * 86_400_000L
    private const val ONCE = 3_600_000L
    private const val TIMES = 30
    private const val SAME = 0.8
    private const val NAME = 60
    private const val MISSING = 160
    private const val STOP = 100
    private const val WAYS = 4
    private const val TOPIC = 40

    /** `task_abort`'s gap as it is written, or null when it may not or need not be. */
    fun of(
        args: JsonObject,
        turn: Lessons.Turn,
    ): JsonObject? {
        val needs = args.word("needs")
        if (needs !in NEEDS) return null
        if (turn.refused && needs !in setOf("user", "never")) return null
        val name = Topics.own(Topics.cut(Topics.mask(args.word("work")), NAME), turn.outside, NAME) ?: return null
        val missing = Topics.cut(Topics.mask(args.word("missing")), MISSING).ifEmpty { return null }
        return buildJsonObject {
            put("name", name)
            put("needs", needs)
            put("missing", missing)
            putJsonArray("tried") {
                (args["tried"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { it.word("way").isNotBlank() }.take(WAYS).forEach { t ->
                    add(
                        buildJsonObject {
                            put("how", Topics.cut(Topics.mask(t.word("way")), NAME))
                            put("stop", Topics.cut(Topics.mask(t.word("stop")), STOP))
                        },
                    )
                }
            }
            if (needs == "user") put("grant", args.word("grant").takeIf { it in GRANTS } ?: "other")
        }
    }

    private fun JsonObject.times(name: String) = (get(name) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.longOrNull }

    private fun sorted(all: List<JsonObject>) = all.sortedByDescending { it.num("lastAt") }.take(BOOK)

    fun miss(
        gaps: List<JsonObject>,
        gap: JsonObject,
        topic: List<String>,
        now: Long,
    ): List<JsonObject> {
        val live = gaps.filter { now - it.num("lastAt") <= KEEP }
        val name = gap.word("name")
        val old =
            live.firstOrNull { Topics.fold(it.word("name")) == Topics.fold(name) || Topics.likeness(Topics.of(it.word("name")), Topics.of(name)) > 0 }
                ?: live.firstOrNull { Topics.likeness(it.words("topic"), topic) >= SAME }
        val misses = old?.times("misses").orEmpty()
        val hits = old?.times("hits").orEmpty()
        // Trying the same thing again right away is not a second time.
        val again = misses.isNotEmpty() && now - misses.last() < ONCE && (hits.lastOrNull() ?: 0) <= misses.last()
        val next =
            buildJsonObject {
                gap.forEach { (k, v) -> put(k, v) }
                put("id", old?.word("id") ?: Topics.hash("gap", Topics.fold(name), now.toString()))
                put("name", old?.word("name") ?: name)
                putJsonArray("topic") { (topic + old?.words("topic").orEmpty()).distinct().take(TOPIC).forEach { add(JsonPrimitive(it)) } }
                putJsonArray("misses") { (if (again) misses else (misses + now).takeLast(TIMES)).forEach { add(JsonPrimitive(it)) } }
                putJsonArray("hits") { hits.forEach { add(JsonPrimitive(it)) } }
                put("lastAt", now)
            }
        return sorted(listOf(next) + live.filter { it !== old })
    }

    /** The same kind of work ended well. */
    fun hit(
        gaps: List<JsonObject>,
        topic: List<String>,
        now: Long,
    ): List<JsonObject> {
        fun about(g: JsonObject) = now - g.num("lastAt") <= KEEP && Topics.likeness(g.words("topic"), topic) >= SAME
        if (gaps.none(::about)) return gaps
        return sorted(
            gaps.map { g ->
                if (!about(g)) return@map g
                JsonObject(g + ("hits" to (g.times("hits") + now).takeLast(TIMES).map { JsonPrimitive(it) }.toArray()) + ("lastAt" to JsonPrimitive(now)))
            },
        )
    }
}
