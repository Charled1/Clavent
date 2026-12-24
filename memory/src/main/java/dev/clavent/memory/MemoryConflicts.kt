package dev.clavent.memory

/** Half of the subject words in common: close enough to ask whether one replaces the other. */
private const val SIMILAR = 0.5
private const val MAX_SIMILAR = 3

/** Whether [existing] already says this, in the same words. */
internal fun knownAlready(
    candidate: MemoryCandidate,
    existing: List<UserMemory>,
): UserMemory? = existing.getOrNull(knownAlready(candidate.text, existing.map { it.text }))

internal fun knownAlready(
    text: String,
    existing: List<String>,
): Int = existing.indexOfFirst { memoryTokens(it) == memoryTokens(text) }

/** The record [candidate] updates: the one the model pointed at, the same one with another number, or a twin. */
internal fun replacedBy(
    candidate: MemoryCandidate,
    existing: List<UserMemory>,
): UserMemory? =
    existing.firstOrNull { candidate.replacesId.isNotEmpty() && it.id == candidate.replacesId }
        ?: existing.firstOrNull { onlyNumbersDiffer(it.text, candidate.text) }
        ?: LearningMemoryAuto.findMergeTarget(candidate, existing)

/**
 * Whether [candidate] may replace [target] without asking. Never what the user wrote; and a near twin that says
 * one thing differently ("pazartesi…" / "çarşamba…") may be a second fact, so only the user can tell.
 */
internal fun mayReplaceSilently(
    candidate: MemoryCandidate,
    target: UserMemory?,
): Boolean {
    if (target == null) return true
    val old = memoryTokens(target.text)
    val new = memoryTokens(candidate.text)
    val clear = candidate.replacesId == target.id || onlyNumbersDiffer(target.text, candidate.text)
    return target.provenance != MemoryProvenance.USER && (clear || new.containsAll(old) || old.containsAll(new))
}

/** Saved memories about the same thing as [text], closest first (at most [MAX_SIMILAR]). */
fun similarTo(
    text: String,
    existing: List<UserMemory>,
): List<UserMemory> =
    existing.map { it to topicOverlap(it.text, text) }.filter { it.second >= SIMILAR }
        .sortedByDescending { it.second }.take(MAX_SIMILAR).map { it.first }
