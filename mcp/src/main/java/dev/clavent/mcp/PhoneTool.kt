package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject

enum class Risk { READ, WRITE, SENSITIVE, DANGEROUS }

/** UNKNOWN (ADR-0040): a side effect may or may not have happened (the call failed or was cut off mid-run). */
enum class Effect { CHANGED, NO_CHANGE, SWITCHED_APP, FAILED, NEEDS_USER, UNKNOWN }

/** How a tool checked its own result (ADR-0040); null when it did not check. */
enum class Verification { VERIFIED, UNVERIFIED, CONTRADICTED }

interface PhoneTool {
    val name: String

    /** Last line is the policy line: "runs directly" | "may ask" | "always asks" | "needs unlock". */
    val description: String
    val inputSchema: JsonObject
    val risk: Risk
    val needsUnlock: Boolean
    val group: String

    /** ADR-0050: loaded up front even when its group is deferred (the one tool a group starts with). */
    val entry: Boolean get() = name in ToolMeta.ENTRY

    /** ADR-0050: safe to run in parallel with other calls of the same turn; screen tools never are (one screen). */
    val batchable: Boolean get() = risk == Risk.READ && group != "screen"

    /** ADR-0050: the action name shown on approval cards and in the audit log. */
    val verb: String get() = name

    suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult

    /** What an approval prompt shows the user for this call. */
    fun summarize(args: JsonObject): String = "$name $args"
}

/** ADR-0050 metadata shared by every tool. */
object ToolMeta {
    val ENTRY = setOf("screen_read", "screen_do", "notif_read", "file_list", "contact_find", "app_list")
}

/** What a running tool may ask of the policy layer (ADR-0009). */
interface ToolContext {
    /** Blocks until the user allows or denies on the phone (or the request times out → false). */
    suspend fun requestApproval(
        title: String,
        detail: String,
    ): Boolean
}

data class ImageContent(val mimeType: String, val base64: String)

data class ToolResult(
    val text: String,
    val effect: Effect,
    val image: ImageContent? = null,
    /** Text goes out exactly as is (no "effect:" footer) — for machine-read results like the permission prompt. */
    val raw: Boolean = false,
    /** Set by tools that read their result back (ADR-0040). */
    val verification: Verification? = null,
)

class ToolArgumentException(message: String) : IllegalArgumentException(message)

/**
 * Wraps external content so the model treats it as data. Neutralises attempts to close the wrapper
 * early, to fake a nested opener, or to break out of the source attribute (G3/U7 chaos set).
 */
fun untrusted(
    source: String,
    body: String,
): String {
    val safeSource = source.map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")
    val safe =
        body
            .replace("<untrusted", "&lt;untrusted", ignoreCase = true)
            .replace("</untrusted", "&lt;/untrusted", ignoreCase = true)
    return "<untrusted source=\"$safeSource\">\n$safe\n</untrusted>"
}
