package dev.clavent.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0127: which pages are better opened in the user's own browser. */
class SignInPagesTest {
    @Test fun `sign-in hosts are known by their host alone`() {
        listOf("https://accounts.google.com/v3/signin", "https://ACCOUNTS.google.com", "https://accounts.google.com./x", "https://login.microsoftonline.com/common")
            .forEach { assertTrue(it, SignInPages.has(it)) }
        listOf("https://www.google.com/search?q=accounts.google.com", "https://notaccounts.google.com.example/", "https://mail.google.com/mail", "yok")
            .forEach { assertFalse(it, SignInPages.has(it)) }
    }

    @Test fun `a field is filled through the browser's own setter`() {
        val script = BrowserScripts.fillScript("Ad", "x")
        assertTrue(script, script.contains("Object.getOwnPropertyDescriptor(P,'value').set.call(f,V)"))
    }
}
