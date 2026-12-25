package dev.clavent.mcp

/**
 * Audit C.12 KPI: how many tool results claimed a change, and how many of those carried proof (ADR-0040). Read from
 * the `effect: X[, verification: Y]` footer McpHandler puts on the last line of every phone tool result.
 */
data class ClaimCounts(
    val changed: Int,
    val verified: Int,
    val unverified: Int,
    val contradicted: Int,
    val unknown: Int,
)

private val FOOTER = Regex("^effect: ([A-Z_]+)(?:, verification: ([A-Z]+))?$")

fun resultEffect(text: String): String? = FOOTER.matchEntire(text.trimEnd().substringAfterLast('\n'))?.groupValues?.get(1)

/** Explicit uncertainty only. Older tools without a read-back leave verification absent. */
fun resultNeedsCheck(text: String): Boolean {
    val footer = FOOTER.matchEntire(text.trimEnd().substringAfterLast('\n')) ?: return false
    val (effect, verification) = footer.destructured
    return effect == Effect.UNKNOWN.name ||
        (
            (effect == Effect.CHANGED.name || effect == Effect.SWITCHED_APP.name) &&
                (verification == Verification.CONTRADICTED.name || verification == Verification.UNVERIFIED.name)
        )
}

/**
 * How the agent answered for its own result when it closed the task (ADR-0082). The engine lets a closing through only
 * after every action in doubt was looked at again, or with what could not be confirmed said in plain words.
 */
data class SelfCheck(val unconfirmed: String?)

private const val CHECK_CONFIRMED = "self-check: confirmed"
private const val CHECK_UNCONFIRMED = "self-check: unconfirmed: "

/** The last line the engine (plugin-guard task-done.js) puts on a closing that answered for a doubt; else null. */
private fun selfCheckOf(text: String): SelfCheck? {
    val last = text.trimEnd().substringAfterLast('\n')
    return when {
        last == CHECK_CONFIRMED -> SelfCheck(null)
        last.startsWith(CHECK_UNCONFIRMED) -> SelfCheck(last.removePrefix(CHECK_UNCONFIRMED))
        else -> null
    }
}

/** A later successful attempt of the same tool can recover a failure. An unrelated
 * read cannot, and no later attempt rules out an earlier uncertain side effect.
 * A reading of the engine's own that failed changed nothing: any later reading that worked was the way around it.
 * Only the agent's own check, held to the same evidence by the engine, settles both. */
class ToolEvidence {
    private var uncertain = false
    private val failures = mutableSetOf<String>()
    private var closed = false

    /** The agent's answer, as long as nothing happened after it. */
    var selfCheck: SelfCheck? = null
        private set

    /** A call whose result never arrived: it may have happened. */
    fun recordMissing() {
        uncertain = true
    }

    fun record(
        name: String,
        text: String,
        isError: Boolean,
    ) {
        if (name == TASK_DONE && !isError) close(selfCheckOf(text))
        // The agent's own bookkeeping touches nothing outside: a refused task_done is no reason to check the phone.
        if (name in BOOKKEEPING) return
        val effect = resultEffect(text)
        // The engine runs nothing after the closing: its refusal of such a call changed nothing.
        if (closed && isError && effect == null) return
        selfCheck = null
        if (resultNeedsCheck(text)) uncertain = true
        if (isError || effect == Effect.FAILED.name || effect == Effect.NEEDS_USER.name) {
            failures.add(name)
        } else if (name.isNotBlank() && text.isNotBlank()) {
            failures.remove(name)
            if (name in READS || effect == Effect.NO_CHANGE.name) failures.removeAll(READS)
        }
    }

    private fun close(answer: SelfCheck?) {
        closed = true
        if (answer == null) return
        selfCheck = answer
        failures.clear()
        uncertain = answer.unconfirmed != null
    }

    val needsCheck: Boolean get() = uncertain || failures.isNotEmpty()

    private companion object {
        const val TASK_DONE = "task_done"
        val READS = setOf("read", "read_image", "glob", "grep", "web_search", "web_fetch", "load_tools")
        val BOOKKEEPING = setOf("todo_write", TASK_DONE, "task_abort")
    }
}

fun claimCounts(results: List<String>): ClaimCounts {
    var changed = 0
    var verified = 0
    var unverified = 0
    var contradicted = 0
    var unknown = 0
    for (r in results) {
        val m = FOOTER.matchEntire(r.trimEnd().substringAfterLast('\n')) ?: continue
        when (m.groupValues[1]) {
            Effect.CHANGED.name, Effect.SWITCHED_APP.name -> {
                changed++
                when (m.groupValues[2]) {
                    Verification.VERIFIED.name -> verified++
                    Verification.CONTRADICTED.name -> contradicted++
                    else -> unverified++
                }
            }
            Effect.UNKNOWN.name -> {
                unknown++
                if (m.groupValues[2] == Verification.CONTRADICTED.name) contradicted++
            }
        }
    }
    return ClaimCounts(changed, verified, unverified, contradicted, unknown)
}

/** A tool result cut to [max] for the chat, keeping its effect footer so the claim can still be counted. */
fun clipToolResult(
    text: String,
    max: Int,
): String {
    if (text.length <= max) return text
    val last = text.substringAfterLast('\n')
    if (!FOOTER.matches(last) || last.length + 2 >= max) return text.take(max)
    return text.take(max - last.length - 2) + "\n\n" + last
}
