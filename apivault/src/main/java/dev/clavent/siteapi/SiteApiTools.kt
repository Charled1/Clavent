@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package dev.clavent.siteapi

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.failed
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/**
 * ADR-0102 §6: the agent's hands on the site API. Seven tools, English descriptions (model-facing, like the
 * other tools). Everything that came from a site is returned inside `<untrusted>`; the policy gate is the
 * PolicyEngine's, the tools never send anything themselves.
 */
fun siteApiTools(api: SiteApi): List<PhoneTool> =
    listOf(
        DocumentationTool,
        FindTool(api),
        SaveTool(api),
        CallTool(api),
        ListTool(api),
        RepairTool(api),
        DeleteTool(api),
    )

private const val MAX_DEFINITION_CHARS = 32_768
private const val MAX_LISTED_FIELDS = 16
private const val DEFAULT_ROWS = 50
private const val MAX_ROWS = 200
private const val MAX_ROW_CHARS = 24_000
private const val MS = 1000L

/** Strict about unknown keys; enum words are accepted in lower case as the tool descriptions write them. */
private val strictJson =
    Json {
        ignoreUnknownKeys = false
        decodeEnumsCaseInsensitive = true
    }

private class FindTool(private val api: SiteApi) : SimpleTool(
    "site_api_find",
    "site",
    Risk.READ,
    "Find the data a public web page loads. Give the page address (https) and the words of what is wanted " +
        "(in any language). The app loads the page in an engine of its own without any sign-in, reads the addresses " +
        "the page itself asks for, the JSON inside its HTML and its plain tables, and lists the best candidates with " +
        "their part, row path and fields. Any of them can be saved with site_api_save. Login pages, captchas and bank " +
        "or identity sites are refused: use another public page then. Nothing is saved by this tool.\nPolicy: runs directly.",
    {
        string("page", "The public https page address", required = true)
        string("wanted", "What is wanted, e.g. 'fixtures fikstür' or 'fund prices fon fiyatı'", required = true)
    },
) {
    override suspend fun run(args: Args): ToolResult {
        val report = api.find(args.reqStr("page"), args.reqStr("wanted"))
        val text =
            buildString {
                report.refusal?.let { appendLine("REFUSED: $it") }
                if (report.candidates.isEmpty() && report.refusal == null) appendLine("No data found on the page. Try the page that shows the data itself, or another site.")
                if (report.candidates.isNotEmpty()) {
                    val lines = report.candidates.mapIndexed { i, c -> candidateLine(i + 1, c) }
                    appendLine(untrusted("site_find", lines.joinToString("\n")))
                }
                // Notes name the page's own hosts, so they are site text too.
                if (report.notes.isNotEmpty()) appendLine(untrusted("site_find_notes", report.notes.joinToString("\n")))
            }.trimEnd()
        return ToolResult(text, Effect.NO_CHANGE)
    }

    private fun candidateLine(
        index: Int,
        c: SiteCandidate,
    ): String {
        val head =
            "#$index ${c.kind.name.lowercase()} ${c.url} rows=${c.rowCount} " +
                "part=${c.part.ifEmpty { "\"\"" }} rowsPath=${c.rowsPath.ifEmpty { "\"\"" }}"
        val fields = c.leaves.take(MAX_LISTED_FIELDS).joinToString(", ") { "${it.path}:${it.type.name.lowercase()}=${it.sample}" }
        return "$head\n   fields: $fields"
    }
}

private class SaveTool(private val api: SiteApi) : SimpleTool(
    "site_api_save",
    "site",
    Risk.WRITE,
    "Save a recipe for a page's data after site_api_find listed its address. 'definition' is the recipe JSON: " +
        "{id, name, pageUrl, request:{host, path, query:{name:'{param}' or literal}, part}, params:[{name, type: integer|date|enum|text, " +
        "min,max | values | pattern}], rowsPath, fields:[{name, path, type: text|number|date, check:{kind: non_blank|range|" +
        "date_iso|pattern, min,max | pattern}, optional?}], freshSeconds?, dailyCap?, note?}. Copy host, path, part and rowsPath " +
        "from the candidate; [*] in rowsPath goes through every group (leagues[*].matches). Mark a field optional when some " +
        "rows have no value yet, such as the score of a match that has not started. 'sample' is a JSON object with one " +
        "value per parameter: the values the found address had. The recipe is saved only if a live call with them passes " +
        "every check. Saving with an existing id makes its next version. Secrets, keys and login addresses are refused; " +
        "GET only.\nPolicy: runs directly.",
    {
        string("definition", "The recipe JSON (no keys, no secrets)", required = true)
        string("sample", "JSON object: one sample value per parameter, e.g. {\"league\":\"tr1\",\"day\":\"2026-12-23\"}", required = true)
    },
) {
    override suspend fun run(args: Args): ToolResult {
        val raw = args.reqStr("definition")
        if (raw.length > MAX_DEFINITION_CHARS) return failed(ErrorCode.INVALID_ARGUMENT, "the definition is too large")
        val recipe =
            runCatching { strictJson.decodeFromString(SiteRecipe.serializer(), raw) }
                .getOrElse { throw ToolArgumentException("the definition is not a valid recipe (${it.message?.take(160)})") }
        val sample = valuesOf(args.reqStr("sample"), "sample")
        return when (val outcome = api.save(recipe, sample)) {
            is SaveOutcome.Invalid -> failed(ErrorCode.INVALID_ARGUMENT, outcome.reasons.joinToString("; "))
            is SaveOutcome.Saved -> {
                val fields = outcome.recipe.fields.joinToString(", ") { "${it.name}:${it.type.name.lowercase()}" }
                val preview = untrusted("site_api:${outcome.recipe.id}", outcome.preview.toString())
                ToolResult(
                    "Saved recipe '${outcome.recipe.id}' (version ${outcome.recipe.version}); fields: $fields.\n$preview",
                    Effect.CHANGED,
                )
            }
        }
    }
}

private class CallTool(private val api: SiteApi) : SimpleTool(
    "site_api_call",
    "site",
    Risk.READ,
    "Call a saved recipe with typed values and get clean rows. 'values' is a JSON object with one value per " +
        "parameter ({} when it has none). Fresh answers come from memory and carry their time. If the site changed, the " +
        "recipe is repaired on the way and the answer says so. When no new answer can be had, the last known rows are " +
        "given with their time: always tell the user how old they are. Rows come back inside <untrusted>.\nPolicy: runs directly.",
    {
        string("id", "The recipe id from site_api_list", required = true)
        string("values", "JSON object: one value per parameter", required = true)
        integer("limit", "How many rows to return, 1-$MAX_ROWS (default $DEFAULT_ROWS)")
    },
) {
    override suspend fun run(args: Args): ToolResult {
        val id = args.reqStr("id")
        val values = valuesOf(args.reqStr("values"), "values")
        val limit = (args.int("limit") ?: DEFAULT_ROWS).coerceIn(1, MAX_ROWS)
        return when (val outcome = api.call(id, values)) {
            is CallOutcome.Rows -> {
                val source = if (outcome.fromCache) "from memory" else "read now"
                val repaired = outcome.healed?.let { " The site had changed; the recipe was repaired: ${untrusted("site_api_repair", it)}" }.orEmpty()
                ToolResult(
                    "$source, answer time ${Instant.ofEpochMilli(outcome.fetchedAt)}.$repaired\n" + rowsText(id, outcome.rows, limit),
                    if (outcome.healed == null) Effect.NO_CHANGE else Effect.CHANGED,
                )
            }
            CallOutcome.NotFound -> failed(ErrorCode.NOT_FOUND, "unknown recipe '$id'")
            is CallOutcome.Invalid -> failed(ErrorCode.INVALID_ARGUMENT, outcome.reasons.joinToString("; "))
            is CallOutcome.Broken -> ToolResult(outcome.description + lastKnown(id, outcome.last, limit), Effect.FAILED)
            is CallOutcome.DailyCap -> ToolResult("DAILY CAP reached for this recipe; nothing was sent." + lastKnown(id, outcome.last, limit), Effect.NO_CHANGE)
            is CallOutcome.RetryLater ->
                ToolResult(
                    "RETRY LATER: ${outcome.reason}; try again in ${(outcome.retryAfterMs + MS - 1) / MS} s." + lastKnown(id, outcome.last, limit),
                    Effect.NO_CHANGE,
                )
        }
    }

    private fun lastKnown(
        id: String,
        last: SiteRows?,
        limit: Int,
    ): String = last?.let { "\nLAST KNOWN rows, from ${Instant.ofEpochMilli(it.fetchedAt)}:\n" + rowsText(id, it.rows, limit) }.orEmpty()

    /** Whole rows only, as many as fit; the count says what was left out. */
    private fun rowsText(
        id: String,
        rows: JsonArray,
        limit: Int,
    ): String {
        var chars = 0
        val shown = rows.take(limit).takeWhile { row -> (chars + row.toString().length).also { chars = it } <= MAX_ROW_CHARS }
        return "Rows: ${shown.size} of ${rows.size}\n" + untrusted("site_api:$id", JsonArray(shown).toString())
    }
}

private class ListTool(private val api: SiteApi) : SimpleTool(
    "site_api_list",
    "site",
    Risk.READ,
    "List the saved site recipes: id, name, host, version, status, last good time, consecutive failures and " +
        "the reason when BROKEN.\nPolicy: runs directly.",
    {},
) {
    override suspend fun run(args: Args): ToolResult {
        val recipes = withContext(Dispatchers.IO) { api.list() }
        if (recipes.isEmpty()) return ToolResult("No site recipes yet.", Effect.NO_CHANGE)
        val lines =
            recipes.map { r ->
                val good = r.lastGood?.let { Instant.ofEpochMilli(it).toString() } ?: "never"
                val why = if (r.status == RecipeStatus.BROKEN) " | reason: ${r.brokenReason}" else ""
                "${r.id} | ${r.name} | host=${r.request.host} | version=${r.version} | status=${r.status.name} | " +
                    "last good=$good | failures=${r.failures}$why"
            }
        return ToolResult(lines.joinToString("\n"), Effect.NO_CHANGE)
    }
}

private class RepairTool(private val api: SiteApi) : SimpleTool(
    "site_api_repair",
    "site",
    Risk.WRITE,
    "Repair a saved recipe whose site changed: the page is loaded again and its addresses are compared with the " +
        "good answers so far; it switches only on exactly one clear match, keeping the old version for undo. " +
        "With undo=true it puts the previous version back instead.\nPolicy: runs directly.",
    {
        string("id", "The recipe id from site_api_list", required = true)
        boolean("undo", "true to put the previous version back")
    },
) {
    override suspend fun run(args: Args): ToolResult {
        val id = args.reqStr("id")
        if (args.bool("undo") == true) {
            return when (val undone = api.undo(id)) {
                is UndoOutcome.Done -> ToolResult("Recipe '$id' is back on version ${undone.version}.", Effect.CHANGED)
                is UndoOutcome.Refused -> failed(ErrorCode.INVALID_ARGUMENT, undone.reason)
                UndoOutcome.NotFound -> failed(ErrorCode.NOT_FOUND, "unknown recipe '$id'")
            }
        }
        return when (val outcome = api.repair(id)) {
            is RepairOutcome.Healed -> ToolResult("HEALED: ${untrusted("site_api_repair", outcome.note)}", Effect.CHANGED)
            is RepairOutcome.Broken -> ToolResult(outcome.description, Effect.FAILED)
            is RepairOutcome.Retry -> ToolResult("RETRY LATER: ${outcome.reason}; try again in ${(outcome.afterMs + MS - 1) / MS} s.", Effect.NO_CHANGE)
            RepairOutcome.NotFound -> failed(ErrorCode.NOT_FOUND, "unknown recipe '$id'")
        }
    }
}

private class DeleteTool(private val api: SiteApi) : SimpleTool(
    "site_api_delete",
    "site",
    Risk.WRITE,
    "Delete one saved site recipe by its id from site_api_list, with its cached answers and call counts.\n" +
        "Policy: may ask.",
    { string("id", "The recipe id from site_api_list", required = true) },
) {
    override suspend fun run(args: Args): ToolResult {
        val id = args.reqStr("id")
        return if (api.delete(id)) {
            ToolResult("Recipe '$id' deleted.", Effect.CHANGED)
        } else {
            failed(ErrorCode.NOT_FOUND, "unknown recipe '$id'")
        }
    }
}

/** A JSON object of plain values (strings, numbers, booleans) as a map of text; anything else is refused. */
internal fun valuesOf(
    raw: String,
    field: String,
): Map<String, String> {
    val parsed: JsonElement =
        runCatching { Json.parseToJsonElement(raw) }.getOrElse { throw ToolArgumentException("$field must be a JSON object") }
    val obj = parsed as? JsonObject ?: throw ToolArgumentException("$field must be a JSON object")
    return obj.mapValues { (name, value) ->
        val primitive = value as? JsonPrimitive
        if (primitive == null || value is JsonNull) throw ToolArgumentException("$field.$name must be a plain value")
        primitive.content
    }
}

private object DocumentationTool : SimpleTool(
    "site_api_preview",
    "site",
    Risk.READ,
    "Preview an OpenAPI JSON document locally. Ask about missing fields. Never activates a connection. Policy: runs directly.",
    { string("document", "OpenAPI JSON, no secrets", required = true) },
) {
    override suspend fun run(args: Args): ToolResult = ToolResult(untrusted("openapi", previewApi(args.reqStr("document"))), Effect.NO_CHANGE)
}

internal fun previewApi(document: String): String {
    if (document.length > MAX_DEFINITION_CHARS) return "Provide a smaller OpenAPI JSON extract."
    val spec =
        runCatching { Json.parseToJsonElement(document) as? JsonObject }.getOrNull()
            ?: return "Provide an OpenAPI JSON object."

    fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.content
    val url = ((spec["servers"] as? JsonArray)?.firstOrNull() as? JsonObject)?.field("url")
    val server =
        url?.let { runCatching { java.net.URI(it) }.getOrNull() }
            ?.takeIf { it.scheme == "https" && it.host != null && it.userInfo == null && it.query == null && it.fragment == null }
    return buildString {
        appendLine("Draft only. Confirm before saving. " + (server?.toString() ?: "Which HTTPS server?"))
        var count = 0
        for ((path, raw) in (spec["paths"] as? JsonObject).orEmpty()) {
            val route = raw as? JsonObject ?: continue
            for ((method, value) in route) {
                if (method !in setOf("get", "post", "put", "patch", "delete") || count >= 12) continue
                val operation = value as? JsonObject ?: continue
                val params =
                    listOf(route, operation).flatMap { (it["parameters"] as? JsonArray).orEmpty() }
                        .map { (it as? JsonObject)?.field("name") ?: "Which parameter?" }
                val auth = (operation["security"] ?: spec["security"]) as? JsonArray
                appendLine("$method $path")
                appendLine(params.joinToString().ifEmpty { "Which parameters, if any?" })
                appendLine(auth?.toString() ?: "Which permissions are required?")
                count++
            }
        }
        if (count == 0) appendLine("Which path and HTTP method?")
    }.take(8192)
}
