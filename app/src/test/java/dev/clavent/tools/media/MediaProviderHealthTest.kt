package dev.clavent.tools.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sticky selection, cooldown/backoff and priority ordering of media providers (ADR-0056 P5 refinement). */
class MediaProviderHealthTest {
    private fun provider(
        id: String,
        priority: Int = 0,
        key: String? = "key-$id",
    ) = MediaProvider(
        id = id,
        displayName = id,
        baseUrl = "https://$id.example/v1",
        api = "openai-images",
        models = listOf("model-1"),
        key = key,
        priority = priority,
    )

    private fun ids(providers: List<MediaProvider>): List<String> = providers.map { it.id }

    @Test
    fun priorityDescendingThenConfiguredOrderKeyedProvidersFirst() {
        val available =
            listOf(
                provider("a", priority = 0),
                provider("b", priority = 10),
                provider("c", priority = 10),
                provider("d", priority = -1),
                provider("unkeyed", priority = 99, key = null),
            )
        assertEquals(listOf("b", "c", "a", "d", "unkeyed"), ids(orderedMediaProviders(available, null)))
    }

    @Test
    fun explicitProviderIgnoresPriorityStickyAndCooldown() {
        val health = MediaProviderHealth()
        health.recordFailure(MediaProviderHealth.KIND_IMAGE, "a")
        health.recordSuccess(MediaProviderHealth.KIND_IMAGE, "b")
        val available = listOf(provider("a", priority = 0), provider("b", priority = 10))
        assertEquals(listOf("a"), ids(orderedMediaProviders(available, "a", MediaProviderHealth.KIND_IMAGE, health)))
    }

    @Test
    fun stickyProviderComesFirstForItsKindOnly() {
        val health = MediaProviderHealth()
        health.recordSuccess(MediaProviderHealth.KIND_IMAGE, "b")
        val available = listOf(provider("a"), provider("b"))
        assertEquals(
            listOf("b", "a"),
            ids(orderedMediaProviders(available, null, MediaProviderHealth.KIND_IMAGE, health)),
        )
        assertEquals(
            listOf("a", "b"),
            ids(orderedMediaProviders(available, null, MediaProviderHealth.KIND_VIDEO, health)),
        )
    }

    @Test
    fun coolingDownProviderGoesLastUntilBackoffExpires() {
        var now = 0L
        val health = MediaProviderHealth { now }
        health.recordFailure(MediaProviderHealth.KIND_IMAGE, "a")
        assertTrue(health.cooldownRemainingMs(MediaProviderHealth.KIND_IMAGE, "a") > 0)
        val available = listOf(provider("a"), provider("b"))
        assertEquals(
            listOf("b", "a"),
            ids(orderedMediaProviders(available, null, MediaProviderHealth.KIND_IMAGE, health)),
        )
        now += 30_000
        assertEquals(0, health.cooldownRemainingMs(MediaProviderHealth.KIND_IMAGE, "a"))
        assertEquals(
            listOf("a", "b"),
            ids(orderedMediaProviders(available, null, MediaProviderHealth.KIND_IMAGE, health)),
        )
    }

    @Test
    fun backoffDoublesUpToACap() {
        val health = MediaProviderHealth { 0L }
        val expected = listOf(30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L)
        expected.forEach { remaining ->
            health.recordFailure(MediaProviderHealth.KIND_VIDEO, "a")
            assertEquals(remaining, health.cooldownRemainingMs(MediaProviderHealth.KIND_VIDEO, "a"))
        }
    }

    @Test
    fun successClearsFailuresAndStickyFailureClearsSticky() {
        val health = MediaProviderHealth { 0L }
        health.recordFailure(MediaProviderHealth.KIND_IMAGE, "a")
        health.recordSuccess(MediaProviderHealth.KIND_IMAGE, "a")
        assertEquals("a", health.stickyProviderId(MediaProviderHealth.KIND_IMAGE))
        // Failure count was reset by the success, so this failure restarts the backoff.
        health.recordFailure(MediaProviderHealth.KIND_IMAGE, "a")
        assertEquals(30_000L, health.cooldownRemainingMs(MediaProviderHealth.KIND_IMAGE, "a"))
        assertNull(health.stickyProviderId(MediaProviderHealth.KIND_IMAGE))
    }
}
