package dev.clavent.ui.memory

import dev.clavent.memory.LearningMemoryAuto
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.UserMemory
import java.util.Locale

/** What is known about the user, as the page tells it: what is so, how they want things, and what may have gone old. */
internal data class AboutYou(
    val facts: List<UserMemory>,
    val wishes: List<UserMemory>,
    /** Past their last day, or no use for ninety days. Nothing is dropped on its own. */
    val fading: Set<String>,
)

internal fun aboutYou(
    memories: List<UserMemory>,
    nowMs: Long,
): AboutYou {
    val (wishes, facts) = memories.partition { it.kind == MemoryKind.PREFERENCE }
    return AboutYou(facts, wishes, memories.filter { isOver(it, nowMs) || LearningMemoryAuto.isStale(it, nowMs) }.map { it.id }.toSet())
}

internal fun isOver(
    memory: UserMemory,
    nowMs: Long,
): Boolean = memory.expiresAt in 1..nowMs

private val spaces = Regex("""\s+""")
private const val ENDS = ".!?…:"
private const val CLOSERS = "\"'”’)»"

/** A record as one sentence of the page: a capital at its head and a stop at its end, the words untouched. */
internal fun asSentence(
    text: String,
    locale: Locale,
): String {
    val clean = text.trim().replace(spaces, " ").replaceFirstChar { it.titlecase(locale) }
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
