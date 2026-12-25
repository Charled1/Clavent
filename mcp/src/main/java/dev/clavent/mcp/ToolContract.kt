package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/**
 * ADR-0047: one fixed set of error codes. A failed result starts with `CODE: `, so the model can tell "not there" from
 * "not allowed" from "try later" without reading prose.
 */
enum class ErrorCode {
    NOT_FOUND,
    ALREADY_EXISTS,
    ALREADY_CLOSED,
    NOT_CANCELLABLE,
    REAL_NOT_PAPER,
    REFUSED,
    NO_PERMISSION,
    LOCKED,
    NEEDS_USER,
    INVALID_ARGUMENT,
    NO_CHANGE,
    UNAVAILABLE,
    CLOUDFLARE_BLOCKED,
    FAILED,
}

fun failed(
    code: ErrorCode,
    message: String,
): ToolResult = ToolResult("${code.name}: $message", Effect.FAILED)

/**
 * ADR-0047: a tool that can say what a call would do without doing it. phone-mcp adds `dry_run` to its schema; a dry
 * run never runs the tool and asks nothing (it changes nothing), but a hardline tool still refuses it.
 * Kept apart from [PhoneTool] so the tool interface itself does not change.
 */
interface DryRunnable {
    suspend fun preview(args: JsonObject): String
}

object DryRun {
    const val FIELD = "dry_run"

    fun schema(tool: PhoneTool): JsonObject {
        if (tool !is DryRunnable) return tool.inputSchema
        val props = tool.inputSchema["properties"]?.jsonObject ?: JsonObject(emptyMap())
        return JsonObject(
            tool.inputSchema +
                (
                    "properties" to
                        buildJsonObject {
                            props.forEach { (k, v) -> put(k, v) }
                            putJsonObject(FIELD) {
                                put("type", "boolean")
                                put("description", "Only say what would happen; change nothing and ask nothing")
                            }
                        }
                ),
        )
    }

    fun requested(args: JsonObject): Boolean = (args[FIELD] as? JsonPrimitive)?.booleanOrNull == true

    fun strip(args: JsonObject) = JsonObject(args - FIELD)

    fun result(preview: String) = ToolResult("DRY RUN (nothing changed): $preview", Effect.NO_CHANGE)
}

/**
 * ADR-0047: undo tokens. A reversible write records its inverse call here and returns the token; `undo` runs the inverse
 * through the same policy. Memory only (a restart drops them on purpose: an old token must not hit changed data);
 * single use; 30 minutes.
 */
class UndoLedger(internal val clock: () -> Long = System::currentTimeMillis) {
    internal data class Entry(val tool: String, val args: JsonObject, val at: Long)

    internal val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun issue(
        tool: String,
        args: JsonObject,
    ): String {
        val now = clock()
        entries.entries.removeAll { now - it.value.at > TTL_MS }
        val token = "u-" + UUID.randomUUID().toString().replace("-", "").take(8)
        entries[token] = Entry(tool, args, now)
        return token
    }

    @Synchronized
    fun take(token: String): Pair<String, JsonObject>? {
        val e = entries.remove(token) ?: return null
        return if (clock() - e.at > TTL_MS) null else e.tool to e.args
    }

    companion object {
        const val TTL_MS = 30 * 60_000L

        /** The process-wide ledger the tools write to. */
        val shared = UndoLedger()

        fun line(token: String) = "\nUndo: undo token=$token (within 30 min)"
    }
}

/** `undo token=u-…`: runs the inverse of a recent write through phone-mcp, so the policy meets it like any call. */
class UndoTool(
    private val ledger: UndoLedger,
    private val dispatch: suspend (String, JsonObject) -> ToolResult,
) : SimpleTool(
        "undo",
        "system",
        Risk.WRITE,
        "Undo a recent write by the token its result gave (undo token=u-…), within 30 minutes, once. The undo meets the " +
            "same approval as the original kind of action. SMS, calls and real futures orders give no token.\nPolicy: may ask.",
        { string("token", "Token from the result, e.g. u-1a2b3c4d", required = true) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val token = args.str("token")?.trim().orEmpty()
        val (tool, inverse) = ledger.take(token) ?: return failed(ErrorCode.NOT_FOUND, "no undo token $token (used, older than 30 min, or the app restarted)")
        return dispatch(tool, inverse)
    }
}

/** One live undo entry as the "Ne yaptım?" bulk picker sees it: token, inverse tool, the tool that ran, when. */
data class UndoEntry(
    val token: String,
    val tool: String,
    val origin: String,
    val at: Long,
)

/** The ledger's live entries, oldest first, without consuming any; expired ones are purged first. */
fun UndoLedger.snapshot(): List<UndoEntry> =
    synchronized(this) {
        val now = clock()
        entries.entries.removeAll { now - it.value.at > UndoLedger.TTL_MS }
        entries.map { (token, e) -> UndoEntry(token, e.tool, BulkUndo.originOf(e.tool), e.at) }
    }

/** ADR-0047 bulk undo over [UndoLedger]: each token still runs its inverse through the policy via `undo`. */
object BulkUndo {
    /** Money tools that move real money (the MoneyActions list, mirrored: :mcp has no :policy dependency). */
    private val MONEY_TOOLS =
        setOf(
            "futures_action_propose",
            "futures_order",
            "futures_order_cancel",
            "futures_order_close",
            "futures_order_modify",
            "futures_order_place",
            "futures_propose",
            "futures_stop_propose",
            "spot_order",
            "spot_order_place",
            "checkout",
            "money_transfer",
            "pay",
            "payment",
            "purchase",
            "transfer",
        )

    /** A sent message or call can never be taken back; these tools issue no undo token (ADR-0047). */
    private val MESSAGE_TOOLS = setOf("sms_send", "notif_reply")

    /** The tool that ran, from the inverse a ledger entry holds (`file_restore` undoes a `file_delete`). */
    fun originOf(tool: String): String = if (bare(tool) == "file_restore") "file_delete" else bare(tool)

    /** True when [tool] can never be undone (real money moved, a message already sent, a call made). */
    fun isIrreversible(tool: String): Boolean {
        val t = bare(tool)
        return t in MONEY_TOOLS || t in MESSAGE_TOOLS || t.startsWith("futures_order") || t.startsWith("sms_")
    }

    /** The entries a bulk undo may offer: irreversible ones are excluded before the user ever sees a checkbox. */
    fun selectable(entries: List<UndoEntry>): List<UndoEntry> {
        return entries.filter { !isIrreversible(it.origin) && !isIrreversible(it.tool) }
    }

    /**
     * Undoes [entries] one by one through the `undo` tool ([call] is the phone-mcp dispatch, policy included) and
     * aggregates a per-item verdict. An irreversible entry is failed locally, without any dispatch.
     */
    suspend fun undoAll(
        entries: List<UndoEntry>,
        call: suspend (String, JsonObject) -> ToolResult,
    ): BulkUndoResult =
        BulkUndoResult(
            entries.map { entry ->
                if (isIrreversible(entry.origin) || isIrreversible(entry.tool)) {
                    BulkUndoItem(entry.token, entry.origin, false, "irreversible: ${entry.origin} cannot be undone")
                } else {
                    val r = call("undo", buildJsonObject { put("token", entry.token) })
                    BulkUndoItem(entry.token, entry.origin, r.effect == Effect.CHANGED, r.text.lineSequence().first())
                }
            },
        )

    private fun bare(tool: String): String = tool.substringAfterLast("__").lowercase().removePrefix("dsh_")
}

/** One bulk-undo verdict: undone, or not — with the first line of the tool's own answer as the reason. */
data class BulkUndoItem(
    val token: String,
    val origin: String,
    val undone: Boolean,
    val detail: String,
)

/** The per-item verdicts of one bulk undo, in the order the entries were given. */
data class BulkUndoResult(val items: List<BulkUndoItem>) {
    val undoneCount: Int get() = items.count { it.undone }
    val failedCount: Int get() = items.size - undoneCount
}
