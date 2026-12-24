package dev.clavent.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserStoreTest {
    @Test fun redactsSecretQueryValuesAndPageDataBeforePublishing() {
        BrowserStore.begin("owner")
        try {
            BrowserStore.publish(
                BrowserPageSnapshot(
                    "owner",
                    "https://example.com/path?api_key=abcdefghijklmnop",
                    "password: hunter2",
                    "OTP 123456",
                ),
            )
            val page = BrowserStore.snapshot!!
            assertFalse(page.url, page.url.contains("abcdefghijklmnop"))
            assertFalse(page.title.contains("hunter2"))
            assertFalse(page.text.contains("123456"))
            assertTrue(page.title.contains("[redacted:"))
            assertTrue(page.text.contains("[redacted:"))
        } finally {
            BrowserStore.clear("owner")
        }
    }

    @Test fun publishRedactsFormFieldValuesAndNeverStoresSecretValues() {
        BrowserStore.begin("owner")
        try {
            BrowserStore.publish(
                BrowserPageSnapshot(
                    "owner",
                    "https://example.com/form",
                    text = "form",
                    formFields =
                        listOf(
                            BrowserFormField("Email", "a@b.c"),
                            BrowserFormField("Note", "password: hunter2"),
                            BrowserFormField("Password", "hunter2", secret = true),
                        ),
                ),
            )
            val fields = BrowserStore.snapshot!!.formFields
            assertEquals("a@b.c", fields[0].value)
            assertFalse(fields[1].value, fields[1].value.contains("hunter2"))
            assertTrue(fields[1].value, fields[1].value.contains("[redacted:"))
            assertEquals("[hidden]", fields[2].value)
        } finally {
            BrowserStore.clear("owner")
        }
    }

    @Test fun userTouchPausesAndPublishesKeepTheFlagUntilResume() {
        BrowserStore.begin("owner")
        try {
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/a", tabId = 7))
            BrowserStore.userTouch(7)
            assertTrue(BrowserStore.snapshot!!.pausedByUser)
            // A fresh DOM read republishes the same tab: the pause survives it.
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/a", tabId = 7, text = "fresh"))
            assertTrue(BrowserStore.snapshot!!.pausedByUser)
            BrowserStore.resume(7)
            assertFalse(BrowserStore.snapshot!!.pausedByUser)
            // A new tab starts unpaused.
            BrowserStore.userTouch(7)
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/b", tabId = 8))
            assertFalse(BrowserStore.snapshot!!.pausedByUser)
        } finally {
            BrowserStore.clear("owner")
        }
    }

    @Test fun commandsQueueRefuseWhenPausedAndResolveOnCompletion() =
        kotlinx.coroutines.runBlocking {
            BrowserStore.begin("owner")
            try {
                BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/a", tabId = 7))
                val id = BrowserStore.requestCommand(BrowserCommand.ClickText(7, "Sign in"))
                assertTrue(id > 0)
                BrowserStore.completeCommand(id, "click:ok")
                assertEquals("click:ok", BrowserStore.awaitCommand(id, timeoutMs = 2_000))

                // Paused by the user's touch: new commands are refused.
                BrowserStore.userTouch(7)
                assertEquals(-1, BrowserStore.requestCommand(BrowserCommand.ClickText(7, "Again")))

                // A different tab is not this snapshot's tab.
                BrowserStore.resume(7)
                assertEquals(-1, BrowserStore.requestCommand(BrowserCommand.FillField(99, "Email", "a@b.c")))
            } finally {
                BrowserStore.clear("owner")
            }
        }

    @Test fun awaitCommandTimesOutWithoutAnOutcome() =
        kotlinx.coroutines.runBlocking {
            BrowserStore.begin("owner")
            try {
                BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/a", tabId = 3))
                val id = BrowserStore.requestCommand(BrowserCommand.FillField(3, "Email", "a@b.c"))
                assertTrue(id > 0)
                assertNull(BrowserStore.awaitCommand(id, timeoutMs = 150))
            } finally {
                BrowserStore.clear("owner")
            }
        }

    @Test fun commandGateWaitsForFirstSnapshotAndLoadingRefusesPausedOrOtherTabAndRunsWhenReady() {
        val ready = BrowserPageSnapshot("owner", "https://example.com/a", tabId = 7)
        val loading = ready.copy(loading = true)
        val paused = ready.copy(pausedByUser = true)
        // No publish yet (right after browser_open): wait like loading, never run on an empty DOM.
        assertEquals(BrowserCommandGate.WAIT, BrowserStore.commandGate(null, paused = false, tabId = 7))
        assertEquals(BrowserCommandGate.WAIT, BrowserStore.commandGate(loading, paused = false, tabId = 7))
        assertEquals(BrowserCommandGate.REFUSE, BrowserStore.commandGate(paused, paused = true, tabId = 7))
        assertEquals(BrowserCommandGate.REFUSE, BrowserStore.commandGate(ready, paused = true, tabId = 7))
        assertEquals(BrowserCommandGate.REFUSE, BrowserStore.commandGate(ready, paused = false, tabId = 99))
        assertEquals(BrowserCommandGate.RUN, BrowserStore.commandGate(ready, paused = false, tabId = 7))
        // Snapshot-only overload derives the pause from the snapshot itself.
        assertEquals(BrowserCommandGate.REFUSE, BrowserStore.commandGate(paused, tabId = 7))
        assertEquals(BrowserCommandGate.WAIT, BrowserStore.commandGate(null, tabId = 7))
        assertEquals(BrowserCommandGate.RUN, BrowserStore.commandGate(ready, tabId = 7))
    }

    @Test fun clearingThePageCompletesPendingCommandsWithAnErrorInsteadOfTimingOut() =
        kotlinx.coroutines.runBlocking {
            BrowserStore.begin("owner")
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/a", tabId = 7))
            val id = BrowserStore.requestCommand(BrowserCommand.ClickText(7, "Sign in"))
            assertTrue(id > 0)
            // The activity is destroyed while the command is still pending (e.g. waiting to retry).
            BrowserStore.clear("owner")
            assertEquals("error:browser-destroyed", BrowserStore.awaitCommand(id, timeoutMs = 2_000))
        }

    @Test fun newOpenWhileBrowserIsOpenAdoptsTheNewTabAndUrl() {
        // Device report: browser_open while the browser activity is already open must load the
        // new URL in it and make the new tab current (the reused activity gets it via onNewIntent).
        val target =
            BrowserStore.resolveOpenTarget(
                intentTabId = 8,
                intentUrl = "https://httpbin.org/forms/post",
                currentTabId = 1,
                currentUrl = "https://www.iana.org/help/example-domains",
            )
        assertEquals(BrowserOpenTarget(8, "https://httpbin.org/forms/post"), target)

        // A manual reopen carries no URL: keep the page that is already showing.
        assertNull(
            BrowserStore.resolveOpenTarget(
                intentTabId = 0,
                intentUrl = null,
                currentTabId = 1,
                currentUrl = "https://www.iana.org/help/example-domains",
            ),
        )
        // The very same open redelivered (same tab, same URL) must not reload in a loop.
        assertNull(
            BrowserStore.resolveOpenTarget(
                intentTabId = 1,
                intentUrl = "https://www.iana.org/help/example-domains",
                currentTabId = 1,
                currentUrl = "https://www.iana.org/help/example-domains",
            ),
        )
    }

    @Test fun aStaleDomReadFromTheOldPageDoesNotOverwriteTheLoadingNewPage() {
        BrowserStore.begin("owner")
        try {
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/", text = "old call", tabId = 1))
            // The clicked link starts the new page loading (in-page navigation, same tab).
            BrowserStore.publish(
                BrowserPageSnapshot("owner", "https://www.iana.org/help/example-domains", loading = true, tabId = 1),
            )
            // The readDom issued right after the click answers late, for the old document.
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/", text = "old call", tabId = 1))
            val loading = BrowserStore.snapshot!!
            assertTrue(loading.loading)
            assertEquals("https://www.iana.org/help/example-domains", loading.url)
            assertEquals(1, loading.tabId)
            // The finished new page publishes normally, still under the same tab.
            BrowserStore.publish(
                BrowserPageSnapshot("owner", "https://www.iana.org/help/example-domains", text = "new page", tabId = 1),
            )
            assertEquals("new page", BrowserStore.snapshot!!.text)
            assertEquals(1, BrowserStore.snapshot!!.tabId)
        } finally {
            BrowserStore.clear("owner")
        }
    }

    @Test fun domReadIsStaleWhenTheLiveUrlMovedOnSinceItStarted() {
        assertTrue(BrowserStore.isStaleDomRead("https://example.com/", "https://www.iana.org/help/example-domains"))
        assertFalse(BrowserStore.isStaleDomRead("https://example.com/", "https://example.com/"))
        assertFalse(BrowserStore.isStaleDomRead("https://example.com/", ""))
        assertFalse(BrowserStore.isStaleDomRead("", "https://example.com/"))
        assertFalse(BrowserStore.isStaleDomRead(null, null))
        // A fragment-only difference is the same page, not a navigation.
        assertFalse(BrowserStore.isStaleDomRead("https://example.com/a#top", "https://example.com/a"))
    }

    @Test fun followedLinkKeepsItsTabThenANewOpenAdoptsTheNextTab() =
        kotlinx.coroutines.runBlocking {
            BrowserStore.begin("owner")
            try {
                val first = BrowserStore.request("https://example.com/")
                BrowserStore.publish(
                    BrowserPageSnapshot("owner", "https://example.com/", text = "Learn more", tabId = first),
                )
                // In-page navigation after the click: same tab, new URL, then a later command runs on it.
                BrowserStore.publish(
                    BrowserPageSnapshot(
                        "owner",
                        "https://www.iana.org/help/example-domains",
                        loading = true,
                        tabId = first,
                    ),
                )
                BrowserStore.publish(
                    BrowserPageSnapshot(
                        "owner",
                        "https://www.iana.org/help/example-domains",
                        text = "IANA help",
                        tabId = first,
                    ),
                )
                val page = BrowserStore.snapshot!!
                assertEquals(first, page.tabId)
                assertEquals("https://www.iana.org/help/example-domains", page.url)
                assertEquals(BrowserCommandGate.RUN, BrowserStore.commandGate(page, tabId = first))
                assertTrue(BrowserStore.requestCommand(BrowserCommand.ClickText(first, "Example domains")) > 0)

                // A fresh browser_open while this page is showing becomes the current tab.
                val second = BrowserStore.request("https://httpbin.org/forms/post")
                val target =
                    BrowserStore.resolveOpenTarget(
                        intentTabId = second,
                        intentUrl = "https://httpbin.org/forms/post",
                        currentTabId = page.tabId,
                        currentUrl = page.url,
                    )
                assertEquals(BrowserOpenTarget(second, "https://httpbin.org/forms/post"), target)
                BrowserStore.publish(
                    BrowserPageSnapshot("owner", target!!.url, loading = true, tabId = target.tabId),
                )
                BrowserStore.publish(
                    BrowserPageSnapshot("owner", target.url, text = "httpbin form", tabId = target.tabId),
                )
                val read = BrowserStore.read(second, timeoutMs = 2_000) as BrowserRead.Page
                assertEquals("httpbin form", read.page.text)
                assertEquals(second, read.page.tabId)
            } finally {
                BrowserStore.clear("owner")
            }
        }

    @Test fun staleOwnersCannotPublishOrClearTheCurrentPage() {
        BrowserStore.begin("current")
        try {
            val current = BrowserPageSnapshot("current", "https://example.com/current")
            BrowserStore.publish(current)
            BrowserStore.publish(BrowserPageSnapshot("old", "https://example.com/old"))
            assertEquals(current.copy(seq = BrowserStore.snapshot!!.seq), BrowserStore.snapshot)
            BrowserStore.clear("old")
            assertEquals(current.copy(seq = BrowserStore.snapshot!!.seq), BrowserStore.snapshot)
        } finally {
            BrowserStore.clear("current")
        }
        assertNull(BrowserStore.snapshot)
    }

    @Test fun agentOpenedTracksWhoOpenedTheBrowserAndResetsOnClear() {
        BrowserStore.begin("owner")
        try {
            assertFalse(BrowserStore.agentOpened)
            // The user opened the browser themselves (drawer): not the agent's to close.
            BrowserStore.noteOpened(automated = false)
            assertFalse(BrowserStore.agentOpened)
            // A tool's browser_open (automated intent) marks it agent-opened.
            BrowserStore.noteOpened(automated = true)
            assertTrue(BrowserStore.agentOpened)
            // The user reopening it by hand hands it back to them.
            BrowserStore.noteOpened(automated = false)
            assertFalse(BrowserStore.agentOpened)
        } finally {
            BrowserStore.clear("owner")
        }
        assertFalse(BrowserStore.agentOpened)
    }

    @Test fun agentCloseIsRequestedOnlyForAnAgentOpenedUnpausedPage() {
        BrowserStore.begin("owner")
        try {
            var closes = 0
            BrowserStore.onClose("owner") { closes++ }
            BrowserStore.publish(BrowserPageSnapshot("owner", "https://example.com/a", tabId = 7))

            // User-opened browser: a turn ending must never finish it.
            BrowserStore.noteOpened(automated = false)
            assertFalse(BrowserStore.requestAgentClose())
            assertEquals(0, closes)

            // Agent-opened and idle: the turn-end release asks the activity to finish.
            BrowserStore.noteOpened(automated = true)
            assertTrue(BrowserStore.requestAgentClose())
            assertEquals(1, closes)

            // The user touched the page (took over): their page stays.
            BrowserStore.userTouch(7)
            assertFalse(BrowserStore.requestAgentClose())
            assertEquals(1, closes)
        } finally {
            BrowserStore.clear("owner")
        }
        // After the activity is gone there is nobody to close.
        assertFalse(BrowserStore.requestAgentClose())
    }
}
