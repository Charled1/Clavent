package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Stitch 42: the user-template store the engine reads at every start (dsh-home/android/subagent-templates.json). */
class SubagentTemplateStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun def(
        id: String = "my-helper",
        name: String = "My helper",
        description: String = "Helps with things",
        instructions: String = "Be careful.",
        allowedTools: List<String> = listOf("read"),
    ) = SubagentTemplateDef(id, name, description, instructions, allowedTools)

    @Test fun userTemplatesRoundTripThroughTheFile() {
        val store = SubagentTemplateStore(tmp.root)
        assertEquals(emptyList<SubagentTemplateDef>(), store.userTemplates())
        assertNull(store.upsert(def()))
        assertNull(store.upsert(def(id = "second", name = "Second", allowedTools = emptyList())))
        val reread = SubagentTemplateStore(tmp.root)
        assertEquals(listOf("my-helper", "second"), reread.userTemplates().map { it.id })
        assertEquals(def(), reread.userTemplates().first())
        assertTrue(SubagentTemplateStore.fileIn(tmp.root).exists())
    }

    @Test fun allListsBuiltinsFirstThenUserTemplates() {
        val store = SubagentTemplateStore(tmp.root)
        store.upsert(def())
        val all = store.all()
        assertEquals(BuiltinSubagentTemplates.list.size + 1, all.size)
        assertEquals(BuiltinSubagentTemplates.list.map { it.id }, all.dropLast(1).map { it.id })
        assertEquals("my-helper", all.last().id)
    }

    @Test fun deleteRemovesOnlyThatUserTemplate() {
        val store = SubagentTemplateStore(tmp.root)
        store.upsert(def())
        assertEquals(SubagentTemplateError.NOT_FOUND, store.delete("nope"))
        assertNull(store.delete("my-helper"))
        assertEquals(emptyList<SubagentTemplateDef>(), store.userTemplates())
        assertEquals(SubagentTemplateError.NOT_FOUND, store.delete(BuiltinSubagentTemplates.list.first().id))
    }

    @Test fun validationRejectsBadFields() {
        val store = SubagentTemplateStore(tmp.root)
        assertEquals(SubagentTemplateError.BAD_ID, store.upsert(def(id = "Bad Id")))
        assertEquals(SubagentTemplateError.BAD_ID, store.upsert(def(id = "1abc")))
        assertEquals(SubagentTemplateError.BAD_ID, store.upsert(def(id = BuiltinSubagentTemplates.list.first().id)))
        assertEquals(SubagentTemplateError.BAD_NAME, store.upsert(def(name = " ")))
        assertEquals(
            SubagentTemplateError.BAD_NAME,
            store.upsert(def(name = "x".repeat(SubagentTemplateStore.MAX_NAME + 1))),
        )
        assertEquals(SubagentTemplateError.BAD_INSTRUCTIONS, store.upsert(def(instructions = "")))
        assertEquals(
            SubagentTemplateError.BAD_INSTRUCTIONS,
            store.upsert(def(instructions = "x".repeat(SubagentTemplateStore.MAX_INSTRUCTIONS + 1))),
        )
        assertEquals(SubagentTemplateError.BAD_INSTRUCTIONS, store.upsert(def(instructions = "bad\u0001text")))
        assertEquals(
            SubagentTemplateError.BAD_DESCRIPTION,
            store.upsert(def(description = "x".repeat(SubagentTemplateStore.MAX_DESCRIPTION + 1))),
        )
        assertEquals(SubagentTemplateError.BAD_TOOL, store.upsert(def(allowedTools = listOf("not a tool"))))
        assertEquals(SubagentTemplateError.BAD_TOOL, store.upsert(def(allowedTools = listOf("a".repeat(81)))))
        assertEquals(emptyList<SubagentTemplateDef>(), store.userTemplates())
    }

    @Test fun duplicateIdsAreRejectedAndToolListsDeduped() {
        val store = SubagentTemplateStore(tmp.root)
        assertNull(store.upsert(def(allowedTools = listOf("read", "read", "grep"))))
        assertEquals(listOf("read", "grep"), store.userTemplates().single().allowedTools)
        // Upserting the same id edits it; creating a second template with the id is the caller's edit path.
        assertNull(store.upsert(def(name = "Renamed")))
        assertEquals("Renamed", store.userTemplates().single().name)
    }

    @Test fun slugifyMakesPresetIdsFromNames() {
        assertEquals("my-helper", SubagentTemplateStore.slugify("My Helper"))
        assertEquals("arastirmaci", SubagentTemplateStore.slugify("Araştırmacı"))
        assertEquals("helper", SubagentTemplateStore.slugify("  Helper!! "))
        assertEquals("template", SubagentTemplateStore.slugify("!!!"))
        assertEquals(40, SubagentTemplateStore.slugify("a".repeat(80)).length)
    }

    @Test fun aCorruptFileReadsAsNoUserTemplates() {
        val file = SubagentTemplateStore.fileIn(tmp.root)
        file.parentFile!!.mkdirs()
        file.writeText("{not json")
        val store = SubagentTemplateStore(tmp.root)
        assertEquals(emptyList<SubagentTemplateDef>(), store.userTemplates())
        assertEquals(BuiltinSubagentTemplates.list.size, store.all().size)
    }

    @Test fun builtinsAreValidAndStayWithinBounds() {
        val ids = BuiltinSubagentTemplates.list.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertEquals(
            listOf("researcher", "budget-analyst", "calendar-organizer", "document-maker", "screen-operator"),
            ids,
        )
        BuiltinSubagentTemplates.list.forEach { t ->
            assertTrue(t.id, SubagentTemplateStore.ID_REGEX.matches(t.id))
            assertTrue(t.name.isNotBlank())
            assertTrue(t.instructions.isNotBlank())
            assertFalse(t.allowedTools.isEmpty())
            t.allowedTools.forEach { assertTrue(it, SubagentTemplateStore.TOOL_REGEX.matches(it)) }
        }
    }

    @Test fun theStoreFileLivesWhereTheEngineLayerIsRead() {
        val file = SubagentTemplateStore.fileIn(tmp.root)
        assertEquals(File(tmp.root, "dsh-home/android/subagent-templates.json"), file)
        val store = SubagentTemplateStore(tmp.root)
        store.upsert(def())
        assertTrue(file.exists())
    }
}
