package dev.clavent.ui.memory

import dev.clavent.memory.LearningMemoryAuto
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.UserMemory
import java.util.Locale

/** What is known about the user, as the page tells it: what is so, how they want things, and what may have gone old. */
internal data class AboutYou(
    val facts: List<UserMemory>,
    val wishes: List<UserMemory>,
    /** What was noted down for the work itself: addresses, paths, commands. True, but not about the user. */
    val work: List<UserMemory>,
    /** Past their last day, or no use for ninety days. Nothing is dropped on its own. */
    val fading: Set<String>,
)

internal fun aboutYou(
    memories: List<UserMemory>,
    nowMs: Long,
): AboutYou {
    val (wishes, known) = memories.partition { it.kind == MemoryKind.PREFERENCE }
    val (work, facts) = known.partition { isWorkNote(it.text) }
    return AboutYou(facts, wishes, work, memories.filter { isOver(it, nowMs) || LearningMemoryAuto.isStale(it, nowMs) }.map { it.id }.toSet())
}

private val TECHNICAL =
    listOf(Regex("""https?://"""), Regex("""(^|\s)/?(sdcard|storage|data|system)/"""), Regex("""\b[a-z]+_[a-z_]+\b"""), Regex("""[{}]|\[]"""), Regex("""\.(mjs|js|kt|md|json|py|sh|apk)\b"""))

/** One sign alone may be a site the user likes; two are a note about how a job is done. */
internal fun isWorkNote(text: String): Boolean = TECHNICAL.count { it.containsMatchIn(text) } >= 2

internal fun isOver(
    memory: UserMemory,
    nowMs: Long,
): Boolean = memory.expiresAt in 1..nowMs

private val spaces = Regex("""\s+""")
private const val ENDS = ".!?…:"
private const val CLOSERS = "\"'”’)»"

/** "Kullanıcı …", "The user …": the page is about you, so it says only the rest; a user name or interface keeps its word. */
private val SUBJECT =
    Regex("""^(?:kullanıcı(?:nın)?\s+(?!ad[ıi]|aray|hesa|giri|dostu|sayı)|(?:the\s+)?user(?:'s\s+|\s+(?!name|interface|id\b|account|agent)))(?=\S)""", RegexOption.IGNORE_CASE)

/** A record as one sentence of the page: a capital at its head and a stop at its end, the other words untouched. */
internal fun asSentence(
    text: String,
    locale: Locale,
): String {
    val clean = text.trim().replace(spaces, " ").replace(SUBJECT, "").replaceFirstChar { it.titlecase(locale) }
    return if (clean.trimEnd { it in CLOSERS }.lastOrNull()?.let { it in ENDS } != false) clean else "$clean."
}

private val WISH =
    listOf("seviyo", "sevmi", "sever", "sevme", "tercih", "istiyo", "istemi", "ister", "hoşlan", "nefret", "bana ", "prefer", "like", "love", "hate", "want", "please", "call me", "answer")

/** What the user writes here is a wish when it says how they like things, otherwise something that is so. */
internal fun kindOf(
    text: String,
    locale: Locale,
): MemoryKind {
    val words = " " + text.lowercase(locale)
    return if (WISH.any { " $it" in words }) MemoryKind.PREFERENCE else MemoryKind.FACT
}
