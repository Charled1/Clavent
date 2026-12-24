package dev.clavent.memory

import kotlin.math.sqrt

/**
 * ROADMAP 3b-3: remote embedding recall for the learning memory. Pure ranking only — vectors in, ranked
 * records out, under the same caps as the local keyword recall. The texts that may leave the phone are
 * prepared here once: a secret-like record is excluded outright (never sent, not even redacted), and a
 * secret inside the query itself is replaced by the shared redaction mask.
 */
object EmbeddingRecall {
    /** How long a remote embedding round-trip may take before the local recall takes over. */
    const val TIMEOUT_MS = 4_000L

    private const val MIN_SCORE = 0.25
    private const val NEAR_BEST = 0.8

    /** The query and the records being embedded: [texts] is the query first, then the records in order. */
    data class Prepared(
        val query: String,
        val memories: List<UserMemory>,
        val texts: List<String>,
    )

    /** What may be sent for embedding: the redacted query plus every non-secret record, in store order. */
    fun prepare(
        query: String,
        memories: List<UserMemory>,
    ): Prepared {
        val eligible = memories.filter { MemoryContentPolicy.findSecret(it.text) == null }
        val cleanQuery = MemoryContentPolicy.redact(query)
        return Prepared(cleanQuery, eligible, listOf(cleanQuery) + eligible.map { it.text })
    }

    /**
     * The records ranked by cosine similarity to the query vector (first of [vectors], aligned with
     * [Prepared.texts]) under the local recall's item and character caps. Any two sentences score a little above
     * zero, so a match must be close in itself and close to the best one; memories that go with every message
     * join them.
     */
    fun select(
        prepared: Prepared,
        vectors: List<List<Double>>,
    ): List<UserMemory> {
        if (vectors.size != prepared.texts.size || vectors.isEmpty()) return emptyList()
        val queryVector = vectors.first()
        val scored = prepared.memories.mapIndexed { index, memory -> memory to cosine(queryVector, vectors[index + 1]) }
        val floor = maxOf(MIN_SCORE, (scored.maxOfOrNull { it.second } ?: 0.0) * NEAR_BEST)
        val ranked =
            scored
                .filter { it.second >= floor }
                .sortedWith(
                    compareByDescending<Pair<UserMemory, Double>> { it.second }
                        .thenByDescending { it.first.updatedAt },
                ).map { it.first }
        return if (ranked.isEmpty()) emptyList() else MemoryRecall.fit(prepared.memories, planningContext(prepared.query, ranked))
    }

    /** Cosine similarity; mismatched or zero vectors score 0 (never a match). */
    fun cosine(
        left: List<Double>,
        right: List<Double>,
    ): Double {
        if (left.isEmpty() || left.size != right.size) return 0.0
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        for (index in left.indices) {
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }
        val denominator = sqrt(leftNorm) * sqrt(rightNorm)
        return if (denominator == 0.0) 0.0 else dot / denominator
    }
}
