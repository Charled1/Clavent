package dev.clavent.owntool

import dev.clavent.chat.ChatItem
import dev.clavent.chat.toolsProposedInLastTurn
import dev.clavent.policy.AutoPolicy
import dev.clavent.tools.own.OwnAnswer
import dev.clavent.tools.own.OwnEnd
import dev.clavent.tools.own.OwnJob
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnToolRules
import dev.clavent.ui.chat.toolCards
import dev.clavent.ui.owntools.doorWord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The lines between the box and the app, the tools that come with the app, and how one that waits is shown (ADR-0109). */
class OwnToolBoxTest {
    @Test fun `a line from the box is an ask or an end, and anything odd is an end`() {
        val ask = BoxLine.of("""{"ask":"read","id":3,"tool":"calendar_events","args":{"from":"2026-12-24"}}""") as BoxLine.Ask
        assertEquals(3L, ask.id)
        assertEquals("calendar_events", ask.ask.tool)
        assertEquals("2026-12-24", (ask.ask.args["from"] as JsonPrimitive).content)
        assertTrue((BoxLine.of("""{"ask":"write","id":0,"tool":"budget_add","args":{}}""") as BoxLine.Ask).ask.write)
        assertEquals(JsonPrimitive(5), ((BoxLine.of("""{"ask":"end","ok":true,"output":5}""") as BoxLine.End).end as OwnEnd.Done).output)
        assertEquals("no", ((BoxLine.of("""{"ask":"end","ok":false,"why":"no"}""") as BoxLine.End).end as OwnEnd.Failed).why)
        for (odd in listOf("", "null", "[]", "{", """{"ask":"buy"}""", """{"ask":"read","tool":"x","args":[]}""", """{"ask":"end","ok":true,"output":null}""")) {
            assertTrue(odd, (BoxLine.of(odd) as BoxLine.End).end is OwnEnd.Failed)
        }
    }

    @Test fun `the box gets the job and the answer, a refusal as a reason`() {
        val job = Json.parseToJsonElement(boxJob(OwnJob("c", "k", JsonObject(mapOf("a" to JsonPrimitive(1)))))) as JsonObject
        assertEquals("""{"code":"c","check":"k","input":{"a":1}}""", job["job"].toString())
        assertEquals("""{"id":2,"text":""}""", boxAnswer(2, OwnAnswer("")))
        assertEquals("""{"id":2,"why":"closed"}""", boxAnswer(2, OwnAnswer(null, "closed")))
    }

    @Test fun `the tools that come with the app follow the same rules`() {
        val dirs = File("src/main/assets/own-tools").listFiles { f -> f.isDirectory }.orEmpty()
        assertEquals(setOf("fis-bolen", "bos-saatler"), dirs.map { it.name }.toSet())
        for (dir in dirs) {
            val tool = seedTool(File(dir, "tool.json").readText(), File(dir, "run.js").readText(), File(dir, "check.js").readText(), "Ad", "Ne yapar")
            assertEquals(dir.name, tool.id)
            assertNull(dir.name, OwnToolRules.problem(tool))
        }
    }

    @Test fun `every phone tool on the list has a word for the user and is known to the auto mode`() {
        val other = doorWord("something_else")
        for (tool in OwnToolRules.READS + OwnToolRules.WRITES) assertNotEquals(tool, other, doorWord(tool))
        for (tool in OwnToolRules.WRITES) assertTrue(tool, tool in AutoPolicy.AUTO_OK)
    }

    @Test fun `one that waits is a card of its own and a new text is a new card`() {
        val dir = File("src/main/assets/own-tools/fis-bolen")
        val tool = seedTool(File(dir, "tool.json").readText(), "run budget_add", "check", "Fiş bölen", "Böler").copy(writtenAt = 7)
        val cards = toolCards(listOf(OwnShelf("fis-bolen", waiting = tool), OwnShelf("x", live = tool))) { "$it?" }
        assertEquals(listOf("tool:fis-bolen:7"), cards.map { it.id })
        assertEquals("Fiş bölen?", cards.single().title)
        assertEquals("fis-bolen", cards.single().ownTool)
        assertTrue(cards.single().pending && cards.single().attention)
    }

    @Test fun `the chat says which tool the last turn put in front of the user`() {
        val told = "All 5 samples passed. \"Fiş bölen\" (id fis-bolen) now waits for the user's approval in Settings."

        fun step(
            key: String,
            name: String,
            text: String,
        ) = ChatItem.Tool(key, name, "", text)
        val items = listOf(step("1", "own_tool_propose", told), ChatItem.User("2", "devam"), step("3", "own_tool_propose", "Not proposed: 1 of 5 samples failed."), step("4", "own_tool_propose", told))
        assertEquals(listOf("fis-bolen" to "Fiş bölen"), toolsProposedInLastTurn(items))
        assertTrue(toolsProposedInLastTurn(items.take(3)).isEmpty())
    }
}
