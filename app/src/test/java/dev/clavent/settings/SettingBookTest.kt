package dev.clavent.settings

import dev.clavent.crew.areaSettings
import dev.clavent.engine.Crew
import dev.clavent.engine.CrewCard
import dev.clavent.engine.CrewState
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.health.MemoryHealthPrefs
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.settings.SettingBook.Outcome
import dev.clavent.sports.MemoryKv
import dev.clavent.sports.SportsPrefs
import dev.clavent.ui.chat.cardOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ADR-0131. */
class SettingBookTest {
    @get:Rule val folder = TemporaryFolder()

    private val s = AppSettings(FuturesSettingsTest.FakePrefs())
    private val sports = SportsPrefs(MemoryKv())
    private val health = MemoryHealthPrefs()
    private var crew = CrewState()
    private var now = 1_000_000L
    private val file by lazy { File(folder.root, "book.json") }
    private val asked = mutableListOf<String>()
    private var answer = false

    private fun book(settings: List<AreaSetting> = areaSettings(s, { sports }, { health })) = SettingBook(file, settings, { crew }, { now })

    private fun why(o: Outcome) = (o as Outcome.Refused).why

    private fun tool(
        b: SettingBook,
        name: String,
        vararg args: Pair<String, Any>,
    ) = runBlocking {
        val hand =
            object : CrewHand {
                override fun lock(owner: String) = null.also { crew = crew.copy(locked = crew.locked + owner) }

                override fun pause(owner: String) = null.also { crew = crew.copy(cards = crew.cards + (owner to CrewCard(pausedUntil = CrewCard.FOREVER))) }

                override fun undo(owner: String) = b.lastUndoable(owner)?.let { (b.undo(it) as? Outcome.Refused)?.why } ?: "x".takeIf { b.lastUndoable(owner) != null }
            }
        settingTools(b, hand) {
            asked += it
            answer
        }.single { it.name == name }
            .execute(JsonObject(args.associate { (k, v) -> k to if (v is Boolean) JsonPrimitive(v) else JsonPrimitive("$v") }), NO)
    }

    @Test fun `every setting has a real owner, a readable value it accepts and a key of its own`() {
        val b = book()
        b.settings.forEach {
            assertTrue(it.key, Crew.byId(it.owner) != null)
            assertTrue("${it.key} = ${it.read()}", it.accepts(it.read()))
            it.write(it.read())
            assertTrue(it.key, it.accepts(it.read()))
        }
    }

    @Test fun `a change is kept with old, new, reason and owner, and goes back`() {
        val done = book().set("digest_morning_time", "07:15", "Erken kalkıyorsun") as Outcome.Done
        assertEquals("07:15", s.digest.morningTime.value)
        // A new process reads the same record.
        val b = book()
        val kept = b.last("digest_morning_time")!!
        assertEquals(listOf("08:00", "07:15", "Erken kalkıyorsun", "gececi", ChangeResult.VERIFIED), listOf(kept.old, kept.new, kept.reason, kept.owner, kept.result))
        assertTrue(b.undo(done.change) is Outcome.Done)
        assertEquals("08:00", s.digest.morningTime.value)
        assertFalse(b.undoable(b.last("digest_morning_time")!!))
    }

    @Test fun `the agent does not bring back what the user put back, unless the user asks`() {
        val b = book()
        b.undo((b.set("auto_archive", (!s.autoArchive.value).toString(), "x") as Outcome.Done).change)
        val other = (!s.autoArchive.value).toString()
        assertTrue(b.set("auto_archive", other, "x") is Outcome.Refused)
        assertTrue(b.set("auto_archive", other, "x", asked = true) is Outcome.Done)
        b.undo(b.last("auto_archive")!!)
        now += SettingBook.UNDO_HOLD_MS + 1
        assertTrue(b.set("auto_archive", other, "x") is Outcome.Done)
    }

    @Test fun `an undo never writes over what the user chose since`() {
        val b = book()
        val c = (b.set("browser_idle_minutes", "9", "x") as Outcome.Done).change
        s.setBrowserIdleMinutes(20)
        assertTrue(b.undo(c) is Outcome.Refused)
        assertEquals(20, s.browserIdleMinutes.value)
    }

    @Test fun `a lock holds over a restart and whoever asks`() {
        assertTrue(book().lock("water_reminder", true))
        val b = book()
        assertTrue(why(b.set("water_reminder", "false", "x", asked = true, allowed = true)).contains("locked"))
        assertTrue(health.waterAsk())
        crew = CrewState(locked = setOf("spiker"))
        assertTrue(b.set("sports_lock_card", "false", "x", asked = true) is Outcome.Refused)
        assertTrue(b.set("digest_morning", "false", "x") is Outcome.Done)
    }

    @Test fun `less is free, more than the user chose is the user's`() {
        val b = book()
        assertTrue(b.set("goal_turns_day", "1", "x") is Outcome.Done)
        assertTrue("back up to the user's own", b.set("goal_turns_day", "3", "x") is Outcome.Done)
        assertTrue((b.set("goal_turns_day", "4", "x", asked = true) as Outcome.Refused).needsUser)
        assertEquals(3, s.goals.perDay.value)
        assertEquals(Effect.NEEDS_USER, tool(b, "crew_setting_change", "key" to "goal_turns_day", "value" to 4, "reason" to "x", "asked_by_user" to true).effect)
        answer = true
        assertEquals(Effect.CHANGED, tool(b, "crew_setting_change", "key" to "goal_turns_day", "value" to 4, "reason" to "x").effect)
        assertEquals(4, s.goals.perDay.value)
        // The user went lower by hand: that is the new ceiling.
        s.goals.setPerDay(2)
        assertTrue((b.set("goal_turns_day", "3", "x") as Outcome.Refused).needsUser)
    }

    @Test fun `taste moves only when the user asked, and every key has words of its own`() {
        val b = book()
        assertTrue(why(b.set("theme", "dark", "x")).contains("only when the user asks"))
        assertEquals(AppSettings.Theme.SYSTEM, s.theme.value)
        val done = b.set("theme", "dark", "Koyu istedin", asked = true) as Outcome.Done
        assertEquals(AppSettings.Theme.DARK, s.theme.value)
        assertEquals("${done.change.id} names the change", b.changes().first().id, done.change.id)
    }

    @Test fun `the step of the chat names the change, and only its own tool does`() {
        val b = book()
        val said = tool(b, "crew_setting_change", "key" to "digest_evening", "value" to "false", "reason" to "Tatil").text
        val id = b.changes().first().id
        assertEquals(id, SettingChanged.read("mcp__phone__crew_setting_change", said))
        assertNull(SettingChanged.read("web_fetch", said))
        assertNull(SettingChanged.read("crew_setting_change", "REFUSED: no"))
        val card = b.cardOf(id)!!
        assertEquals(listOf("true", "false", "Tatil", "false"), listOf(card.old, card.new, card.reason, card.now))
        assertTrue(card.undoable && !card.locked)
        b.lock("digest_evening", true)
        assertTrue(b.cardOf(id)!!.let { it.locked && !it.undoable })
        b.lock("digest_evening", false)
        b.undo(b.changes().first { it.id == id })
        assertEquals("true", b.cardOf(id)!!.now)
        assertNull(b.cardOf("00000000"))
    }

    @Test fun `a paused or missing agent changes nothing by itself`() {
        crew = CrewState(cards = mapOf("koc" to CrewCard(pausedUntil = now + 1), "fon" to CrewCard(out = true)))
        val b = book()
        assertTrue(b.set("goal_turns_day", "1", "x") is Outcome.Refused)
        assertTrue(b.set("invest_alerts", "false", "x") is Outcome.Refused)
        now += 2
        assertTrue(b.set("goal_turns_day", "1", "x") is Outcome.Done)
    }

    @Test fun `a change for a time ends by itself, but not over a lock or the user's own value`() {
        val b = book()
        b.set("digest_evening", "false", "Tatil", hours = 2)
        assertEquals(now + 2 * 3_600_000L, b.nextDue())
        b.sweep()
        assertFalse(s.digest.eveningOn.value)
        now += 2 * 3_600_000L
        book().sweep()
        assertTrue(s.digest.eveningOn.value)
        assertNull(b.nextDue())
        b.set("digest_evening", "false", "Tatil", hours = 2)
        b.lock("digest_evening", true)
        now += 2 * 3_600_000L
        b.sweep()
        assertFalse(s.digest.eveningOn.value)
    }

    @Test fun `a value that does not hold goes back and says so`() {
        var v = "1"
        val b = book(listOf(AreaSetting("k", "koc", "", listOf("1", "2", "3"), { v }, { v = if (it == "3") "2" else it })))
        assertTrue(why(b.set("k", "3", "x")).contains("did not hold"))
        assertEquals("1", v)
        assertEquals(ChangeResult.REVERTED, b.changes().single().result)
    }

    @Test fun `a process that died half way leaves the old value`() {
        var v = "1"
        val all =
            listOf(
                AreaSetting("k", "koc", "", listOf("1", "2"), { v }, {
                    v = it
                    error("gone")
                }),
            )
        // Only the first write of the book gets through: the change stays STARTED.
        file.writeText("""{"changes":[{"id":"a","key":"k","owner":"koc","old":"1","new":"2","reason":"x","at":1,"by":"koc"}]}""")
        v = "2"
        val b = book(listOf(AreaSetting("k", "koc", "", listOf("1", "2"), { v }, { v = it })))
        b.sweep()
        assertEquals("1", v)
        assertEquals(ChangeResult.REVERTED, b.changes().single().result)
        assertTrue(book(all).set("k", "2", "x") is Outcome.Refused)
    }

    @Test fun `an unreadable record refuses every change and keeps the file`() {
        file.writeText("{broken")
        val b = book()
        assertTrue(b.set("digest_evening", "false", "x", asked = true) is Outcome.Refused)
        assertFalse(b.lock("digest_evening", true))
        b.sweep()
        assertEquals("{broken", file.readText())
    }

    @Test fun `accounts, permissions and approval rules are no keys at all`() {
        val b = book()
        for (k in listOf("financeExempt", "disabledGroups", "workMode", "mindShare_health", "memoryKeepDays", "futuresOpen", "unlockEnabled", "voiceApproval")) {
            assertTrue(k, b.set(k, "true", "x", asked = true, allowed = true) is Outcome.Refused)
        }
    }

    @Test fun `undo, lock and pause in the chat, unlock only with the user's card`() {
        val b = book()
        tool(b, "crew_setting_change", "key" to "sports_lock_card", "value" to "false", "reason" to "Gece rahatsız etmesin")
        assertTrue(tool(b, "crew_settings", "agent" to "spiker").text.contains("Gece rahatsız etmesin"))
        assertEquals(Effect.CHANGED, tool(b, "crew_control", "action" to "undo", "key" to "sports_lock_card").effect)
        assertTrue(sports.lockCard())
        assertEquals(Effect.CHANGED, tool(b, "crew_control", "action" to "lock", "key" to "sports_lock_card").effect)
        assertEquals(Effect.NEEDS_USER, tool(b, "crew_control", "action" to "unlock", "key" to "sports_lock_card").effect)
        assertTrue(b.locked("sports_lock_card"))
        answer = true
        assertEquals(Effect.CHANGED, tool(b, "crew_control", "action" to "unlock", "key" to "sports_lock_card").effect)
        assertFalse(b.locked("sports_lock_card"))
        assertEquals(Effect.CHANGED, tool(b, "crew_control", "action" to "lock", "agent" to "spiker").effect)
        assertEquals("only the user opens a whole agent", Effect.FAILED, tool(b, "crew_control", "action" to "unlock", "agent" to "spiker").effect)
        assertEquals(2, asked.size)
    }

    @Test fun `an older tool is held to the same lock and ceiling and is written down`() =
        runBlocking {
            val b = book()
            val old =
                object : SimpleTool("old", "x", Risk.WRITE, "", {}) {
                    override suspend fun run(args: Args): ToolResult {
                        s.setMindNight(false)
                        s.setMindDayWakes(8)
                        s.goals.setPerDay(1)
                        return ToolResult("ok", Effect.CHANGED)
                    }
                }
            b.lock("mind_night", true)
            val t = BookedTool(old, b, "gececi", { listOf("mind_night", "mind_day_wakes", "goal_turns_day") }, { "gececi" in crew.locked })
            val said = t.execute(JsonObject(emptyMap()), NO).text
            assertTrue(said, said.contains("mind_night") && said.contains("mind_day_wakes"))
            assertTrue(s.mindNight.value)
            assertEquals(dev.clavent.signal.MindWake.DAY_LIMIT, s.mindDayWakes.value)
            assertEquals(1, s.goals.perDay.value)
            assertTrue(b.undoable(b.last("goal_turns_day")!!))
            crew = CrewState(locked = setOf("gececi"))
            s.goals.setPerDay(3)
            assertEquals(Effect.FAILED, t.execute(JsonObject(emptyMap()), NO).effect)
            assertEquals(3, s.goals.perDay.value)
        }

    private companion object {
        val NO =
            object : ToolContext {
                override suspend fun requestApproval(
                    title: String,
                    detail: String,
                ) = false
            }
    }
}
