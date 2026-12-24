package dev.clavent.memory

/**
 * Vectors of the saved memories, in RAM only. Without it every message sent every memory to the embedding provider
 * again. It holds just the memories of the latest call, so a forgotten memory leaves with the next message.
 */
class EmbeddingCache {
    private val held = HashMap<String, FloatArray>()
    private var heldModel = ""

    /** Vectors for [texts] (the query first, never cached, then the memories); null when [embed] fails. */
    suspend fun vectors(
        model: String,
        texts: List<String>,
        embed: suspend (List<String>) -> List<List<Double>>?,
    ): List<List<Double>>? {
        val memories = texts.drop(1)
        val known =
            synchronized(held) {
                if (heldModel != model) held.clear()
                held.filterKeys(memories::contains)
            }
        val missing = memories.distinct().filterNot(known::containsKey)
        val fresh = embed(texts.take(1) + missing)
        if (fresh == null || fresh.size != missing.size + 1) return null
        val all = known + missing.zip(fresh.drop(1).map { v -> FloatArray(v.size) { v[it].toFloat() } })
        synchronized(held) {
            heldModel = model
            held.clear()
            held.putAll(all)
        }
        return listOf(fresh.first()) + memories.map { text -> all.getValue(text).map(Float::toDouble) }
    }
}
