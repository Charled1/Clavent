package dev.clavent.memory.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FtsQueryTest {
    @Test fun wordsBecomeFoldedPrefixTerms() {
        assertEquals("kadikoy* iskele*", FtsQuery.build("Kadıköy İSKELE"))
    }

    @Test fun punctuationSplitsAndCannotInjectOperators() {
        assertEquals("12* 30* kargo*", FtsQuery.build("12:30 \"kargo\""))
        assertEquals("a* or* b*", FtsQuery.build("a OR -b*"))
        assertEquals("near* x*", FtsQuery.build("NEAR(x)"))
    }

    @Test fun blankQueryHasNoTerms() {
        assertNull(FtsQuery.build("  ?!  "))
    }

    @Test fun indexTextSplitsLikeTheQuery() {
        // FTS4's simple tokenizer keeps non-ASCII punctuation inside words; the index text must not.
        assertEquals("ahmet in 12 30 teslimat a b", FtsQuery.index("Ahmet’in 12:30—Teslimat a · b"))
        assertEquals("kadikoy", FtsQuery.index("  KADIKÖY  "))
    }

    @Test fun likePatternEscapesWildcards() {
        assertEquals("%50\\%\\_off%", FtsQuery.like("50%_off"))
        assertEquals("%%", FtsQuery.like(null))
    }

    // 2026-11-25 phone run: "wifi" did not find "Wi-Fi" (indexed as "wi fi"). A word split by punctuation is indexed
    // whole as well; a query typed either way finds it.
    @Test fun aWordSplitByPunctuationIsAlsoIndexedJoined() {
        val idx = FtsQuery.index("Wi-Fi ağları · Bluetooth").split(' ')
        assertTrue(idx.containsAll(listOf("wi", "fi", "wifi", "aglari", "bluetooth")))
        assertEquals("no joined copy for plain words", 1, idx.count { it == "bluetooth" })
        assertTrue(FtsQuery.index("e-posta").split(' ').contains("eposta"))
    }
}
