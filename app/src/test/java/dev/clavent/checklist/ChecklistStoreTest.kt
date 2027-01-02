package dev.clavent.checklist

import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistStoreTest {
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

    @Test fun savesVersionsAndReusesTheLatestContent() {
        val secrets = FakeSecrets()
        val store = ChecklistStore(secrets)
        val first = store.upsert("Daily", "one", source = "reply")
        val second = store.upsert("Daily", "two", existingId = first.id, source = "manual")
        assertEquals(2, store.all().single().versions.size)
        assertEquals("two", store.all().single().content)
        assertEquals("next\n\ntwo", store.useNext(second.id, "next"))
        assertTrue(secrets.values.getValue(ChecklistStore.KEY).contains("Daily"))
    }

    @Test fun keepsTenVersionsAndNeverPushesAListOut() {
        val store = ChecklistStore(FakeSecrets())
        var item = store.upsert("History", "0")
        repeat(15) { item = store.upsert("History", "${it + 1}", existingId = item.id) }
        assertEquals(10, store.all().single().versions.size)
        repeat(ChecklistStore.MAX_LISTS - 1) { store.upsert("List $it", "content $it") }
        assertTrue(runCatching { store.upsert("One more", "x") }.exceptionOrNull() is ChecklistFullException)
        val all = store.all()
        assertEquals(ChecklistStore.MAX_LISTS, all.size)
        assertTrue(all.any { it.title == "History" })
    }

    @Test fun tickingALineIsNoNewVersion() {
        val store = ChecklistStore(FakeSecrets())
        val item = store.upsert("Shop", "- [ ] milk\n- [ ] eggs")
        store.upsert("Shop", "- [x] milk\n- [ ] eggs", existingId = item.id)
        assertEquals(1, store.all().single().versions.size)
        assertEquals("- [x] milk\n- [ ] eggs", store.all().single().versions.single().content)
        store.upsert("Shop", "- [x] milk\n- [ ] eggs\n- [ ] tea", existingId = item.id)
        assertEquals(2, store.all().single().versions.size)
    }

    @Test fun staleEditorCannotOverwriteANewerVersion() {
        val store = ChecklistStore(FakeSecrets())
        val first = store.upsert("Daily", "one")
        store.upsert("Daily", "two", existingId = first.id)
        val error =
            runCatching {
                store.upsert(
                    "Daily",
                    "stale",
                    existingId = first.id,
                    expectedUpdatedAt = first.updatedAt,
                )
            }.exceptionOrNull()
        assertTrue(error is StaleChecklistException)
        assertEquals("two", store.all().single().content)
    }

    @Test fun deleteAndUnknownIdsAreSafe() {
        val store = ChecklistStore(FakeSecrets())
        val item = store.upsert("Delete", "x")
        assertTrue(store.delete(item.id))
        assertNull(store.useNext(item.id, "next"))
        assertTrue(store.all().isEmpty())
    }

    @Test fun validSaveCreatesBackupAndCorruptPrimaryIsRepairedFromIt() {
        val secrets = FakeSecrets()
        val saved = ChecklistStore(secrets).upsert("Daily", "- [ ] one")
        val backup = secrets.values.getValue(ChecklistStore.BACKUP_KEY)
        assertEquals("checklists_v1_backup", ChecklistStore.BACKUP_KEY)
        assertTrue(backup.contains(saved.id))
        secrets.values[ChecklistStore.KEY] = "{broken json"

        val reopened = ChecklistStore(secrets)
        assertEquals(listOf(saved), reopened.all())
        assertEquals(backup, secrets.values.getValue(ChecklistStore.KEY))
        assertEquals(listOf(saved), ChecklistStore(secrets).all())
    }

    @Test fun unreadablePrimaryIsRestoredFromBackup() {
        val secrets = FakeSecrets()
        val saved = ChecklistStore(secrets).upsert("Daily", "- [ ] one")
        val backup = secrets.values.getValue(ChecklistStore.BACKUP_KEY)
        secrets.unreadable += ChecklistStore.KEY

        assertEquals(listOf(saved), ChecklistStore(secrets).all())
        assertEquals(backup, secrets.values.getValue(ChecklistStore.KEY))
        secrets.unreadable -= ChecklistStore.KEY
        assertEquals(listOf(saved), ChecklistStore(secrets).all())
    }

    @Test fun corruptPrimaryAndBackupAreNeverOverwritten() {
        val secrets = FakeSecrets()
        val store = ChecklistStore(secrets)
        store.upsert("Daily", "- [ ] one")
        secrets.values[ChecklistStore.KEY] = "{broken primary"
        secrets.values[ChecklistStore.BACKUP_KEY] = "{broken backup"
        val before = secrets.values.toMap()
        secrets.writes.clear()

        val readError = runCatching { store.all() }.exceptionOrNull()
        assertTrue("expected ChecklistCorruptException, got $readError", readError is ChecklistCorruptException)
        val saveError = runCatching { store.upsert("Replacement", "must not be saved") }.exceptionOrNull()
        assertTrue("expected ChecklistCorruptException, got $saveError", saveError is ChecklistCorruptException)
        val deleteError = runCatching { store.delete("anything") }.exceptionOrNull()
        assertTrue("expected ChecklistCorruptException, got $deleteError", deleteError is ChecklistCorruptException)

        assertEquals(before, secrets.values)
        assertTrue(secrets.writes.isEmpty())
    }
}
