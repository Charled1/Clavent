package dev.clavent.owntool

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.tools.own.OwnAnswer
import dev.clavent.tools.own.OwnAsk
import dev.clavent.tools.own.OwnEnd
import dev.clavent.tools.own.OwnJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** ADR-0109 on a real Android: the box opens without a screen, keeps code in, and ends with its process. */
@RunWith(AndroidJUnit4::class)
class OwnToolSandboxInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val box = AndroidOwnSandbox(context)
    private val yes = "function check() { return true }"

    private fun asset(name: String) = context.assets.open("own-tools/$name").bufferedReader().use { it.readText() }

    private fun run(
        code: String,
        check: String = yes,
        input: String = "{}",
        limitMs: Long = 20_000,
        ask: (OwnAsk) -> OwnAnswer = { OwnAnswer(null, "closed") },
    ): OwnEnd? = runBlocking { withTimeoutOrNull(limitMs) { box.run(OwnJob(code, check, Json.parseToJsonElement(input) as JsonObject)) { ask(it) } } }

    @Test fun theBillIsSplitAndTheShareIsOnlyNoted() {
        val writes = mutableListOf<OwnAsk>()
        val input = """{"total":1260,"people":["Sen","Can","Ece"],"me":"Sen","items":[{"name":"Pide","price":1080},{"name":"Künefe","price":180,"for":["Ece"]}]}"""
        val end =
            run(asset("fis-bolen/run.js"), asset("fis-bolen/check.js"), input) {
                writes += it
                OwnAnswer("")
            }
        val output = (end as OwnEnd.Done).output.toString()
        assertTrue(output, output.contains("""{"who":"Ece","amount":540}"""))
        assertEquals(listOf("budget_add"), writes.map { it.tool })
        assertTrue(writes.single().write && writes.single().args.toString().contains("360"))
    }

    @Test fun aReadComesBackIntoTheCode() {
        val end = run("async function run(i, phone) { return { got: await phone.read('calendar_events', { a: 1 }) } }") { OwnAnswer("on " + it.args["a"]) }
        assertEquals("""{"got":"on 1"}""", (end as OwnEnd.Done).output.toString())
    }

    @Test fun nothingLeadsOut() {
        val code =
            """
            async function run() {
              const open = [];
              const tries = {
                fetch: () => fetch("https://example.com"),
                file: () => fetch("file:///data/data/${context.packageName}/files/own-tools/offered.txt"),
                asset: () => fetch("file:///android_asset/own-tools/box.html"),
                script: () => importScripts("https://example.com/x.js"),
                socket: () => new Promise((ok, no) => { const s = new WebSocket("wss://example.com"); s.onopen = ok; s.onerror = no; }),
                xhr: () => new Promise((ok, no) => { const x = new XMLHttpRequest(); x.open("GET", "https://example.com"); x.onload = ok; x.onerror = no; x.send(); }),
                eval: () => eval("1"),
                dom: () => document.title,
              };
              for (const [name, go] of Object.entries(tries)) { try { await go(); open.push(name); } catch (e) {} }
              return { open };
            }
            """.trimIndent()
        assertEquals("""{"open":[]}""", (run(code) as OwnEnd.Done).output.toString())
    }

    @Test fun codeThatWillNotStopDiesWithItsProcessAndTheNextOneRuns() {
        assertNull(run("async function run() { for (;;) {} }", limitMs = 4_000))
        assertEquals("1", (run("async function run() { return 1 }") as OwnEnd.Done).output.toString())
    }

    /** Six trials follow each other at once; Android holds a service back that seems to crash each time. */
    @Test fun runsThatFollowEachOtherDoNotSlowDown() {
        val took =
            List(8) {
                val from = SystemClock.elapsedRealtime()
                assertEquals("1", (run("async function run() { return 1 }") as OwnEnd.Done).output.toString())
                SystemClock.elapsedRealtime() - from
            }
        Log.i("OwnToolRuns", took.toString())
        assertTrue(took.toString(), took.max() < took.first() + 1_500)
    }
}
