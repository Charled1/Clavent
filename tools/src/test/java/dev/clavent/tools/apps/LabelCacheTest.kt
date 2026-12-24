package dev.clavent.tools.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Perf item 8: package labels are cached LRU-style with a TTL and explicit invalidation. */
class LabelCacheTest {
    private var now = 1_000L
    private var loads = 0

    private fun currentNow(): Long = now

    private fun cache(
        maxSize: Int = 8,
        ttlMs: Long = 100L,
    ): LabelCache {
        return LabelCache(maxSize = maxSize, ttlMs = ttlMs, nowMs = ::currentNow)
    }

    private fun loader(label: String?): () -> String? {
        return {
            loads++
            label
        }
    }

    @Test fun `miss loads once and hit reuses`() {
        val cache = cache()
        assertEquals("Alpha", cache.get("com.a", loader("Alpha")))
        assertEquals("Alpha", cache.get("com.a", loader("Alpha")))
        assertEquals(1, loads)
        assertEquals(1, cache.size())
    }

    @Test fun `least recently used entry is evicted past capacity`() {
        val cache = cache(maxSize = 2)
        cache.get("com.a", loader("A"))
        cache.get("com.b", loader("B"))
        cache.get("com.a", loader("A")) // touch A: B is now least recently used
        cache.get("com.c", loader("C"))
        assertEquals(2, cache.size())
        val before = loads
        assertEquals("A", cache.get("com.a", loader("A")))
        assertEquals(before, loads)
        assertEquals("B", cache.get("com.b", loader("B")))
        assertEquals(before + 1, loads)
    }

    @Test fun `entries expire after the ttl`() {
        val cache = cache(ttlMs = 100L)
        assertEquals("Alpha", cache.get("com.a", loader("Alpha")))
        now += 50
        assertEquals("Alpha", cache.get("com.a", loader("Alpha")))
        assertEquals(1, loads)
        now += 60
        assertEquals("Alpha", cache.get("com.a", loader("Alpha")))
        assertEquals(2, loads)
    }

    @Test fun `invalidate drops one package only`() {
        val cache = cache()
        cache.get("com.a", loader("A"))
        cache.get("com.b", loader("B"))
        cache.invalidate("com.a")
        val before = loads
        assertEquals("B", cache.get("com.b", loader("B")))
        assertEquals(before, loads)
        assertEquals("A", cache.get("com.a", loader("A")))
        assertEquals(before + 1, loads)
    }

    @Test fun `failed loads are not cached`() {
        val cache = cache()
        assertNull(cache.get("com.missing", loader(null)))
        assertNull(cache.get("com.missing", loader(null)))
        assertEquals(2, loads)
        assertEquals(0, cache.size())
    }

    @Test fun `clear drops everything`() {
        val cache = cache()
        cache.get("com.a", loader("A"))
        cache.get("com.b", loader("B"))
        cache.clear()
        assertEquals(0, cache.size())
        val before = loads
        cache.get("com.a", loader("A"))
        assertEquals(before + 1, loads)
    }
}
