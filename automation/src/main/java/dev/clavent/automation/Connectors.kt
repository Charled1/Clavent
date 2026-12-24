package dev.clavent.automation

import dev.clavent.mcp.Risk
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.LocalDateTime

/** One deterministic step (ADR-0004): a phone-mcp tool call with literal or variable arguments. */
data class ConnectorStep(
    val tool: String,
    val args: JsonObject = JsonObject(emptyMap()),
    val name: String? = null,
)

/**
 * A deterministic YAML connector (ADR-0004): trigger + steps + variables, run without the model.
 * Steps always go through the same tool dispatch as chat calls, so PolicyEngine still gates them.
 */
data class Connector(
    val name: String,
    val trigger: Trigger,
    val steps: List<ConnectorStep>,
    /** "abort" (default), "continue", or "ask_user" (the user decides per failure). */
    val onError: String = "abort",
    /** Connector to run after this one succeeds (chaining, depth-capped by the engine). */
    val next: String? = null,
    /** The YAML text this connector was parsed from (or the rendered form when built in code). */
    val source: String = "",
)

object ConnectorParser {
    private val TRIGGER_TYPES = setOf("notification", "once", "daily", "manual", "interval")

    fun parse(text: String): Connector {
        val root =
            ConnectorYaml.parse(text) as? YamlValue.Map
                ?: throw ConnectorParseException("connector must be a mapping")
        rejectUnknown(root, setOf("name", "trigger", "steps", "on_error", "next", "on_success"))
        val name = root.reqString("name").trim()
        if (name.isBlank()) throw ConnectorParseException("connector name is blank")
        val trigger = parseTrigger(root.reqMap("trigger"))
        val steps = parseSteps(root)
        val onError = root.optString("on_error") ?: "abort"
        if (onError !in setOf("abort", "continue", "ask_user")) {
            throw ConnectorParseException("on_error must be abort, continue or ask_user (was '$onError')")
        }
        val next = root.optString("next") ?: root.optString("on_success")
        return Connector(name, trigger, steps, onError, next?.takeIf { it.isNotBlank() }, text)
    }

    private fun parseTrigger(map: YamlValue.Map): Trigger {
        rejectUnknown(map, setOf("type", "pkg", "package", "contains", "at", "time", "minutes", "days"))
        val type = map.reqString("type")
        if (type !in TRIGGER_TYPES) throw ConnectorParseException("unknown trigger type '$type'")
        val days =
            (map.entries["days"] as? YamlValue.List)?.items?.map { item ->
                (item as? YamlValue.Scalar)?.text?.toIntOrNull()
                    ?: throw ConnectorParseException("trigger days must be integers")
            }
        return Trigger(
            type = type,
            time = map.optString("time"),
            minutes = map.optString("minutes")?.toIntOrNull() ?: throwIfPresent(map, "minutes"),
            packageName = map.optString("pkg") ?: map.optString("package"),
            contains = map.optString("contains"),
            at = map.optString("at"),
            days = days,
        )
    }

    private fun throwIfPresent(
        map: YamlValue.Map,
        key: String,
    ): Int? = if (map.entries.containsKey(key)) throw ConnectorParseException("trigger $key must be an integer") else null

    private fun parseSteps(root: YamlValue.Map): List<ConnectorStep> {
        val list =
            root.entries["steps"] as? YamlValue.List
                ?: throw ConnectorParseException("connector needs a steps list")
        if (list.items.isEmpty()) throw ConnectorParseException("connector steps are empty")
        return list.items.map { item ->
            val step =
                item as? YamlValue.Map ?: throw ConnectorParseException("each step must be a mapping")
            rejectUnknown(step, setOf("tool", "args", "name"))
            val tool = step.reqString("tool").trim()
            if (tool.isBlank()) throw ConnectorParseException("step tool is blank")
            val args =
                when (val raw = step.entries["args"]) {
                    null -> JsonObject(emptyMap())
                    is YamlValue.Map -> raw.toJsonObject()
                    else -> throw ConnectorParseException("step args must be a mapping")
                }
            ConnectorStep(tool, args, step.optString("name"))
        }
    }

    private fun rejectUnknown(
        map: YamlValue.Map,
        allowed: Set<String>,
    ) {
        val unknown = map.entries.keys - allowed
        if (unknown.isNotEmpty()) throw ConnectorParseException("unknown key(s): ${unknown.joinToString(", ")}")
    }

    private fun YamlValue.Map.reqString(key: String): String =
        (entries[key] as? YamlValue.Scalar)?.text ?: throw ConnectorParseException("'$key' must be a string")

    private fun YamlValue.Map.optString(key: String): String? =
        (entries[key] as? YamlValue.Scalar)?.text

    private fun YamlValue.Map.reqMap(key: String): YamlValue.Map =
        entries[key] as? YamlValue.Map ?: throw ConnectorParseException("'$key' must be a mapping")

    private fun YamlValue.Map.toJsonObject(): JsonObject = buildJsonObject {
        entries.forEach { (key, value) -> put(key, value.toJson()) }
    }

    private fun YamlValue.toJson(): JsonElement =
        when (this) {
            is YamlValue.Scalar ->
                when {
                    text == "null" -> JsonNull
                    text == "true" -> JsonPrimitive(true)
                    text == "false" -> JsonPrimitive(false)
                    text.toLongOrNull() != null -> JsonPrimitive(text.toLong())
                    text.toDoubleOrNull() != null -> JsonPrimitive(text.toDouble())
                    else -> JsonPrimitive(text)
                }
            is YamlValue.Map -> toJsonObject()
            is YamlValue.List -> buildJsonArray { items.forEach { add(it.toJson()) } }
        }
}

/** Files of connector YAML under one directory; invalid files are reported, never silently dropped. */
class ConnectorStore(private val dir: File) {
    var errors: List<String> = emptyList()
        private set

    fun all(): List<Connector> {
        dir.mkdirs()
        val files =
            dir.listFiles { f -> f.isFile && (f.extension == "yaml" || f.extension == "yml") }
                .orEmpty()
                .sortedBy { it.name }
        val found = mutableListOf<Connector>()
        val problems = mutableListOf<String>()
        for (file in files) {
            runCatching { ConnectorParser.parse(file.readText()) }
                .onSuccess { found += it }
                .onFailure { problems += "${file.name}: ${it.message}" }
        }
        errors = problems
        return found.sortedBy { it.name }
    }

    fun byName(name: String): Connector? = all().firstOrNull { it.name == name }

    fun save(connector: Connector): File {
        dir.mkdirs()
        val target = File(dir, slug(connector.name) + ".yaml")
        val text = connector.source.ifBlank { render(connector) }
        val tmp = File(dir, "." + target.name + ".tmp")
        tmp.writeText(text)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }

    fun delete(name: String): Boolean =
        File(dir, slug(name) + ".yaml").delete() || File(dir, slug(name) + ".yml").delete()

    companion object {
        fun slug(name: String): String =
            name.lowercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "connector" }

        /** Renders a connector built in code (parsed ones keep their source text instead). */
        fun render(connector: Connector): String {
            val out = StringBuilder()
            out.append("name: ").append(quote(connector.name)).append('\n')
            val trigger = connector.trigger
            val triggerParts = mutableListOf("type: " + quote(trigger.type))
            trigger.packageName?.let { triggerParts += "pkg: " + quote(it) }
            trigger.contains?.let { triggerParts += "contains: " + quote(it) }
            trigger.at?.let { triggerParts += "at: " + quote(it) }
            trigger.time?.let { triggerParts += "time: " + quote(it) }
            trigger.minutes?.let { triggerParts += "minutes: $it" }
            trigger.days?.let { triggerParts += "days: [" + it.joinToString(", ") + "]" }
            out.append("trigger: {").append(triggerParts.joinToString(", ")).append("}\n")
            out.append("steps:\n")
            for (step in connector.steps) {
                out.append("  - tool: ").append(quote(step.tool)).append('\n')
                step.name?.let { out.append("    name: ").append(quote(it)).append('\n') }
                out.append("    args: ").append(step.args.toString()).append('\n')
            }
            if (connector.onError != "abort") out.append("on_error: ").append(connector.onError).append('\n')
            connector.next?.let { out.append("next: ").append(quote(it)).append('\n') }
            return out.toString()
        }

        private fun quote(s: String): String =
            if (s.matches(Regex("[A-Za-z0-9_./:@%+-]+"))) {
                s
            } else {
                buildString {
                    append('"')
                    for (c in s) {
                        when (c) {
                            '\\' -> append("\\\\")
                            '"' -> append("\\\"")
                            '\n' -> append("\\n")
                            '\t' -> append("\\t")
                            '\r' -> append("\\r")
                            else -> append(c)
                        }
                    }
                    append('"')
                }
            }
    }
}

/** Executes one connector step; the app backs this with the MCP handler so PolicyEngine still gates every call. */
fun interface ConnectorTools {
    suspend fun call(
        tool: String,
        args: JsonObject,
    ): String
}

data class ConnectorRunResult(
    val ok: Boolean,
    val outputs: List<String>,
    val failedStep: Int? = null,
    val error: String? = null,
)

/**
 * The deterministic connector runner (ADR-0004): steps are phone tools with ${var} arguments
 * resolved from the trigger payload and the calendar; no model is involved unless a step is
 * literally the `claude` tool.
 */
class ConnectorEngine(
    val store: ConnectorStore,
    private val tools: ConnectorTools,
    /** Asks the user after a failed step (on_error: ask_user); true continues with the next step. */
    private val onErrorAsk: suspend (String) -> Boolean = { true },
    /** Risk of a tool by name; null means unknown, which the untrusted gate treats as not READ (fail closed). */
    private val toolRisk: (String) -> Risk? = { null },
    /**
     * Asks before a non-READ step whose arguments carry notification text. The runner calls it inside
     * `TaskCalls.AlwaysAsk`, so auto mode, full approval and the quiet window cannot answer in the user's place.
     * False (the default) declines the step.
     */
    private val askUntrustedStep: suspend (String, JsonObject) -> Boolean = { _, _ -> false },
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    @Volatile var onCompleted: (String, RunResult) -> Unit = { _, _ -> }

    private class Signals {
        var notified = false
        var asked = false
        var failed = false
    }

    private val firedOnce = mutableSetOf<String>()
    private val firedDaily = mutableMapOf<String, LocalDate>()

    suspend fun run(
        connector: Connector,
        vars: Map<String, String> = emptyMap(),
        depth: Int = 0,
    ): ConnectorRunResult {
        val signals = Signals()
        val result = runInternal(connector, vars, depth, emptySet(), signals)
        // Never copy notification text, tool outputs or errors into the connector summary.
        val summary = RunResult(result.ok, "", null, signals.notified, signals.asked, signals.failed)
        runCatching { onCompleted(connector.name, summary) }
        return result
    }

    private suspend fun runInternal(
        connector: Connector,
        vars: Map<String, String>,
        depth: Int,
        /** Variables whose text an outsider wrote (a notification's title/body/text); "pkg" is system-provided. */
        untrustedVars: Set<String>,
        signals: Signals,
    ): ConnectorRunResult {
        val current = vars.toMutableMap()
        // Notification text arriving under its usual names stays untrusted even if a caller forgot to flag it.
        val untrusted = (untrustedVars + vars.keys.intersect(NOTIFICATION_TEXT_VARS)).toMutableSet()
        val outputs = mutableListOf<String>()
        for ((index, step) in connector.steps.withIndex()) {
            val carriesUntrusted = referencesUntrusted(step.args, untrusted)
            val outcome = runCatching { dispatch(step, resolveArgs(step.args, current), carriesUntrusted, signals) }
            val text = outcome.getOrNull()
            if (text == null) {
                signals.failed = true
                if (connector.onError == "ask_user") signals.asked = true
                val error = outcome.exceptionOrNull()
                val failure = "step ${index + 1} (${step.tool}) failed: ${error?.message}"
                val continueRun =
                    when (connector.onError) {
                        "continue" -> true
                        "ask_user" -> onErrorAsk("$failure. Continue with the next step?")
                        else -> false
                    }
                if (!continueRun) {
                    return ConnectorRunResult(false, outputs.toList(), index, error?.message)
                }
                outputs += ""
                current["result"] = ""
                untrusted -= "result"
            } else {
                outputs += text
                current["result"] = text
                // A step that consumed notification text hands tainted output to the next step (and a chained one).
                if (carriesUntrusted) untrusted += "result" else untrusted -= "result"
            }
        }
        val next = connector.next
        return when {
            next == null || depth >= MAX_CHAIN_DEPTH -> ConnectorRunResult(true, outputs.toList())
            else ->
                when (val chained = store.byName(next)) {
                    null -> ConnectorRunResult(false, outputs.toList(), null, "next connector not found: $next")
                    else -> {
                        val rest = runInternal(chained, current, depth + 1, untrusted, signals)
                        ConnectorRunResult(rest.ok, outputs + rest.outputs, rest.failedStep, rest.error)
                    }
                }
        }
    }

    /** One step through the tools seam; the untrusted-text gate lives here, before the tool itself runs. */
    private suspend fun dispatch(
        step: ConnectorStep,
        resolved: JsonObject,
        carriesUntrusted: Boolean,
        signals: Signals,
    ): String {
        val risk = toolRisk(step.tool)
        if (carriesUntrusted && risk != Risk.READ) signals.asked = true

        suspend fun call(): String {
            if (step.tool == NOTIFY_USER_TOOL) signals.notified = true
            return tools.call(step.tool, resolved)
        }
        return when {
            !carriesUntrusted || risk == Risk.READ -> call()
            // SENSITIVE already asks in PolicyEngine; AlwaysAsk stops auto/full/quiet from answering it.
            risk == Risk.SENSITIVE -> withContext(TaskCalls.AlwaysAsk()) { call() }
            // WRITE is never asked by PolicyEngine, DANGEROUS never runs, unknown fails closed:
            // ask first (inside AlwaysAsk), and a refusal means the step does not run at all.
            else -> {
                val approved =
                    withContext(TaskCalls.AlwaysAsk()) { askUntrustedStep(step.tool, resolved) }
                if (!approved) error("user declined the step carrying notification text")
                call()
            }
        }
    }

    /** True when any string argument value substitutes a variable currently marked untrusted. */
    private fun referencesUntrusted(
        value: JsonElement,
        untrusted: Set<String>,
    ): Boolean =
        when (value) {
            is JsonObject -> value.values.any { referencesUntrusted(it, untrusted) }
            is JsonArray -> value.any { referencesUntrusted(it, untrusted) }
            is JsonPrimitive ->
                value.isString && VAR_REGEX.findAll(value.content).any { it.groupValues[1].trim() in untrusted }
            else -> false
        }

    /** Notification arrivals: matching connectors run with pkg/title/body variables. */
    suspend fun onNotification(entry: NotificationEntry) {
        val vars =
            mapOf(
                "pkg" to (entry.packageName ?: ""),
                "title" to entry.title,
                "body" to entry.text,
                "text" to entry.text,
            )
        store.all()
            .filter { it.trigger.type == "notification" && matches(it.trigger, entry) }
            .forEach { run(it, vars) }
    }

    /** The scheduler tick (the task loop calls this): "once" and "daily" triggers fire here. */
    suspend fun onTick(now: LocalDateTime) {
        for (connector in store.all()) {
            when (connector.trigger.type) {
                "once" -> {
                    val at = Trigger.parseAt(connector.trigger.at) ?: continue
                    if (!now.isBefore(at) && firedOnce.add(connector.name + "@" + connector.trigger.at)) {
                        run(connector, mapOf("date" to now.toLocalDate().toString()))
                    }
                }
                "daily" -> {
                    // Late-tolerant (perf/keepalive-idle): the idle-quiet scheduler may sleep through the
                    // exact minute, so the first tick at/after today's time fires (once per day).
                    val parts =
                        connector.trigger.time?.split(":")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }
                    val at =
                        parts?.let { runCatching { now.toLocalDate().atTime(it[0], it[1]) }.getOrNull() }
                            ?: LocalDateTime.MAX
                    if (!now.isBefore(at) && firedDaily[connector.name] != now.toLocalDate()) {
                        firedDaily[connector.name] = now.toLocalDate()
                        run(connector, mapOf("date" to now.toLocalDate().toString()))
                    }
                }
            }
        }
    }

    private fun matches(
        trigger: Trigger,
        entry: NotificationEntry,
    ): Boolean {
        val pkg = trigger.packageName
        val contains = trigger.contains
        return (pkg.isNullOrBlank() || pkg == entry.packageName) &&
            (contains.isNullOrBlank() || "${entry.title} ${entry.text}".contains(contains, ignoreCase = true))
    }

    private fun resolveArgs(
        args: JsonObject,
        vars: Map<String, String>,
    ): JsonObject =
        buildJsonObject {
            args.forEach { (key, value) -> put(key, resolveValue(value, vars)) }
        }

    private fun resolveValue(
        value: JsonElement,
        vars: Map<String, String>,
    ): JsonElement =
        when (value) {
            is JsonObject -> resolveArgs(value, vars)
            is JsonArray -> buildJsonArray { value.forEach { add(resolveValue(it, vars)) } }
            is JsonPrimitive ->
                if (value.isString) {
                    JsonPrimitive(VAR_REGEX.replace(value.content) { match -> resolveVar(match.groupValues[1].trim(), vars) })
                } else {
                    value
                }
            else -> value
        }

    private fun resolveVar(
        expr: String,
        vars: Map<String, String>,
    ): String {
        val date = DATE_VAR.matchEntire(expr)
        if (date != null) {
            val amount = date.groupValues[2].toLong()
            val base = today()
            val shifted =
                when (date.groupValues[3]) {
                    "w" -> if (date.groupValues[1] == "-") base.minusWeeks(amount) else base.plusWeeks(amount)
                    else -> if (date.groupValues[1] == "-") base.minusDays(amount) else base.plusDays(amount)
                }
            return shifted.toString()
        }
        if (expr == "date") return today().toString()
        return vars[expr] ?: throw IllegalArgumentException("unknown connector variable: \${$expr}")
    }

    private companion object {
        /** Notification fields a sender writes; "pkg" comes from the system and stays trusted. */
        val NOTIFICATION_TEXT_VARS = setOf("title", "body", "text")
        const val MAX_CHAIN_DEPTH = 8

        // [$] classes, not \$ escapes: Android's ICU regex engine rejects/misreads \$ (device crash, 2026-12-11).
        val VAR_REGEX = Regex("""[$][{]([^}]+)[}]""")
        val DATE_VAR = Regex("""date([+-])(\d+)([dw])""")
    }
}

private val SCHEDULED_CONNECTOR_TYPES = setOf("once", "daily")

/** Whether any connector needs the scheduler tick at all (a "once" or "daily" trigger exists). */
fun ConnectorEngine.hasScheduled(): Boolean = store.all().any { it.trigger.type in SCHEDULED_CONNECTOR_TYPES }
