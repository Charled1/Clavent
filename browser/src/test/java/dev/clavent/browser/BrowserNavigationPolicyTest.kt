package dev.clavent.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserNavigationPolicyTest {
    @Test fun canonicalizesSchemeAndHostAndRemovesDefaultPortsAndFragments() {
        assertEquals(
            "https://example.com/docs?q=One",
            BrowserNavigationPolicy.canonicalHttpUrl("HTTPS://Example.COM:443/docs?q=One#intro"),
        )
        assertEquals(
            "http://example.com/path",
            BrowserNavigationPolicy.canonicalHttpUrl("http://EXAMPLE.com:80/path#top"),
        )
    }

    @Test fun preservesPathQueryAndNonDefaultPort() {
        assertEquals(
            "https://example.com:8443/Case/Path?Q=Value",
            BrowserNavigationPolicy.canonicalHttpUrl("https://Example.COM:8443/Case/Path?Q=Value#ignored"),
        )
    }

    @Test fun canonicalizesIpv6HostWithoutRemovingBrackets() {
        assertEquals(
            "https://[2001:db8::1]/docs",
            BrowserNavigationPolicy.canonicalHttpUrl("HTTPS://[2001:DB8::1]:443/docs#section"),
        )
    }

    @Test fun unsafeUrlsAreRejectedAndBlocked() {
        val policy = BrowserNavigationPolicy(now = { 1_000L })
        val unsafeUrls =
            listOf(
                "",
                "   ",
                "/relative/path",
                "//example.com/path",
                "example.com/path",
                "https:example.com/path",
                "javascript:alert(1)",
                "data:text/html,<h1>hello</h1>",
                "file:///etc/passwd",
                "ftp://example.com/file",
                "intent://example.com",
                "about:blank",
                "https://user:pass@example.com/path",
                "https://user@example.com/path",
                "https://@example.com/path",
                "https://:443/path",
                "https:///path",
                "https://?query=value",
                "https://exa mple.com/path",
                "https://example.com:not-a-port/path",
                "https://example.com/%zz",
                "https://[::1",
            )

        for (raw in unsafeUrls) {
            assertNull("canonicalized unsafe URL: $raw", BrowserNavigationPolicy.canonicalHttpUrl(raw))
            assertEquals("blocked unsafe URL: $raw", NavigationVerdict.BLOCK, policy.decide(PageSignal(raw)))
        }
    }

    @Test fun blockClassificationRecognizesStatusesAndCommonChallengePages() {
        val blockedPages =
            listOf(
                Triple("", "", 403),
                Triple("", "", 429),
                Triple("CAPTCHA", "", 200),
                Triple("", "Please solve the captcha to continue", null),
                Triple("Just a moment...", "", 503),
                Triple("", "Attention Required! | Cloudflare", 503),
                Triple("Access Denied", "", null),
                Triple("", "Access denied by security policy", 200),
                Triple("Verify you are human", "", 200),
                Triple("", "Please verify that you are human", 200),
            )

        for ((title, text, status) in blockedPages) {
            assertTrue(
                "expected block page: title=$title, text=$text, status=$status",
                BrowserNavigationPolicy.isBlockPage(title, text, status),
            )
        }
    }

    @Test fun blockClassificationRecognizesTurkishChallengePagesCaseInsensitively() {
        assertTrue(BrowserNavigationPolicy.isBlockPage("Erişim reddedildi", "", 200))
        assertTrue(BrowserNavigationPolicy.isBlockPage("ERİŞİM REDDEDİLDİ", "", 200))
        assertTrue(BrowserNavigationPolicy.isBlockPage("İnsan doğrulaması gerekli", "", 200))
        assertTrue(BrowserNavigationPolicy.isBlockPage("", "Lütfen insan olduğunuzu doğrulayın.", 200))
        assertTrue(BrowserNavigationPolicy.isBlockPage("", "Robot olmadığınızı doğrulayın", 200))
    }

    @Test fun ordinaryPagesAndNonBlockStatusesAreNotTakeovers() {
        val ordinaryPages =
            listOf(
                Triple("Kotlin documentation", "Guides and API reference", 200),
                Triple("Not Found", "The requested page could not be found", 404),
                Triple("Server Error", "Please try again later", 500),
                Triple("Verify your email", "We sent you a verification link", 200),
                Triple("Accessibility", "Keyboard navigation help", 200),
            )

        for ((title, text, status) in ordinaryPages) {
            assertFalse(
                "unexpected block page: title=$title, text=$text, status=$status",
                BrowserNavigationPolicy.isBlockPage(title, text, status),
            )
        }
    }

    @Test fun firstNavigationIsAllowedAndDecideDoesNotAdvancePacing() {
        val policy = BrowserNavigationPolicy(now = { 1_000L })
        val signal = PageSignal("https://example.com/first")

        assertEquals(NavigationVerdict.ALLOW, policy.decide(signal))
        assertEquals(NavigationVerdict.ALLOW, policy.decide(signal))
    }

    @Test fun sameHostIsThrottledUntilTheDefaultIntervalElapses() {
        var now = 1_000L
        val policy = BrowserNavigationPolicy(now = { now })
        val first = PageSignal("https://example.com/first")

        assertEquals(NavigationVerdict.ALLOW, policy.decide(first))
        policy.noteAllowed(first)

        now += 749L
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(PageSignal("https://example.com/second")))

        now += 1L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal("https://example.com/second")))
    }

    @Test fun pacingUsesCanonicalHostAcrossPathsSchemesAndPorts() {
        var now = 2_000L
        val policy = BrowserNavigationPolicy(now = { now }, minIntervalMs = 750L)
        val first = PageSignal("HTTPS://Example.COM:443/first#section")

        assertEquals(NavigationVerdict.ALLOW, policy.decide(first))
        policy.noteAllowed(first)
        now += 1L

        val sameHostUrls =
            listOf(
                "https://example.com/second",
                "http://example.com:80/third",
                "https://example.com:8443/fourth",
                "https://EXAMPLE.com/first#different-fragment",
            )
        for (url in sameHostUrls) {
            assertEquals("expected throttling for $url", NavigationVerdict.THROTTLE, policy.decide(PageSignal(url)))
        }

        assertEquals(
            NavigationVerdict.ALLOW,
            policy.decide(PageSignal("https://sub.example.com/first")),
        )
        assertEquals(
            NavigationVerdict.ALLOW,
            policy.decide(PageSignal("https://example.org/first")),
        )
    }

    @Test fun pacingIsTrackedIndependentlyForEachHost() {
        var now = 3_000L
        val policy = BrowserNavigationPolicy(now = { now }, minIntervalMs = 750L)
        val firstA = PageSignal("https://a.example/first")
        val firstB = PageSignal("https://b.example/first")

        assertEquals(NavigationVerdict.ALLOW, policy.decide(firstA))
        policy.noteAllowed(firstA)

        now += 100L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(firstB))
        policy.noteAllowed(firstB)

        now += 100L
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(PageSignal("https://a.example/second")))
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(PageSignal("https://b.example/second")))

        now += 550L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal("https://a.example/second")))
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(PageSignal("https://b.example/second")))

        now += 100L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal("https://b.example/second")))
    }

    @Test fun customMinimumIntervalIsHonored() {
        var now = 4_000L
        val policy = BrowserNavigationPolicy(now = { now }, minIntervalMs = 2_000L)
        val first = PageSignal("https://example.com/first")

        assertEquals(NavigationVerdict.ALLOW, policy.decide(first))
        policy.noteAllowed(first)

        now += 1_999L
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(PageSignal("https://example.com/second")))

        now += 1L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal("https://example.com/second")))
    }

    @Test fun invalidUrlBlockTakesPrecedenceOverPageClassification() {
        val policy = BrowserNavigationPolicy(now = { 5_000L })
        val signal = PageSignal("javascript:alert(1)", title = "CAPTCHA", httpStatus = 403, retryAfterMs = 60_000L)

        assertEquals(NavigationVerdict.BLOCK, policy.decide(signal))
    }

    @Test fun takeoverTakesPrecedenceOverPacingAndRetryAfter() {
        var now = 6_000L
        val policy = BrowserNavigationPolicy(now = { now })
        val url = "https://example.com/first"
        val first = PageSignal(url)

        assertEquals(NavigationVerdict.ALLOW, policy.decide(first))
        policy.noteAllowed(first)
        now += 1L

        val takeoverSignals =
            listOf(
                PageSignal(url, httpStatus = 403),
                PageSignal(url, httpStatus = 429),
                PageSignal(url, httpStatus = 429, retryAfterMs = 0L),
                PageSignal(url, httpStatus = 429, retryAfterMs = 60_000L),
                PageSignal(url, title = "Just a moment...", httpStatus = 503, retryAfterMs = 60_000L),
                PageSignal(url, title = "CAPTCHA", httpStatus = 403, retryAfterMs = 60_000L),
                PageSignal(url, title = "Erişim reddedildi", httpStatus = 200, retryAfterMs = 60_000L),
            )
        for (signal in takeoverSignals) {
            assertEquals("expected takeover for $signal", NavigationVerdict.TAKEOVER, policy.decide(signal))
        }
    }

    @Test fun noteAllowedIgnoresInvalidUrlsAndTakeoverPages() {
        var now = 7_000L
        val policy = BrowserNavigationPolicy(now = { now })
        val host = "https://blocked.example"
        val invalid = PageSignal("https://user:pass@blocked.example/path")
        val takeover = PageSignal("$host/path", title = "Access Denied", httpStatus = 403)

        policy.noteAllowed(invalid)
        policy.noteAllowed(takeover)

        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal("$host/next")))
    }

    @Test fun noteAllowedDoesNotAdvanceHostClockForTakeover() {
        var now = 8_000L
        val policy = BrowserNavigationPolicy(now = { now })
        val url = "https://example.com/page"
        val first = PageSignal(url)

        assertEquals(NavigationVerdict.ALLOW, policy.decide(first))
        policy.noteAllowed(first)

        now += 749L
        val takeover = PageSignal(url, httpStatus = 429, retryAfterMs = 60_000L)
        assertEquals(NavigationVerdict.TAKEOVER, policy.decide(takeover))
        policy.noteAllowed(takeover)

        now += 1L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal(url)))
    }

    @Test fun noteAllowedDoesNotExtendTheWindowForAThrottledNavigation() {
        var now = 9_000L
        val policy = BrowserNavigationPolicy(now = { now })
        val first = PageSignal("https://example.com/first")
        val second = PageSignal("https://example.com/second")

        assertEquals(NavigationVerdict.ALLOW, policy.decide(first))
        policy.noteAllowed(first)

        now += 749L
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(second))
        policy.noteAllowed(second)

        now += 1L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(second))
    }

    @Test fun noteAllowedAdvancesFromTheTimeOfEachAllowedNavigation() {
        var now = 10_000L
        val policy = BrowserNavigationPolicy(now = { now })
        val url = "https://example.com/page"

        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal(url)))
        policy.noteAllowed(PageSignal(url))

        now += 750L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal(url)))
        policy.noteAllowed(PageSignal(url))

        now += 749L
        assertEquals(NavigationVerdict.THROTTLE, policy.decide(PageSignal(url)))

        now += 1L
        assertEquals(NavigationVerdict.ALLOW, policy.decide(PageSignal(url)))
    }
}
