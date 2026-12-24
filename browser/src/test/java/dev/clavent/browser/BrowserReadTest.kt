package dev.clavent.browser

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A1/H: browser_read answers for the tab browser_open opened, fresh, with its query string (R1–R5, R10). */
class BrowserReadTest {
    @After fun tearDown() {
        BrowserStore.clear("old")
        BrowserStore.clear("new")
    }

    @Test fun keepsTheSearchQueryButRedactsSecretParameters() {
        BrowserStore.begin("old")
        BrowserStore.publish(BrowserPageSnapshot("old", "https://example.com/arama/?q=kedi&token=abc123&page=2#top"))
        val url = BrowserStore.snapshot!!.url
        assertTrue(url, url.startsWith("https://example.com/arama/?q=kedi&"))
        assertTrue(url, url.contains("page=2"))
        assertFalse(url, url.contains("abc123"))
        assertFalse(url, url.contains("#top"))
    }

    @Test fun readWaitsForTheTabItWasAskedAboutInsteadOfReturningTheOldPage() =
        runBlocking {
            BrowserStore.begin("old")
            BrowserStore.publish(BrowserPageSnapshot("old", "https://old.example/", text = "old page", tabId = 0))
            val tab = BrowserStore.request("https://new.example/")
            val read = async { BrowserStore.read(tab, timeoutMs = 10_000) }
            delay(200)
            BrowserStore.begin("new")
            BrowserStore.publish(BrowserPageSnapshot("new", "https://new.example/", loading = true, tabId = tab))
            delay(200)
            BrowserStore.publish(BrowserPageSnapshot("new", "https://new.example/", text = "new page", tabId = tab))
            val result = read.await() as BrowserRead.Page
            assertEquals("new page", result.page.text)
            assertEquals(tab, result.page.tabId)
        }

    @Test fun aTabThatNeverLoadsIsAMismatchNamingBothUrls() =
        runBlocking {
            BrowserStore.begin("old")
            BrowserStore.publish(BrowserPageSnapshot("old", "https://old.example/", text = "old page", tabId = 0))
            val tab = BrowserStore.request("https://new.example/")
            val result = BrowserStore.read(tab, timeoutMs = 1_000) as BrowserRead.Mismatch
            assertEquals("https://new.example/", result.requestedUrl)
            assertEquals("https://old.example/", result.shownUrl)
        }

    @Test fun withoutATabIdReadFollowsTheLastOpenedTab() =
        runBlocking {
            BrowserStore.begin("old")
            BrowserStore.publish(BrowserPageSnapshot("old", "https://old.example/", text = "old page", tabId = 0))
            val tab = BrowserStore.request("https://new.example/")
            val read = async { BrowserStore.read(null, timeoutMs = 10_000) }
            delay(200)
            BrowserStore.begin("new")
            BrowserStore.publish(BrowserPageSnapshot("new", "https://new.example/", text = "new page", tabId = tab))
            assertEquals("new page", (read.await() as BrowserRead.Page).page.text)
        }

    @Test fun readAsksThePageForAFreshDomInsteadOfACachedOne() =
        runBlocking {
            val tab = BrowserStore.request("https://spa.example/")
            BrowserStore.begin("new")
            BrowserStore.publish(BrowserPageSnapshot("new", "https://spa.example/", text = "first render", tabId = tab))
            var asked = 0
            BrowserStore.onRefresh("new") {
                asked++
                BrowserStore.publish(BrowserPageSnapshot("new", "https://spa.example/", text = "after script", tabId = tab))
            }
            val result = BrowserStore.read(tab, timeoutMs = 1_000) as BrowserRead.Page
            assertEquals(1, asked)
            assertEquals("after script", result.page.text)
        }

    @Test fun aStillLoadingPageIsReturnedAsLoadingAfterTheWait() =
        runBlocking {
            val tab = BrowserStore.request("https://slow.example/")
            BrowserStore.begin("new")
            BrowserStore.publish(BrowserPageSnapshot("new", "https://slow.example/", loading = true, tabId = tab))
            val result = BrowserStore.read(tab, timeoutMs = 800) as BrowserRead.Page
            assertTrue(result.page.loading)
        }
}
