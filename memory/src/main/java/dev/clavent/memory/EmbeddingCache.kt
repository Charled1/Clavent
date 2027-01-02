package dev.clavent.memory

/**
 * Vectors of the saved memories, in RAM only. Without it every message sent every memory to the embedding provider
 * again. It holds just the memories of the latest call, so a forgotten memory leaves with the next message.
 */
class EmbeddingCache {
    private val held = HashMap<String, FloatArray>()
    private var heldModel = ""
    private var epoch = 0L
    private var last: Pair<List<String>, List<List<Double>>>? = null
    private var at = 0L

    fun release(): Int =
        synchronized(held) {
            val count = held.size + if (last != null) 1 else 0
            epoch++
            held.clear()
            heldModel = ""
            last = null
            count
        }

    /** Vectors for [texts] (the query first, then the memories); null when [embed] fails. */
    suspend fun vectors(
        model: String,
        texts: List<String>,
        embed: suspend (List<String>) -> List<List<Double>>?,
    ): List<List<Double>>? {
        val memories = texts.drop(1)
        val token: Long
        val known =
            synchronized(held) {
                if (heldModel != model) release()
                if (last?.first == texts && System.nanoTime() - at in 0 until 15_000_000_000L) return last!!.second
                token = ++epoch
                last = null
                held.filterKeys(memories::contains)
            }
        val missing = memories.distinct().filterNot(known::containsKey)
        val fresh = embed(texts.take(1) + missing)
        if (fresh == null || fresh.size != missing.size + 1) return null
        val all = known + missing.zip(fresh.drop(1).map { v -> FloatArray(v.size) { v[it].toFloat() } })
        val result = listOf(fresh.first()) + memories.map { text -> all.getValue(text).map(Float::toDouble) }
        synchronized(held) {
            if (token != epoch) return null
            heldModel = model
            held.clear()
            held.putAll(all)
            last = texts.toList() to result
            at = System.nanoTime()
        }
        return result
    }
}
