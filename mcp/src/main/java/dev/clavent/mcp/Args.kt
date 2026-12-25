package dev.clavent.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.floor

/** Strict argument access: wrong types and unknown fields are rejected before a tool runs. */
class Args(private val raw: JsonObject, allowed: Set<String>) {
    init {
        val unknown = raw.keys - allowed
        if (unknown.isNotEmpty()) throw ToolArgumentException("unknown field(s): ${unknown.joinToString()}")
    }

    fun has(name: String): Boolean = name in raw

    fun str(name: String): String? =
        raw[name]?.let { v ->
            (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw ToolArgumentException("$name must be a string")
        }

    fun reqStr(name: String): String = str(name)?.takeIf { it.isNotEmpty() } ?: throw ToolArgumentException("$name is required")

    fun int(name: String): Int? =
        raw[name]?.let { v ->
            val d = (v as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: throw ToolArgumentException("$name must be a number")
            // Finite, whole and inside Int: 1e300, NaN and 1.9 must not silently become huge or truncated values (Y4).
            if (!d.isFinite() || d != floor(d) || d !in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) {
                throw ToolArgumentException("$name must be a whole number in [${Int.MIN_VALUE}, ${Int.MAX_VALUE}]")
            }
            d.toInt()
        }

    fun long(name: String): Long? =
        raw[name]?.let { v ->
            val primitive = (v as? JsonPrimitive)?.takeUnless { it.isString } ?: throw ToolArgumentException("$name must be a number")
            primitive.content.toLongOrNull() ?: throw ToolArgumentException("$name must be a whole 64-bit integer")
        }

    /** A schema-required field: a clear message instead of an NPE at the call site (Y5). */
    fun reqInt(name: String): Int = int(name) ?: throw ToolArgumentException("$name is required")

    fun reqOneOf(
        name: String,
        values: List<String>,
    ): String = oneOf(name, values) ?: throw ToolArgumentException("$name is required")

    /** A JSON array of finite numbers; missing field -> null, wrong shape -> exception. */
    fun doubleList(name: String): List<Double>? =
        raw[name]?.let { v ->
            val arr = v as? JsonArray ?: throw ToolArgumentException("$name must be an array of numbers")
            arr.map { el ->
                val d =
                    (el as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                        ?: throw ToolArgumentException("$name must be an array of numbers")
                if (!d.isFinite()) throw ToolArgumentException("$name values must be finite numbers")
                d
            }
        }

    /** A raw JSON object; missing -> null. */
    fun jsonObject(name: String): JsonObject? =
        when (val v = raw[name]) {
            null, JsonNull -> null
            is JsonObject -> v
            else -> throw ToolArgumentException("$name must be an object")
        }

    /** A raw JSON array (validated by the receiving native/tool code); missing -> null. */
    fun jsonArray(name: String): JsonArray? =
        raw[name]?.let { v ->
            v as? JsonArray ?: throw ToolArgumentException("$name must be an array")
        }

    fun bool(name: String): Boolean? =
        raw[name]?.let { v ->
            (v as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: throw ToolArgumentException("$name must be a boolean")
        }

    /** A finite number (fractional values allowed); missing field -> null. */
    fun double(name: String): Double? =
        raw[name]?.let { v ->
            val d =
                (v as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                    ?: throw ToolArgumentException("$name must be a number")
            if (!d.isFinite()) throw ToolArgumentException("$name must be a finite number")
            d
        }

    fun oneOf(
        name: String,
        values: List<String>,
    ): String? =
        str(name)?.also {
            if (it !in values) throw ToolArgumentException("$name must be one of ${values.joinToString()}")
        }
}

/** Small JSON Schema builder for tool inputs (additionalProperties is always false). */
class SchemaBuilder {
    private val props = linkedMapOf<String, JsonObject>()
    private val required = mutableListOf<String>()
    val keys: Set<String> get() = props.keys

    fun string(
        name: String,
        description: String,
        required: Boolean = false,
        enum: List<String>? = null,
    ) = prop(name, required) {
        put("type", "string")
        put("description", description)
        enum?.let { values -> put("enum", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }) }
    }

    fun integer(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "integer")
        put("description", description)
    }

    fun number(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "number")
        put("description", description)
    }

    fun boolean(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "boolean")
        put("description", description)
    }

    /** An array of finite numbers (chart values and the like). */
    fun numberArray(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "array")
        put("description", description)
        put("items", buildJsonObject { put("type", "number") })
    }

    /** A free-form JSON array (document blocks and the like; items are objects). */
    fun jsonArray(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "array")
        put("description", description)
        put("items", buildJsonObject { put("type", "object") })
    }

    /** A free-form JSON object: its fields are described in [description]. */
    fun jsonObject(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "object")
        put("description", description)
    }

    /** An array of objects whose fields [item] describes, so the model sees each one's shape. */
    fun objectArray(
        name: String,
        description: String,
        required: Boolean = false,
        item: SchemaBuilder.() -> Unit,
    ) = prop(name, required) {
        put("type", "array")
        put("description", description)
        put("items", SchemaBuilder().apply(item).build())
    }

    /** An array of strings (file paths and the like). */
    fun stringArray(
        name: String,
        description: String,
        required: Boolean = false,
    ) = prop(name, required) {
        put("type", "array")
        put("description", description)
        put("items", buildJsonObject { put("type", "string") })
    }

    private fun prop(
        name: String,
        isRequired: Boolean,
        body: JsonObjectBuilder.() -> Unit,
    ) {
        props[name] = buildJsonObject(body)
        if (isRequired) required += name
    }

    fun build(): JsonObject =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
            if (required.isNotEmpty()) put("required", JsonArray(required.map { JsonPrimitive(it) }))
            put("additionalProperties", false)
        }
}

fun schema(block: SchemaBuilder.() -> Unit): Pair<JsonObject, Set<String>> = SchemaBuilder().apply(block).let { it.build() to it.keys }
