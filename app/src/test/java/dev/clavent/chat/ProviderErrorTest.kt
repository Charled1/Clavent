package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** UX bulgusu 1: a provider failure is classified so the chat can show it in the user's language, with an action. */
class ProviderErrorTest {
    @Test fun rateLimitClassifies() {
        assertEquals(ProviderErrorKind.RATE_LIMIT, ProviderError.classify("429 Too Many Requests"))
        assertEquals(ProviderErrorKind.RATE_LIMIT, ProviderError.classify("rate_limit_exceeded: slow down"))
        assertEquals(ProviderErrorKind.RATE_LIMIT, ProviderError.classify(" RESOURCE_EXHAUSTED "))
    }

    @Test fun usedUpLimitClassifies() {
        listOf(
            "OpenCode Go usage limit reached",
            "429 insufficient_quota",
            "Payment required 402",
            "Your credit balance is too low",
        ).forEach {
            assertTrue(it, ProviderError.usedUp(it))
            assertEquals("a backup model may take over", ProviderErrorKind.RATE_LIMIT, ProviderError.classify(it))
        }
        assertFalse(ProviderError.usedUp("429 quota exceeded: requests per minute"))
        assertFalse(ProviderError.usedUp(null))
    }

    @Test fun rejectedKeyClassifies() {
        assertEquals(ProviderErrorKind.AUTH, ProviderError.classify("401 Unauthorized"))
        assertEquals(ProviderErrorKind.AUTH, ProviderError.classify("Incorrect API key provided"))
        assertEquals(ProviderErrorKind.AUTH, ProviderError.classify("""{"error":{"code":"invalid_api_key"}}"""))
        assertEquals(ProviderErrorKind.AUTH, ProviderError.classify("HTTP 403 Forbidden"))
    }

    @Test fun serverClassifies() {
        assertEquals(ProviderErrorKind.SERVER, ProviderError.classify("500 Internal Server Error"))
        assertEquals(ProviderErrorKind.SERVER, ProviderError.classify("502 Bad Gateway"))
        assertEquals(ProviderErrorKind.SERVER, ProviderError.classify("503 Service Unavailable"))
        // Google's own words for a busy model carry no number.
        assertEquals(ProviderErrorKind.SERVER, ProviderError.classify("This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later."))
        assertEquals(ProviderErrorKind.SERVER, ProviderError.classify("Overloaded"))
    }

    @Test fun timeoutClassifies() {
        assertEquals(ProviderErrorKind.TIMEOUT, ProviderError.classify("request timed out after 30000ms"))
        assertEquals(ProviderErrorKind.TIMEOUT, ProviderError.classify("ETIMEDOUT 10.0.0.1:443"))
        assertEquals(ProviderErrorKind.TIMEOUT, ProviderError.classify("408 Request Timeout"))
    }

    @Test fun emptyReplyClassifies() {
        assertEquals(ProviderErrorKind.EMPTY, ProviderError.classify("EMPTY_RESPONSE"))
        assertEquals(ProviderErrorKind.EMPTY, ProviderError.classify("the model returned an empty response"))
    }

    @Test fun networkClassifies() {
        assertEquals(ProviderErrorKind.NETWORK, ProviderError.classify("Network request failed"))
        assertEquals(ProviderErrorKind.NETWORK, ProviderError.classify("getaddrinfo ENOTFOUND api.example.com"))
        assertEquals(ProviderErrorKind.NETWORK, ProviderError.classify("failed to fetch"))
    }

    @Test fun unknownStaysUnknown() {
        assertEquals(ProviderErrorKind.UNKNOWN, ProviderError.classify("something entirely different broke"))
        assertEquals(ProviderErrorKind.UNKNOWN, ProviderError.classify(null))
        assertEquals(ProviderErrorKind.UNKNOWN, ProviderError.classify("  "))
        // A longer number containing a status-code shape is not that status.
        assertEquals(ProviderErrorKind.UNKNOWN, ProviderError.classify("token budget 14290 exhausted-ish"))
    }

    @Test fun lastUserTextFindsTheLastUserMessageForRetry() {
        val items: List<ChatItem> =
            listOf(
                ChatItem.User("u1", "first question"),
                ChatItem.Assistant("a1", "answer"),
                ChatItem.Notice("n1", "failed", isError = true),
                ChatItem.User("u2", "second question"),
                ChatItem.Notice("n2", "failed again", isError = true),
            )
        assertEquals("second question", lastUserText(items))
        assertNull(lastUserText(listOf(ChatItem.Notice("n", "only a notice"))))
        assertNull(lastUserText(emptyList()))
    }
}
