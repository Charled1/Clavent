package dev.clavent.health

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.navpaths.ScreenView
import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0113 slice 5 against a made-up watch app. No real app, no real value. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WatchTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private var now = ms("2026-12-24T16:00")

    private fun ms(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()

    // -- a made-up watch app -----------------------------------------------------------------------------------------

    private var pressure = "118/76"
    private var pressureAt = "15:42"
    private var pulse = "72"
    private var heading = "Kan basıncı"
    private var page = "chat"
    private val asked = mutableListOf<String>()

    private fun n(
        text: String,
        x: Int,
        y: Int,
        clickable: Boolean = false,
        w: Int = 200,
    ) = UiNode("TextView", text, null, viewId = null, left = x, top = y, right = x + w, bottom = y + 40, clickable = clickable)

    private fun nodes(): List<UiNode> =
        when (page) {
            "home" -> listOf(n("Saat", 0, 0), n("Sağlık", 0, 100, clickable = true), n("Ayarlar", 0, 200, clickable = true))
            "health" ->
                listOf(
                    n(heading, 0, 100),
                    n("$pressure mmHg", 500, 100),
                    n(pressureAt, 800, 100),
                    n("Nabız", 0, 300),
                    n("$pulse bpm", 500, 300),
                    n("Oksijen", 0, 500),
                    n("97 %", 500, 500),
                )
            else -> listOf(n("Mesaj yaz", 0, 0))
        }

    private fun view() = nodes().let { l -> ScreenView(if (page == "chat") "dev.clavent" else "com.example.watch", l, l.indices.map { "e$it" }) }

    private suspend fun phone(
        name: String,
        args: JsonObject,
    ): ToolResult {
        asked += name
        when (name) {
            "app_open" -> page = "home"
            "screen_tap" -> {
                val i = (args["node"] as JsonPrimitive).contentOrNull!!.drop(1).toInt()
                if (nodes()[i].text == "Sağlık") page = "health"
            }
        }
        return ToolResult("ok", Effect.CHANGED)
    }

    private var ticks = 0L
    private val repo = InMemoryHealthRepo()
    private val prefs = MemoryHealthPrefs()
    private val store = MemoryWatchStore()
    private val desk = WatchDesk(repo, prefs, store, { now }, zone)
    private val walk = WatchWalk(read = { view() }, call = ::phone, now = { ticks }, pause = { ticks += it })
    private val tool = watchTools(desk, walk, { "Örnek Saat" }) { "Kaydedilsin mi?" }.single()
    private val cards = mutableListOf<String>()
    private var yes = true

    private suspend fun call(json: String) =
        tool.execute(
            Json.parseToJsonElement(json) as JsonObject,
            object : ToolContext {
                override suspend fun requestApproval(
                    title: String,
                    detail: String,
                ): Boolean {
                    cards += detail
                    return yes
                }
            },
        )

    private fun way(
        value: String = "118/76",
        time: String = "15:42",
        label: String = "Kan basıncı",
    ) = """{"action":"learn","steps":[{"action":"open","app":"com.example.watch"},{"action":"tap","target":"Sağlık"},
        {"action":"look","metric":"blood_pressure","label":"$label","value":"$value","time":"$time"},
        {"action":"look","metric":"pulse","label":"Nabız","value":"72 bpm"}]}"""

    private suspend fun all(m: HealthMetric) = repo.between(m, 0, Long.MAX_VALUE)

    // -- the tool ----------------------------------------------------------------------------------------------------

    @Test
    fun `nothing is opened before the user allows it`() =
        runBlocking {
            val r = call(way())
            assertEquals(Effect.NEEDS_USER, r.effect)
            assertTrue(r.text, r.text.startsWith("NOT_ALLOWED"))
            assertEquals(Effect.NEEDS_USER, call("""{"action":"read"}""").effect)
            assertTrue(asked.isEmpty())
        }

    @Test
    fun `learned once, it reads by itself and shows no number`() =
        runBlocking {
            desk.allow(true)
            val r = call(way())
            assertEquals(r.text, Effect.CHANGED, r.effect)
            assertEquals(listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.PULSE), store.read().metrics)
            val first = all(HealthMetric.BLOOD_PRESSURE).single()
            assertEquals(Reading(118.0, 76.0), first.reading)
            assertEquals(ms("2026-12-24T15:42"), first.takenAt)
            assertEquals("Örnek Saat", first.source)
            assertFalse("a watch is no cuff", first.judged)

            now = ms("2026-12-25T09:00")
            page = "chat"
            pressure = "131/84"
            pressureAt = "08:55"
            pulse = "66"
            val again = call("""{"action":"read"}""")
            assertEquals(again.text, Effect.CHANGED, again.effect)
            assertEquals(ms("2026-12-25T08:55"), all(HealthMetric.BLOOD_PRESSURE).last().takenAt)
            assertEquals(66.0, all(HealthMetric.PULSE).last().reading.v1, 0.0)
            listOf("131", "84", "66").forEach { assertFalse(again.text, it in again.text) }

            page = "chat"
            assertEquals("the same readings once more", Effect.NO_CHANGE, call("""{"action":"read"}""").effect)
            assertEquals(2, all(HealthMetric.BLOOD_PRESSURE).size)
            assertEquals(2, all(HealthMetric.PULSE).size)
        }

    @Test
    fun `an example that is not on the screen teaches nothing`() =
        runBlocking {
            desk.allow(true)
            listOf(way(value = "120/80"), way(time = "14:00"), way(label = "Tansiyon")).forEach { w ->
                page = "chat"
                val r = call(w)
                assertEquals(r.text, Effect.FAILED, r.effect)
                assertTrue(r.text, "step 3" in r.text)
            }
            assertNull(store.read().path)
            assertTrue(all(HealthMetric.BLOOD_PRESSURE).isEmpty())
        }

    @Test
    fun `a changed screen stops it and writes nothing`() =
        runBlocking {
            desk.allow(true)
            call(way())
            page = "chat"
            heading = "Damar"
            pressure = "190/130"
            val r = call("""{"action":"read"}""")
            assertEquals(r.text, Effect.FAILED, r.effect)
            assertTrue(store.read().lost)
            assertEquals(1, all(HealthMetric.BLOOD_PRESSURE).size)
            assertFalse(r.text, "190" in r.text)
            heading = "Kan basıncı"
            page = "chat"
            call("""{"action":"read"}""")
            assertFalse(store.read().lost)
        }

    @Test
    fun `a page without a number is no changed screen`() =
        runBlocking {
            desk.allow(true)
            call(way())
            page = "chat"
            pressure = "--/--"
            pulse = "80"
            val r = call("""{"action":"read"}""")
            assertTrue(r.text, "none for blood_pressure" in r.text)
            assertFalse(store.read().lost)
            assertEquals(listOf("pulse"), store.read().brought)
            assertEquals(1, all(HealthMetric.BLOOD_PRESSURE).size)
        }

    @Test
    fun `it asks where the user wants to be asked and skips what is not tracked`() =
        runBlocking {
            desk.allow(true)
            prefs.setAuto(HealthMetric.PULSE, false)
            yes = false
            call(way())
            assertEquals(1, cards.size)
            assertTrue(all(HealthMetric.PULSE).isEmpty())
            prefs.setTracked(HealthMetric.BLOOD_PRESSURE, false)
            page = "chat"
            pressure = "125/80"
            call("""{"action":"read"}""")
            assertEquals(1, all(HealthMetric.BLOOD_PRESSURE).size)
            assertTrue(runCatching { runBlocking { call(way()) } }.exceptionOrNull() is ToolArgumentException)
        }

    @Test
    fun `a way holds only moves and looks, and begins with the app`() =
        runBlocking {
            desk.allow(true)
            listOf(
                """{"action":"learn"}""",
                """{"action":"learn","steps":[{"action":"open","app":"x.y"}]}""",
                """{"action":"learn","steps":[{"action":"tap","target":"Sağlık"},{"action":"look","metric":"pulse","label":"Nabız","value":"72"}]}""",
                """{"action":"learn","steps":[{"action":"open","app":"x.y"},{"action":"type","value":"a"},{"action":"look","metric":"pulse","label":"Nabız","value":"72"}]}""",
                """{"action":"learn","steps":[{"action":"open","app":"x.y"},{"action":"key","key":"home"},{"action":"look","metric":"pulse","label":"Nabız","value":"72"}]}""",
            ).forEach { assertTrue(it, runCatching { runBlocking { call(it) } }.exceptionOrNull() is ToolArgumentException) }
            assertTrue(asked.isEmpty())
        }

    @Test
    fun `taking the permission back leaves nothing`() =
        runBlocking {
            desk.allow(true)
            call(way())
            desk.allow(false)
            assertEquals(WatchMemory(), store.read())
            assertEquals("the readings stay", 1, all(HealthMetric.PULSE).size)
        }

    @Test
    fun `the way survives a restart, sealed and without a value`() =
        runBlocking {
            desk.allow(true)
            call(way())
            val context = ApplicationProvider.getApplicationContext<Context>()
            var sealed = ""
            val cipher =
                object : FieldCipher {
                    override fun encrypt(plain: String) = plain.also { sealed = it }.reversed()

                    override fun decrypt(cipher: String) = cipher.reversed()
                }
            SharedWatchStore(context, cipher).write(store.read())
            assertEquals(store.read(), SharedWatchStore(context, cipher).read())
            listOf("118", "76", "15:42").forEach { assertFalse(it, it in sealed) }
            context.getSharedPreferences("health_watch", 0).edit().putString("all", "rubbish").commit()
            assertEquals(WatchMemory(), SharedWatchStore(context, cipher).read())
        }

    // -- reading a text ------------------------------------------------------------------------------------------------

    @Test
    fun `one number or none`() {
        fun r(
            m: HealthMetric,
            t: String,
        ) = WatchEye.reading(m, t)?.let { if (it.v2 != null) "${it.v1.toInt()}/${it.v2!!.toInt()}" else BigDecimal("${it.v1}").stripTrailingZeros().toPlainString() }
        assertEquals("118/76", r(HealthMetric.BLOOD_PRESSURE, "118 / 76 mmHg 15:42"))
        assertNull("a date", r(HealthMetric.BLOOD_PRESSURE, "24/12"))
        assertNull("a full date", r(HealthMetric.BLOOD_PRESSURE, "24/12/2026"))
        assertNull(r(HealthMetric.BLOOD_PRESSURE, "118/76 124/80"))
        assertEquals("72", r(HealthMetric.PULSE, "Nabız 72 bpm 15:42"))
        assertNull("a range", r(HealthMetric.PULSE, "58-110"))
        assertEquals("97", r(HealthMetric.SPO2, "SpO2 97%"))
        assertEquals("5432", r(HealthMetric.STEPS, "5.432 / 8.000 adım"))
        assertEquals("12850", r(HealthMetric.STEPS, "12,850"))
        assertEquals("432", r(HealthMetric.SLEEP, "7 sa 12 dk"))
        assertEquals("365", r(HealthMetric.SLEEP, "6h 5m"))
        assertNull("went to bed", r(HealthMetric.SLEEP, "23:10"))
        assertNull(r(HealthMetric.SLEEP, "00:20 - 07:32"))
        assertEquals("81.4", r(HealthMetric.WEIGHT, "81,4 kg"))
    }

    @Test
    fun `a time is read as written or not at all`() {
        fun t(s: String) = WatchEye.time(s, now, zone)
        assertEquals(ms("2026-12-24T15:42"), t("15:42"))
        assertEquals("not yet today", ms("2026-12-23T23:10"), t("23:10"))
        assertEquals(ms("2026-12-23T08:05"), t("Dün 08:05"))
        assertEquals(ms("2026-12-24T15:42"), t("Bugün, 3:42 PM"))
        assertEquals(ms("2026-12-20T07:00"), t("20.12.2026 07:00"))
        assertEquals("month first", ms("2026-12-20T07:00"), t("12-20 07:00"))
        assertEquals(ms("2026-12-20T07:00"), t("2026/12/20 07:00:31"))
        assertEquals(ms("2026-12-22T07:00"), t("22 Ara 07:00"))
        assertEquals(ms("2026-12-22T07:00"), t("Dec 22, 2026 07:00"))
        assertEquals(now - 5 * MINUTE_MS, t("5 dk önce"))
        assertEquals(now - 120 * MINUTE_MS, t("2 saat önce"))
        assertNull("two months fit", t("05.08 07:00"))
        assertNull("in the future", t("31.12.2026 07:00"))
        assertNull(t("Son ölçüm"))
        assertNull("from and to", t("15:00 - 15:42"))
        assertNotNull("a temperature is no date", t("36.5 15:42"))
    }

    @Test
    fun `a neighbour's number is never taken for a missing one`() {
        fun screen(
            pulse: String,
            shift: Int = 0,
        ) = listOf(n("Nabız", 0, 100 + shift), n(pulse, 500, 100 + shift), n("Oksijen", 0, 180 + shift), n("97", 500, 180 + shift))
        val spot = WatchEye.learn(screen("72"), HealthMetric.PULSE, "Nabız", "72", null, now, zone).getOrThrow()
        assertEquals(66.0, WatchEye.look(screen("66", shift = 900), spot, now, zone).reading!!.v1, 0.0)
        assertEquals(WatchLook(true), WatchEye.look(screen("--"), spot, now, zone))
        assertEquals("the name twice", WatchLook(false), WatchEye.look(screen("66") + n("Nabız", 0, 700), spot, now, zone))
        assertTrue(WatchEye.learn(screen("72"), HealthMetric.PULSE, "Nabız", "71", null, now, zone).isFailure)
    }

    @Test
    fun `one element that says it all`() {
        val card = { v: String -> listOf(n("Kan basıncı\n$v mmHg\n15:42", 0, 100), n("Nabız\n72", 0, 300)) }
        val spot = WatchEye.learn(card("118/76"), HealthMetric.BLOOD_PRESSURE, "Kan basıncı", "118/76", "15:42", now, zone).getOrThrow()
        val seen = WatchEye.look(card("125/81"), spot, now, zone)
        assertEquals(Reading(125.0, 81.0) to ms("2026-12-24T15:42"), seen.reading to seen.takenAt)
    }
}
