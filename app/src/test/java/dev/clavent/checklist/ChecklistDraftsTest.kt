package dev.clavent.checklist

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistDraftsTest {
    private class FakeSecrets : ProviderSecrets {
        val values = mutableMapOf<String, String>()
        val unreadable = mutableSetOf<String>()
        val writes = mutableListOf<Pair<String, String?>>()

        override fun get(name: String) = if (name in unreadable) null else values[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            writes += name to value
            if (value.isNullOrBlank()) values.remove(name) else values[name] = value
        }

        override fun has(name: String) = values.containsKey(name)
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun draft(
        existingId: String?,
        savedAt: Long,
        title: String = "Draft",
        content: String = "- [ ] task",
        baseUpdatedAt: Long? = null,
    ) = ChecklistEditDraft(existingId, title, content, baseUpdatedAt, savedAt)

    private fun assertDraftFields(
        expected: ChecklistEditDraft,
        actual: ChecklistEditDraft?,
    ) {
        val stored = requireNotNull(actual) { "draft ${expected.existingId} was not stored" }
        assertEquals(expected.copy(savedAt = stored.savedAt), stored)
    }

    private fun storedDrafts(secrets: FakeSecrets): Map<String, ChecklistEditDraft> =
        json.decodeFromString(secrets.values.getValue(DRAFTS_KEY))

    private fun assertCorrupt(action: () -> Unit) {
        val error = runCatching(action).exceptionOrNull()
        assertTrue("expected ChecklistCorruptException, got $error", error is ChecklistCorruptException)
    }

    @Test fun savesLoadsAndReopensDraftsThroughProviderSecrets() {
        val secrets = FakeSecrets()
        val drafts = ChecklistDrafts(secrets)
        val newDraft = draft(null, 100, "New checklist", "- [ ] first")
        val existingDraft = draft("existing", 200, "Existing checklist", "- [ ] second", baseUpdatedAt = 50)

        val newSaveStarted = System.currentTimeMillis()
        drafts.save(newDraft)
        val newSaveFinished = System.currentTimeMillis()
        val existingSaveStarted = System.currentTimeMillis()
        drafts.save(existingDraft)
        val existingSaveFinished = System.currentTimeMillis()

        assertEquals(setOf(DRAFTS_KEY), secrets.values.keys)
        val stored = storedDrafts(secrets)
        assertEquals(setOf("new", "existing"), stored.keys)
        assertDraftFields(newDraft, stored.getValue("new"))
        assertDraftFields(existingDraft, stored.getValue("existing"))
        assertTrue(stored.getValue("new").savedAt in newSaveStarted..newSaveFinished)
        assertTrue(stored.getValue("existing").savedAt in existingSaveStarted..existingSaveFinished)

        val reopened = ChecklistDrafts(secrets)
        assertEquals(stored.getValue("new"), reopened.load(null))
        assertEquals(stored.getValue("existing"), reopened.load("existing"))
        assertNull(reopened.load("missing"))
    }

    @Test fun acceptsExactBoundsAndTruncatesOversizedDraftFields() {
        val secrets = FakeSecrets()
        val drafts = ChecklistDrafts(secrets)
        val exact = draft("exact", 100, "t".repeat(100), "c".repeat(12_000))
        val oversized = draft("oversized", 200, "t".repeat(101), "c".repeat(12_001))

        drafts.save(exact)
        drafts.save(oversized)

        assertDraftFields(exact, drafts.load("exact"))
        val bounded = drafts.load("oversized")!!
        assertEquals(
            oversized.copy(
                title = oversized.title.take(100),
                content = oversized.content.take(12_000),
                savedAt = bounded.savedAt,
            ),
            bounded,
        )
    }

    @Test fun keepsOnlyThirtyDraftsInNewestFirstOrder() {
        val secrets = FakeSecrets()
        val seeded = (0..34).associate { "id-$it" to draft("id-$it", it + 1L, "Draft $it", "Content $it") }
        secrets.values[DRAFTS_KEY] = json.encodeToString(seeded)
        val drafts = ChecklistDrafts(secrets)
        val saveStarted = System.currentTimeMillis()
        drafts.save(draft("newest", 999_999, "Newest", "Newest content"))
        val saveFinished = System.currentTimeMillis()

        val expectedOlder = (34 downTo 6).map { draft("id-$it", it + 1L, "Draft $it", "Content $it") }
        val stored = storedDrafts(secrets)
        assertEquals(30, stored.size)
        assertEquals(listOf("newest") + expectedOlder.map { it.existingId }, stored.keys.toList())
        assertEquals(expectedOlder, stored.values.drop(1))
        assertTrue(stored.getValue("newest").savedAt in saveStarted..saveFinished)
        (0..5).forEach { assertNull(drafts.load("id-$it")) }
        assertEquals(expectedOlder.first(), drafts.load("id-34"))
        assertEquals(expectedOlder.last(), drafts.load("id-6"))
    }

    @Test fun resavingADraftReplacesItAndMovesItToNewestFirst() {
        val secrets = FakeSecrets()
        val first = draft("first", 100, "First", "Original")
        val second = draft("second", 200, "Second", "Unchanged")
        secrets.values[DRAFTS_KEY] = json.encodeToString(linkedMapOf("first" to first, "second" to second))
        val drafts = ChecklistDrafts(secrets)
        val editedInput = first.copy(title = "Edited", content = "Replacement", savedAt = 300)
        val saveStarted = System.currentTimeMillis()
        drafts.save(editedInput)
        val saveFinished = System.currentTimeMillis()

        val stored = storedDrafts(secrets)
        val edited = stored.getValue("first")
        assertEquals(2, stored.size)
        assertEquals(listOf("first", "second"), stored.keys.toList())
        assertEquals(editedInput.copy(savedAt = edited.savedAt), edited)
        assertTrue(edited.savedAt in saveStarted..saveFinished)
        assertTrue(edited.savedAt > second.savedAt)
        assertEquals(second, stored.getValue("second"))
    }

    @Test fun blankDraftsClearOnlyTheirOwnEntries() {
        val secrets = FakeSecrets()
        val drafts = ChecklistDrafts(secrets)
        val other = draft("other", 100, "Keep", "- [ ] keep")
        drafts.save(draft(null, 10, "Discard", "- [ ] discard"))
        drafts.save(draft("blank-existing", 20, "Discard too", "- [ ] discard"))
        drafts.save(other)
        val storedOther = drafts.load("other")!!

        drafts.save(draft(null, 200, " \t ", " \n "))
        assertNull(drafts.load(null))
        assertEquals(storedOther, drafts.load("other"))

        drafts.save(draft("blank-existing", 300, "", ""))
        assertNull(drafts.load("blank-existing"))
        assertEquals(storedOther, drafts.load("other"))
        assertEquals(setOf("other"), storedDrafts(secrets).keys)
    }

    @Test fun clearRemovesOnlyTheRequestedDraftAndMissingIdsAreSafe() {
        val secrets = FakeSecrets()
        val drafts = ChecklistDrafts(secrets)
        val newDraft = draft(null, 100, "New", "New content")
        val existingDraft = draft("existing", 200, "Existing", "Existing content")
        val otherDraft = draft("other", 300, "Other", "Other content")
        drafts.save(newDraft)
        drafts.save(existingDraft)
        drafts.save(otherDraft)
        val storedNewDraft = drafts.load(null)!!
        val storedOtherDraft = drafts.load("other")!!

        drafts.clear("existing")
        assertNull(drafts.load("existing"))
        assertEquals(storedNewDraft, drafts.load(null))
        assertEquals(storedOtherDraft, drafts.load("other"))

        val beforeMissingClear = secrets.values.toMap()
        drafts.clear("missing")
        drafts.clear("missing")
        assertEquals(beforeMissingClear, secrets.values)

        drafts.clear(null)
        assertNull(drafts.load(null))
        assertEquals(storedOtherDraft, drafts.load("other"))

        drafts.clear("other")
        assertNull(drafts.load("other"))
        assertNull(drafts.load("existing"))
        assertNull(drafts.load(null))
    }

    @Test fun corruptDraftStoreFailsClosedAndIsNeverOverwritten() {
        val secrets = FakeSecrets()
        secrets.values[DRAFTS_KEY] = "{broken draft json"
        val before = secrets.values.toMap()
        val drafts = ChecklistDrafts(secrets)

        assertCorrupt { drafts.load(null) }
        assertCorrupt { drafts.load("existing") }
        assertCorrupt { drafts.save(draft(null, 100, "Replacement", "must not be saved")) }
        assertCorrupt { drafts.clear(null) }
        assertCorrupt { drafts.clear("existing") }

        assertEquals(before, secrets.values)
        assertTrue(secrets.writes.isEmpty())
    }

    @Test fun undecryptableDraftStoreFailsClosedAndIsNeverOverwritten() {
        val secrets = FakeSecrets()
        secrets.values[DRAFTS_KEY] = "ciphertext-that-cannot-be-decrypted"
        secrets.unreadable += DRAFTS_KEY
        val drafts = ChecklistDrafts(secrets)

        assertCorrupt { drafts.load(null) }
        assertCorrupt { drafts.save(draft("existing", 100, "Replacement", "must not be saved")) }
        assertCorrupt { drafts.clear("existing") }

        assertEquals("ciphertext-that-cannot-be-decrypted", secrets.values.getValue(DRAFTS_KEY))
        assertTrue(secrets.writes.isEmpty())
    }

    @Test fun structurallyInvalidDraftStoreFailsClosed() {
        val secrets = FakeSecrets()
        secrets.values[DRAFTS_KEY] = """{"new":{"title":"missing required fields"}}"""
        val before = secrets.values.toMap()
        val drafts = ChecklistDrafts(secrets)

        assertCorrupt { drafts.load(null) }
        assertCorrupt { drafts.save(draft(null, 100, "Replacement", "must not be saved")) }

        assertEquals(before, secrets.values)
        assertTrue(secrets.writes.isEmpty())
    }

    companion object {
        private const val DRAFTS_KEY = "checklist_editor_drafts_v1"
    }
}
