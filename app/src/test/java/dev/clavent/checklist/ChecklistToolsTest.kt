package dev.clavent.checklist

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistToolsTest {
    private val values = mutableMapOf<String, String>()
    private val store =
        ChecklistStore(
            object : ProviderSecrets {
                override fun get(name: String) = values[name]

                override fun put(
                    name: String,
                    value: String?,
                ) {
                    if (value == null) values.remove(name) else values[name] = value
                }

                override fun has(name: String) = name in values
            },
        )
    private val tools = checklistTools(store).associateBy { it.name }

    private fun call(
        tool: String,
        vararg args: Pair<String, String>,
    ): ToolResult = runBlocking { tools.getValue(tool).execute(JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }), NoAsk) }

    @Test fun `a list is saved once however often it is tried, and found by its words`() {
        assertEquals(Effect.CHANGED, call("list_save", "title" to "Pazar", "content" to "- [ ] süt\n- [ ] İncir", "source" to "https://tarif.example/1").effect)
        assertEquals(Effect.NO_CHANGE, call("list_save", "title" to "Pazar", "content" to "- [ ] süt\n- [ ] İncir").effect)
        assertEquals(1, store.all().size)
        assertTrue("Pazar | 2 lines" in call("list_find", "query" to "incir").text)
        assertEquals("No saved list matches.", call("list_find", "query" to "ekmek").text)
        assertTrue("source: https://tarif.example/1" in call("list_find", "id" to store.all().single().id).text)
    }

    @Test fun `a change needs the revision that was read and keeps what stood before`() {
        val first = store.upsert("Pazar", "- [ ] süt")
        assertEquals(Effect.FAILED, call("list_save", "title" to "Pazar", "content" to "x", "id" to first.id).effect)
        val edited = store.upsert("Pazar", "- [ ] süt\n- [ ] elma", first.id)
        assertTrue("changed since" in call("list_save", "title" to "Pazar", "content" to "x", "id" to first.id, "revision" to "${first.updatedAt}").text)
        assertEquals("the user's edit stands", edited, store.all().single())
        assertEquals(Effect.CHANGED, call("list_save", "title" to "Pazar", "content" to "- [ ] un", "id" to first.id, "revision" to "${edited.updatedAt}").effect)
        assertEquals(listOf("- [ ] süt", "- [ ] süt\n- [ ] elma", "- [ ] un"), store.all().single().versions.map { it.content })
    }

    @Test fun `too long is refused, not cut, and unreadable lists are not written over`() {
        assertEquals(Effect.FAILED, call("list_save", "title" to "Uzun", "content" to "a".repeat(ChecklistStore.MAX_CONTENT + 1)).effect)
        assertTrue(store.all().isEmpty())
        values[ChecklistStore.KEY] = "{bozuk"
        assertEquals(Effect.FAILED, call("list_save", "title" to "Yeni", "content" to "x").effect)
        assertEquals("{bozuk", values[ChecklistStore.KEY])
        assertEquals(Effect.FAILED, call("list_find").effect)
    }
}

private object NoAsk : ToolContext {
    override suspend fun requestApproval(
        title: String,
        detail: String,
    ) = error("nothing here asks")
}
