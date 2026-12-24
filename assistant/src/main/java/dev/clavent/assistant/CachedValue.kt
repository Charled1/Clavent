package dev.clavent.assistant

/** [read] at most once per [ttlMs]; the suggestion rules ask on every notification, the answer changes rarely. */
class CachedValue<T>(private val ttlMs: Long, private val clock: () -> Long, private val read: () -> T) {
    private var value: T? = null
    private var at = Long.MIN_VALUE

    @Synchronized
    fun get(): T {
        val now = clock()
        @Suppress("UNCHECKED_CAST")
        if (at != Long.MIN_VALUE && now - at < ttlMs) return value as T
        return read().also {
            value = it
            at = now
        }
    }

    /** The next [get] reads again. */
    @Synchronized
    fun invalidate() {
        at = Long.MIN_VALUE
    }
}
