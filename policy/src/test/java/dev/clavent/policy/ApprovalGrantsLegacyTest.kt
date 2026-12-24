package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Update safety (docs/update-safety.md): grants persisted by an older build (the JSON file, or the legacy
 * SharedPreferences copy it migrates from) must still decode after an in-place update, and a book that
 * cannot be read at all fails closed to an empty list instead of crashing the start.
 */
class ApprovalGrantsLegacyTest {
    /** A record as an older build wrote it: every then-required field, but no `contacted`/`sends` yet. */
    private val legacyRecord =
        """{"id":"g1","span":"HOUR","tool":"send_message","pkg":"com.whatsapp","pkgLabel":null,""" +
            """"action":"SEND","turnKey":null,"target":null,"targetMasked":null,"targetLabel":null,""" +
            """"createdAt":1000,"createdElapsed":1000,"expiresAt":4600000,"expiresElapsed":4600000,"origin":"card"}"""

    @Test fun aRecordWrittenBeforeContactedAndSendsExistedStillDecodes() {
        val decoded = ApprovalGrants.decodePersisted("[$legacyRecord]")
        assertEquals(1, decoded.size)
        assertEquals("g1", decoded.single().id)
        assertEquals(GrantSpan.HOUR, decoded.single().span)
        assertTrue(decoded.single().contacted.isEmpty())
        assertTrue(decoded.single().sends.isEmpty())
    }

    @Test fun corruptPersistedGrantsDecodeToAnEmptyBookNotACrash() {
        assertTrue(ApprovalGrants.decodePersisted("{not json").isEmpty())
        assertTrue(ApprovalGrants.decodePersisted("").isEmpty())
        assertTrue(ApprovalGrants.decodePersisted("[]").isEmpty())
    }

    @Test fun anUnknownSpanFailsClosedToAnEmptyBook() {
        val unknown = legacyRecord.replace(""""span":"HOUR"""", """"span":"FOREVER"""")
        assertTrue(ApprovalGrants.decodePersisted("[$unknown]").isEmpty())
    }

    @Test fun aRecordMissingARequiredFieldFailsClosedToAnEmptyBook() {
        val missingOrigin = legacyRecord.replace(""","origin":"card"}""", "}")
        assertTrue(ApprovalGrants.decodePersisted("[$missingOrigin]").isEmpty())
    }
}
