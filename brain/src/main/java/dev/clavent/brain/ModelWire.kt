package dev.clavent.brain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A tool as the model hears of it, and what the brain must know to order its calls. */
data class ToolCard(
    val name: String,
    val about: String,
    val schema: JsonObject,
    val write: Boolean,
    val resource: String = name,
)

/** Everything a step's request is made of besides the messages. The order never changes, so the service can keep what it has read. */
data class StepAsk(
    val model: String,
    val system: String,
    val tools: List<ToolCard>,
    val effort: String? = null,
    val maxOutput: Int = MAX_OUTPUT,
) {
    companion object {
        const val MAX_OUTPUT = 32_000
    }
}

/** The answer broke a rule of the service or of this side; [message] is for the user's record, never a key or a body. */
class ModelFailed(
    message: String,
    val status: Int = 0,
    val retryAfterMs: Long? = null,
) : Exception(message)

/** One service's way of writing a step and reading its answer line by line. No network here, so tests read real answers. */
interface ModelWire {
    val path: String

    fun headers(key: String?): Map<String, String>

    fun body(
        ask: StepAsk,
        messages: JsonArray,
    ): JsonObject

    fun reader(tools: List<ToolCard>): AnswerReader

    companion object {
        /** [api] is a ProviderSpec API id. */
        fun of(api: String): ModelWire =
            when (api) {
                "anthropic-messages" -> AnthropicWire
                "openai-responses" -> ResponsesWire
                else -> CompletionsWire
            }
    }
}

/** Takes the data of each server-sent event; [says] is the whole answer once the stream has ended. */
abstract class AnswerReader(
    private val tools: List<ToolCard>,
) {
    protected val text = StringBuilder()
    protected var costUsd: Double? = null
    protected var input = 0L
    protected var output = 0L
    private val parsed = mutableListOf<Triple<String, String, String>>()

    /** The new words for the screen, or null. */
    abstract fun take(data: JsonObject): String?

    protected abstract fun raw(): JsonObject?

    /** Why the answer may not be used; null for a whole one. */
    protected abstract fun broken(): String?

    protected fun call(
        id: String,
        name: String,
        arguments: String,
    ) {
        parsed += Triple(id, name, arguments)
    }

    protected open fun finish() = Unit

    fun says(): BrainSays {
        finish()
        broken()?.let { throw ModelFailed(it) }
        val calls =
            parsed.map { (id, name, arguments) ->
                val card = tools.firstOrNull { it.name == name }
                // Half an argument list must never run as if it were whole.
                val args =
                    if (arguments.isBlank()) {
                        JsonObject(emptyMap())
                    } else {
                        runCatching {
                            Json.parseToJsonElement(arguments).jsonObject
                        }.getOrNull() ?: throw ModelFailed("the model's call to $name was cut short")
                    }
                BrainCall(id, name, args, write = card?.write ?: true, resource = card?.resource ?: name)
            }
        return BrainSays(text.toString(), calls, input, output, raw(), costUsd = costUsd)
    }
}

internal fun JsonObject.str(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.obj(name: String): JsonObject? = get(name) as? JsonObject

internal fun JsonObject.list(name: String): List<JsonObject> = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.num(name: String): Long = (get(name) as? JsonPrimitive)?.longOrNull ?: 0

private fun JsonArray.each() = filterIsInstance<JsonObject>()

/** The service's own form of an answer, when it was this service's and still fits what stands before it. */
private fun JsonObject.rawOf(kind: String): JsonObject? = obj("raw")?.takeIf { it.str("kind") == kind && (get("old") as? JsonPrimitive)?.booleanOrNull != true }

/** What stands in a message besides words: null for one of words only, which every service takes as a plain text. */
private fun JsonObject.shown(): List<JsonObject>? = list("parts").takeIf { parts -> parts.any { it.str("type") == "picture" } }

/** The words of a message; opened files' words come with them. */
private fun JsonObject.said(): String = list("parts").takeIf { it.isNotEmpty() }?.joinToString("\n\n") { it.str("text").orEmpty() } ?: str("text").orEmpty()

private fun JsonObject.link() = "data:${str("mime")};base64,${str("data")}"

private const val SUMMARY = "Özet, önceki konuşmadan (summary of the conversation so far):\n"

internal object AnthropicWire : ModelWire {
    private const val KIND = "anthropic"
    override val path = "/messages"

    override fun headers(key: String?) = mapOf("anthropic-version" to "2023-06-01") + (key?.let { mapOf("x-api-key" to it) } ?: emptyMap())

    override fun body(
        ask: StepAsk,
        messages: JsonArray,
    ) = buildJsonObject {
        put("model", ask.model)
        put("max_tokens", ask.maxOutput)
        put("stream", true)
        // Marks everything up to the newest message for the service's cache; a long job reads its past at a tenth of the price.
        putJsonObject("cache_control") { put("type", "ephemeral") }
        if (ask.system.isNotBlank()) put("system", ask.system)
        ask.effort?.let { putJsonObject("output_config") { put("effort", it) } }
        if (ask.tools.isNotEmpty()) {
            putJsonArray("tools") {
                ask.tools.forEach {
                    addJsonObject {
                        put("name", it.name)
                        put("description", it.about)
                        put("input_schema", it.schema)
                    }
                }
            }
        }
        put("messages", turns(messages))
    }

    /** Neighbours of one side become one message: all results of one answer must stand together. */
    private fun turns(messages: JsonArray): JsonArray {
        val out = mutableListOf<Pair<String, MutableList<JsonElement>>>()

        fun say(
            role: String,
            blocks: List<JsonElement>,
        ) {
            if (blocks.isEmpty()) return
            if (out.lastOrNull()?.first == role) out.last().second += blocks else out += role to blocks.toMutableList()
        }
        messages.each().forEach { m ->
            when (m.str("role")) {
                "assistant" -> say("assistant", (m.rawOf(KIND)?.get("content") as? JsonArray) ?: plain(m))
                "tool" -> say("user", listOf(result(m)))
                "summary" -> say("user", listOf(words(SUMMARY + m.str("text").orEmpty())))
                else -> say("user", m.shown()?.map(::part) ?: listOf(words(m.said())))
            }
        }
        return buildJsonArray {
            out.forEach { (role, blocks) ->
                addJsonObject {
                    put("role", role)
                    put("content", JsonArray(blocks))
                }
            }
        }
    }

    private fun words(text: String) =
        buildJsonObject {
            put("type", "text")
            put("text", text.ifEmpty { " " })
        }

    private fun part(p: JsonObject) =
        if (p.str("type") != "picture") {
            words(p.str("text").orEmpty())
        } else {
            buildJsonObject {
                put("type", "image")
                putJsonObject("source") {
                    put("type", "base64")
                    put("media_type", p.str("mime"))
                    put("data", p.str("data"))
                }
            }
        }

    private fun plain(m: JsonObject): List<JsonElement> =
        listOfNotNull(m.str("text")?.takeIf { it.isNotBlank() }?.let(::words)) +
            m.list("calls").map { c ->
                buildJsonObject {
                    put("type", "tool_use")
                    put("id", c.str("callId").orEmpty())
                    put("name", c.str("tool").orEmpty())
                    put("input", c.obj("arguments") ?: JsonObject(emptyMap()))
                }
            }

    private fun result(m: JsonObject) =
        buildJsonObject {
            put("type", "tool_result")
            put("tool_use_id", m.str("callId").orEmpty())
            put("content", resultText(m))
            if (m.str("effect") == "FAILED") put("is_error", true)
        }

    override fun reader(tools: List<ToolCard>): AnswerReader = Reader(tools)

    private class Reader(
        tools: List<ToolCard>,
    ) : AnswerReader(tools) {
        /** Each block as it grows: its first form, and the pieces that came for its text, thinking, signature or input. */
        private class Block(
            val start: JsonObject,
        ) {
            val text = StringBuilder()
            val signature = StringBuilder()
            val json = StringBuilder()
        }

        private val blocks = sortedMapOf<Int, Block>()
        private var stop: String? = null
        private var error: String? = null

        override fun take(data: JsonObject): String? {
            when (data.str("type")) {
                "message_start" ->
                    data.obj("message")?.obj("usage")?.let {
                        input = it.num("input_tokens") + it.num("cache_read_input_tokens") + it.num("cache_creation_input_tokens")
                        output = it.num("output_tokens")
                    }
                "content_block_start" -> blocks[data.at()] = Block(data.obj("content_block") ?: return null).also { it.text.append(it.start.str("text").orEmpty()) }
                "content_block_delta" -> return delta(blocks[data.at()] ?: return null, data.obj("delta") ?: return null)
                "message_delta" -> {
                    stop = data.obj("delta")?.str("stop_reason") ?: stop
                    data.obj("usage")?.let { output = it.num("output_tokens") }
                }
                "error" -> error = data.obj("error")?.str("message") ?: "error"
            }
            return null
        }

        private fun JsonObject.at() = (get("index") as? JsonPrimitive)?.intOrNull ?: 0

        private fun delta(
            b: Block,
            d: JsonObject,
        ): String? {
            when (d.str("type")) {
                "text_delta" -> return d.str("text")?.also { b.text.append(it) }
                "thinking_delta" -> b.text.append(d.str("thinking").orEmpty())
                "signature_delta" -> b.signature.append(d.str("signature").orEmpty())
                "input_json_delta" -> b.json.append(d.str("partial_json").orEmpty())
            }
            return null
        }

        override fun finish() =
            blocks.values.forEach { b ->
                when (b.start.str("type")) {
                    "text" -> text.append(b.text)
                    "tool_use" -> call(b.start.str("id").orEmpty(), b.start.str("name").orEmpty(), b.json.toString())
                }
            }

        override fun broken() =
            when {
                error != null -> error
                stop == null -> "the answer was cut off"
                stop == "refusal" -> "the model declined this request"
                // A call in an answer that ran out of room may be half a call.
                stop == "max_tokens" && blocks.values.any { it.start.str("type") == "tool_use" } -> "the answer ran out of room"
                else -> null
            }

        /** Thinking blocks go back unchanged with the next step, or the service refuses it. */
        override fun raw() =
            buildJsonObject {
                put("kind", KIND)
                putJsonArray("content") {
                    blocks.values.forEach { b ->
                        val grown: JsonObjectBuilder.() -> Unit = {
                            when (b.start.str("type")) {
                                "text" -> put("text", b.text.toString())
                                "thinking" -> {
                                    put("thinking", b.text.toString())
                                    put("signature", b.signature.toString().ifEmpty { b.start.str("signature").orEmpty() })
                                }
                                "tool_use" -> put("input", if (b.json.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(b.json.toString()))
                            }
                        }
                        // An empty text block is refused when it comes back.
                        if (b.start.str("type") != "text" || b.text.isNotEmpty()) add(JsonObject(b.start + buildJsonObject(grown)))
                    }
                }
            }
    }
}

/** What the model reads of a result: an open end is said in words, so that it looks before it tries again. */
private fun resultText(m: JsonObject): String {
    val text = m.str("text").orEmpty()
    return when (m.str("effect")) {
        "UNKNOWN" -> "It is not known whether this was done. Check before you try again; never repeat it blindly.\n$text"
        "CHANGED" -> text.ifEmpty { "Done." }
        else -> text.ifEmpty { "No result." }
    }.trim()
}

internal object CompletionsWire : ModelWire {
    override val path = "/chat/completions"

    override fun headers(key: String?) = key?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()

    override fun body(
        ask: StepAsk,
        messages: JsonArray,
    ) = buildJsonObject {
        // Gemini seals each call and refuses the next step when the seal does not come back; no other service knows the field.
        val gemini = "gemini" in ask.model.lowercase()
        put("model", ask.model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        ask.effort?.let { put("reasoning_effort", it) }
        putJsonArray("messages") {
            if (ask.system.isNotBlank()) say("system", ask.system)
            messages.each().forEach { m ->
                when (m.str("role")) {
                    "assistant" ->
                        addJsonObject {
                            put("role", "assistant")
                            put("content", m.str("text").orEmpty())
                            m.rawOf(KIND)?.str("reasoning")?.let { put("reasoning_content", it) }
                            val calls = m.list("calls")
                            if (calls.isNotEmpty()) {
                                val sealed = if (gemini) m.obj("raw")?.takeIf { it.str("kind") == KIND }?.obj("extra") else null
                                putJsonArray("tool_calls") {
                                    calls.forEachIndexed { i, c ->
                                        addJsonObject {
                                            val seal = sealed?.obj(c.str("callId").orEmpty()) ?: FOREIGN.takeIf { gemini && i == 0 && sealed == null }
                                            seal?.let { put("extra_content", it) }
                                            put("id", c.str("callId").orEmpty())
                                            put("type", "function")
                                            putJsonObject("function") {
                                                put("name", c.str("tool").orEmpty())
                                                put("arguments", (c.obj("arguments") ?: JsonObject(emptyMap())).toString())
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    "tool" ->
                        addJsonObject {
                            put("role", "tool")
                            put("tool_call_id", m.str("callId").orEmpty())
                            put("content", resultText(m))
                        }
                    "summary" -> say("user", SUMMARY + m.str("text").orEmpty())
                    else ->
                        addJsonObject {
                            put("role", "user")
                            val shown = m.shown()
                            if (shown == null) put("content", m.said()) else putJsonArray("content") { shown.forEach { add(part(it)) } }
                        }
                }
            }
        }
        if (ask.tools.isNotEmpty()) {
            putJsonArray("tools") {
                ask.tools.forEach {
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", it.name)
                            put("description", it.about)
                            // Gemini's service has refused an object without fields; no field at all says the same everywhere.
                            if (!gemini || !it.schema.obj("properties").isNullOrEmpty()) put("parameters", if (gemini) plainSchema(it.schema) else it.schema)
                        }
                    }
                }
            }
        }
    }

    private fun part(p: JsonObject) =
        buildJsonObject {
            if (p.str("type") == "picture") {
                put("type", "image_url")
                putJsonObject("image_url") { put("url", p.link()) }
            } else {
                put("type", "text")
                put("text", p.str("text"))
            }
        }

    private const val KIND = "completions"

    /** Only the schema words every Gemini version knows; the tool itself still checks what it is given. */
    internal fun plainSchema(schema: JsonObject): JsonObject =
        buildJsonObject {
            schema.forEach { (word, value) ->
                when {
                    word == "properties" && value is JsonObject ->
                        putJsonObject(word) { value.forEach { (name, field) -> put(name, (field as? JsonObject)?.let(::plainSchema) ?: field) } }
                    word == "items" && value is JsonObject -> put(word, plainSchema(value))
                    word in KNOWN -> put(word, value)
                }
            }
        }

    private val KNOWN = setOf("type", "description", "enum", "required", "items", "minimum", "maximum", "minItems", "maxItems")

    /** Google's own word for a call that another model made, so that a talk can move over to Gemini. */
    private val FOREIGN =
        buildJsonObject {
            putJsonObject("google") { put("thought_signature", "skip_thought_signature_validator") }
        }

    private fun kotlinx.serialization.json.JsonArrayBuilder.say(
        role: String,
        text: String,
    ) = addJsonObject {
        put("role", role)
        put("content", text)
    }

    override fun reader(tools: List<ToolCard>): AnswerReader = Reader(tools)

    private class Reader(
        tools: List<ToolCard>,
    ) : AnswerReader(tools) {
        private class Call(
            var id: String = "",
            var name: String = "",
            val arguments: StringBuilder = StringBuilder(),
            var extra: JsonObject? = null,
        )

        private val calls = sortedMapOf<Int, Call>()
        private val reasoning = StringBuilder()
        private var stop: String? = null
        private var error: String? = null

        override fun take(data: JsonObject): String? {
            data.obj("error")?.let { error = it.str("message") ?: "error" }
            data.obj("usage")?.let {
                // Only accept an explicitly USD-denominated value. Missing prices stay unknown.
                costUsd = it.str("cost_usd")?.toDoubleOrNull()?.takeIf { amount -> amount.isFinite() && amount >= 0 }
                input = it.num("prompt_tokens")
                output = it.num("completion_tokens")
            }
            val choice = data.list("choices").firstOrNull() ?: return null
            choice.str("finish_reason")?.let { stop = it }
            val d = choice.obj("delta") ?: return null
            d.str("reasoning_content")?.let { reasoning.append(it) }
            d.list("tool_calls").forEach { c ->
                val call = calls.getOrPut(slot(c)) { Call() }
                c.str("id")?.takeIf { it.isNotEmpty() }?.let { call.id = it }
                c.obj("extra_content")?.let { call.extra = it }
                c.obj("function")?.let { f ->
                    f.str("name")?.takeIf { it.isNotEmpty() }?.let { call.name = it }
                    f.str("arguments")?.let { call.arguments.append(it) }
                }
            }
            return d.str("content")?.takeIf { it.isNotEmpty() }?.also { text.append(it) }
        }

        /** Which call a piece belongs to. Gemini may leave the number out, or give two calls the same one with different ids. */
        private fun slot(c: JsonObject): Int {
            val id = c.str("id").orEmpty()
            calls.entries.firstOrNull { id.isNotEmpty() && it.value.id == id }?.let { return it.key }
            val next = (calls.keys.maxOrNull() ?: -1) + 1
            val at = (c["index"] as? JsonPrimitive)?.intOrNull ?: return next
            return if (id.isNotEmpty() && !calls[at]?.id.isNullOrEmpty()) next else at
        }

        private fun Call.idAt(i: Int) = id.ifEmpty { "call_$i" }

        override fun finish() = calls.forEach { (i, c) -> call(c.idAt(i), c.name, c.arguments.toString()) }

        override fun broken() =
            when {
                error != null -> error
                stop == null -> "the answer was cut off"
                stop == "length" && calls.isNotEmpty() -> "the answer ran out of room"
                stop == "content_filter" -> "the model declined this request"
                else -> null
            }

        override fun raw(): JsonObject? {
            val sealed = calls.filterValues { it.extra != null }
            if (reasoning.isEmpty() && sealed.isEmpty()) return null
            return buildJsonObject {
                put("kind", KIND)
                if (reasoning.isNotEmpty()) put("reasoning", reasoning.toString())
                if (sealed.isNotEmpty()) putJsonObject("extra") { sealed.forEach { (i, c) -> c.extra?.let { put(c.idAt(i), it) } } }
            }
        }
    }
}

internal object ResponsesWire : ModelWire {
    private const val KIND = "responses"
    override val path = "/responses"

    override fun headers(key: String?) = key?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()

    override fun body(
        ask: StepAsk,
        messages: JsonArray,
    ) = buildJsonObject {
        put("model", ask.model)
        put("stream", true)
        // Nothing of the conversation stays with the service; its reasoning comes back sealed and is handed in again.
        put("store", false)
        putJsonArray("include") { add("reasoning.encrypted_content") }
        put("max_output_tokens", ask.maxOutput)
        ask.effort?.let { putJsonObject("reasoning") { put("effort", it) } }
        if (ask.system.isNotBlank()) put("instructions", ask.system)
        putJsonArray("input") {
            messages.each().forEach { m ->
                when (m.str("role")) {
                    "assistant" -> (m.rawOf(KIND)?.get("output") as? JsonArray ?: plain(m)).forEach { add(it) }
                    "tool" ->
                        addJsonObject {
                            put("type", "function_call_output")
                            put("call_id", m.str("callId").orEmpty())
                            put("output", resultText(m))
                        }
                    "summary" -> add(words("user", SUMMARY + m.str("text").orEmpty()))
                    else ->
                        addJsonObject {
                            put("role", "user")
                            val shown = m.shown()
                            if (shown == null) put("content", m.said()) else putJsonArray("content") { shown.forEach { add(part(it)) } }
                        }
                }
            }
        }
        if (ask.tools.isNotEmpty()) {
            putJsonArray("tools") {
                ask.tools.forEach {
                    addJsonObject {
                        put("type", "function")
                        put("name", it.name)
                        put("description", it.about)
                        put("parameters", it.schema)
                        put("strict", false)
                    }
                }
            }
        }
    }

    private fun part(p: JsonObject) =
        buildJsonObject {
            if (p.str("type") == "picture") {
                put("type", "input_image")
                put("image_url", p.link())
            } else {
                put("type", "input_text")
                put("text", p.str("text"))
            }
        }

    private fun words(
        role: String,
        text: String,
    ) = buildJsonObject {
        put("role", role)
        put("content", text)
    }

    private fun plain(m: JsonObject) =
        buildJsonArray {
            m.str("text")?.takeIf { it.isNotBlank() }?.let { add(words("assistant", it)) }
            m.list("calls").forEach { c ->
                addJsonObject {
                    put("type", "function_call")
                    put("call_id", c.str("callId").orEmpty())
                    put("name", c.str("tool").orEmpty())
                    put("arguments", (c.obj("arguments") ?: JsonObject(emptyMap())).toString())
                }
            }
        }

    override fun reader(tools: List<ToolCard>): AnswerReader = Reader(tools)

    private class Reader(
        tools: List<ToolCard>,
    ) : AnswerReader(tools) {
        private val items = mutableListOf<JsonObject>()
        private var done = false
        private var error: String? = null

        override fun take(data: JsonObject): String? {
            when (data.str("type")) {
                "response.output_text.delta" -> return data.str("delta")?.also { text.append(it) }
                "response.output_item.done" -> data.obj("item")?.let { items += it }
                "response.completed" -> {
                    done = true
                    data.obj("response")?.obj("usage")?.let {
                        input = it.num("input_tokens")
                        output = it.num("output_tokens")
                    }
                }
                "response.incomplete" -> error = "the answer ran out of room"
                "response.failed" -> error = data.obj("response")?.obj("error")?.str("message") ?: "error"
                "error" -> error = data.str("message") ?: "error"
            }
            return null
        }

        override fun finish() = items.filter { it.str("type") == "function_call" }.forEach { call(it.str("call_id").orEmpty(), it.str("name").orEmpty(), it.str("arguments").orEmpty()) }

        override fun broken() = error ?: if (done) null else "the answer was cut off"

        /** Without its id: the service does not know items it was told not to store. */
        override fun raw() =
            buildJsonObject {
                put("kind", KIND)
                putJsonArray("output") { items.forEach { add(JsonObject(it - "id" - "status")) } }
            }
    }
}
