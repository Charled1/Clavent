package dev.clavent.siteapi

/**
 * What the page itself showed after it loaded: the final address, the status, the title, the HTML and every
 * address the page asked for with fetch or XHR (GET-style reads; a POST cannot be seen from outside the page).
 */
data class PageEvidence(
    val finalUrl: String,
    val status: Int?,
    val title: String,
    val html: String,
    val resourceUrls: List<String>,
)

sealed interface ProbeOutcome {
    data class Loaded(val evidence: PageEvidence) : ProbeOutcome

    /** The page is a wall (login, captcha) or the browser holds a session for it: nothing is read. */
    data class Refused(val reason: String) : ProbeOutcome

    data class Failed(val reason: String) : ProbeOutcome
}

/**
 * Loads a public page in the app's web engine and reports what it loaded (ADR-0102 §1). The app provides the
 * real one (WebView, no cookies, no storage, no forms); tests use a fake. Addresses the page reveals are never
 * fetched by the probe itself: the site fetcher reads them, so every rule of [SiteFetcher] applies.
 */
interface PageProbe {
    suspend fun load(pageUrl: String): ProbeOutcome
}
