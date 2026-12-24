package dev.clavent.ui.futures

import dev.clavent.futures.Finding
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Account and key blocks read as sentences in the app's language, not as the English text the model reads. */
class AccountFindingTextTest {
    @Test
    fun account_and_key_codes_have_screen_sentences() {
        listOf("account_set_failed", "account_leverage", "account_margin", "account_hedge", "key_unvalidated", "price_passed").forEach {
            assertNotNull(it, findingParts(Finding("ACCOUNT", "x", it)))
        }
    }
}
