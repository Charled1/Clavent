package dev.clavent.acceptance

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.brain.*
import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillImport
import dev.clavent.engine.BridgeSample
import dev.clavent.engine.CrewAction
import dev.clavent.engine.CrewStore
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ReadRecovery
import dev.clavent.futures.*
import dev.clavent.mcp.*
import dev.clavent.navpaths.Demonstration
import dev.clavent.tools.screen.ScreenHandover
import dev.clavent.tools.screen.recordDemonstrationClick
import dev.clavent.ui.futures.CandleChart
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Synthetic fixtures only. All multi-stage operations require an explicit phase in the isolated test variant. */
@RunWith(AndroidJUnit4::class)
class LocalAcceptanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.filesDir, "acceptance").apply { mkdirs() }
    private val args = JsonObject(emptyMap())
    private val phase get() = InstrumentationRegistry.getArguments().getString("phase")

    @Test fun fixture() =
        runBlocking {
            check(context.packageName.endsWith(".forge"))
            when (phase) {
                "charts" -> {
                    assertTrue(ChartGeometry.nativeReady)
                    assertEquals(25f, ChartGeometry.axis(3, 4, 100f, origin = 2), 0.001f)
                    assertEquals(75f, ChartGeometry.axis(1, 4, 0f, 100f), 0.001f)
                    assertEquals(50f, ChartGeometry.axis(1, 0, 100f), 0.001f)
                    assertEquals(100f, ChartGeometry.axis(3, 2, 100f, clip = true), 0.001f)
                    assertEquals(-50f, ChartGeometry.axis(-1, 2, 100f), 0.001f)
                }
                "arm" -> arm()
                "indicators" -> indicators()
                "candles" -> candles()
                "legacy" -> {
                    val file = CrewStore.fileIn(root)
                    file.parentFile!!.mkdirs()
                    file.writeText("""{"areas":["budget"],"cards":{"spiker":{"out":true},"fon":{"limitCents":10,"provider":"sample","model":"local"}}}""")
                    val store = CrewStore(root)
                    assertNull(store.control("spiker", CrewAction.LOCK, store.state(), false))
                }
                "reopen" -> {
                    val store = CrewStore(root)
                    val state = store.state()
                    assertEquals(setOf("budget"), state.areas)
                    assertTrue("spiker" in state.locked && state.card("spiker").out)
                    assertEquals(10, state.card("fon").limitCents)
                    assertEquals("sample", state.card("fon").provider)
                    assertFalse(store.templates().any { it.id == "spiker" })
                }
                "airplane" -> {
                    val probe = dev.clavent.chat.AndroidNetworkProbe(context)
                    assertFalse(probe.isOnline())
                    val model =
                        object : dev.clavent.chat.NanoTextModel {
                            override suspend fun isAvailable() = true

                            override suspend fun generate(prompt: String) = "DATE"
                        }
                    val runner = dev.clavent.chat.OfflineFallbackRunner(model, probe::isOnline, { true }, { "offline" })
                    java.time.LocalDate.parse(runner.clockRead("today", false)!!)
                    assertNull(runner.clockRead("today", true))
                }
                "accessibility" -> accessibility()
                "export" -> {
                    assertTrue(BrainNative.available)
                    val demo = Demonstration()
                    demo.begin("org.sample")
                    demo.click("org.sample", "org.sample:id/password", false)
                    demo.click("org.sample", "org.sample:id/history", false)
                    demo.click("org.sample", "org.sample:id/private", true)
                    val steps = demo.stop()
                    demo.click("org.sample", "org.sample:id/after", false)
                    assertTrue(demo.stop().isEmpty())
                    assertTrue(steps.single().contains("history"))
                    val source = SkillDrafts(root)
                    source.save("history", "Read history", steps.single())
                    val draft = source.list().single().copy(declarations = listOf("test-phone", "1", "[screen_read]"))
                    File(root, "SKILL.md").writeText(SkillImport.export(draft))
                    assertFalse(File(root, "dsh-home/skills/history").exists())
                }
                "import" -> {
                    val preview = (SkillImport.parse(File(root, "SKILL.md").readBytes()) as SkillImport.Result.Ok).preview
                    assertEquals("test-phone", preview.declaredSource)
                    assertEquals("1", preview.version)
                    assertEquals("[screen_read]", preview.permissions)
                    assertTrue(preview.body.contains("history"))
                    SkillDrafts(root).importPreview(preview)
                    assertFalse(File(root, "dsh-home/skills/history").exists())
                }
                "read" -> {
                    val call = """{"callId":"c","tool":"task_list","class":"read","arguments":{}}"""
                    File(root, "beyin").mkdirs()
                    File(root, "beyin/s.jsonl").writeText(
                        """
                        {"type":"turn/started","turnId":"t","data":{"clientMessageId":"m"}}
                        {"type":"message/completed","turnId":"t","data":{"calls":[$call]}}
                        {"type":"call/started","turnId":"t","data":$call}
                        """.trimIndent(),
                    )
                    File(root, "read-recovery").mkdirs()
                    File(root, "read-recovery/s").writeText(UnknownLedger.key("m|${DshRoute.DEFAULT}|c", "task_list", args))
                    pauseForExternalStop("read")
                }
                "order" -> {
                    assertEquals(PaperCouncil.Result.RECORDED, paperOrder())
                    pauseForExternalStop("order")
                }
                "orderAgain" -> {
                    repeat(3) { assertEquals(PaperCouncil.Result.DUPLICATE, paperOrder()) }
                    assertEquals(1, File(root, "paper").listFiles()!!.size)
                }
                "resume" -> {
                    val recovery = ReadRecovery(root)
                    assertNull(recovery.take("other", "m", DshRoute.DEFAULT))
                    assertNotNull(recovery.take("s", "m", DshRoute.DEFAULT))
                    assertNull(recovery.take("s", "m", DshRoute.DEFAULT))
                }
                "write" ->
                    PendingWrites(File(root, "writes")).guard("sample_send", args) { retry ->
                        assertFalse(retry)
                        pauseForExternalStop("write")
                        error("stop expected")
                    }
                "verify" ->
                    PendingWrites(File(root, "writes")).guard("sample_send", args) { retry ->
                        assertTrue(retry)
                        CallOutcome(ToolResult("not repeated", Effect.NEEDS_USER), true)
                    }
                "pending", "deliver" -> {
                    val queue = BridgeSample(File(root, "queue"))
                    val result =
                        queue.request("pc", "test", true) { _, input ->
                            if (phase == "pending") {
                                null
                            } else {
                                val receipt = rpc("bridge_submit", input)
                                ToolResult(untrusted("pc", receipt.toString()), Effect.CHANGED)
                            }
                        }
                    assertEquals(if (phase == "pending") BridgeSample.Status.PENDING else BridgeSample.Status.COMPLETED, result)
                }
                "claim" -> {
                    rpc("bridge_claim", """{"id":"handoff","request":"start","revision":0,"owner":"phone"}""")
                    rpc("bridge_claim", """{"id":"handoff","request":"move","revision":1,"owner":"phone","next":"tablet"}""")
                }
                "checkpoint" -> {
                    val saved = rpc("bridge_checkpoint", """{"id":"handoff","request":"save","owner":"tablet","revision":2,"text":"done"}""")
                    assertEquals(3, saved.getValue("revision").jsonPrimitive.int)
                }
                "fenced" -> {
                    rpc("bridge_checkpoint", """{"id":"handoff","request":"late","owner":"phone","revision":3,"text":"wrong"}""", true)
                    assertEquals(3, rpc("bridge_status", """{"id":"handoff"}""").getValue("history").jsonArray.size)
                }
                "editA", "editB" -> File(root, "offline.txt").writeText(phase!!)
                "sync" -> {
                    val body = File(root, "offline.txt").readText()
                    val save = rpc("bridge_version", """{"id":"file","request":"$body","revision":0,"text":"$body"}""")
                    assertEquals(body == "editB", save.getValue("conflict").jsonPrimitive.boolean)
                }
                "restore" -> {
                    val doc = rpc("bridge_status", """{"id":"file"}""")
                    assertEquals(listOf("editA", "editB"), doc.getValue("history").jsonArray.map { it.jsonObject.getValue("body").jsonPrimitive.content })
                    rpc("bridge_version", """{"id":"file","revision":1,"request":"restore","restore":2}""")
                    val restored = rpc("bridge_status", """{"id":"file"}""")
                    assertEquals("editB", restored.getValue("history").jsonArray.last().jsonObject.getValue("body").jsonPrimitive.content)
                }
                null -> Unit
                else -> error("Unknown test phase")
            }
            Unit
        }

    /** Two sessions deliberately reuse a provider call ID. No network or device tools. */
    private suspend fun arm() {
        assertTrue(BrainNative.available)
        val gate = ScreenHandover()
        val owner = Any()
        val pending = gate.ticket()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = mapOf("one" to CompletableDeferred<Unit>(), "two" to CompletableDeferred<Unit>())
        val stopped = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<String>()
        val directory = File(root, "native-" + System.nanoTime())
        val brain =
            Brain(
                scope,
                BrainModel { session, _, _, _ ->
                    if (!started.getValue(session).isCompleted) {
                        BrainSays("", listOf(BrainCall("same", "task_list", args, write = false)))
                    } else {
                        BrainSays("done")
                    }
                },
                BrainTools { session, _, _ ->
                    started.getValue(session).complete(Unit)
                    if (session == "one") {
                        try {
                            awaitCancellation()
                        } finally {
                            stopped.complete(Unit)
                        }
                    }
                    release.await()
                    BrainDid("NO_CHANGE", "local")
                },
            ) { BrainNative(directory, it) }
        try {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                brain.events.collect { event ->
                    if (event.session == "two" && event.type == "turn/ended") {
                        completed.complete(event.data.getValue("reason").jsonPrimitive.content)
                    }
                }
            }
            withTimeout(30000) {
                brain.start()
                brain.create("one")
                brain.create("two")
                val turn = brain.say("one", "m1", "test")
                brain.say("two", "m2", "test")
                started.values.forEach { it.await() }
                gate.take()
                assertFalse(gate.permits(pending, owner, false))
                brain.cancel("one", turn)
                stopped.await()
                gate.resume()
                gate.observed(pending, owner)
                assertFalse(gate.permits(gate.ticket(), owner, false))
                val fresh = gate.ticket()
                gate.observed(fresh, owner)
                assertTrue(gate.permits(fresh, owner, false))
                release.complete(Unit)
                assertEquals("completed", completed.await())
            }
        } finally {
            brain.close()
            scope.cancel()
        }
    }

    /** ARM must give the same bits as the Kotlin rules the tests on the computer hold Blood against. */
    private fun indicators() {
        assertTrue(ChartGeometry.nativeReady)
        var x = 68_000.0
        val closes = List(1500) { i -> x.also { x *= 1 + ((i * 7919) % 101 - 50) / 10_000.0 } }
        val k = 2.0 / 15
        var ema = closes.take(14).average()
        var gain = 0.0
        var loss = 0.0
        for (i in 1..14) (closes[i] - closes[i - 1]).let { if (it > 0) gain += it else loss -= it }
        gain /= 14
        loss /= 14
        val blood = Indicators.ema(closes, 14)
        val rsi = Indicators.rsi(closes, 14)
        assertEquals(ema, blood[13]!!, 0.0)
        for (i in 14 until closes.size) {
            ema = closes[i] * k + ema * (1 - k)
            if (i > 14) {
                val d = closes[i] - closes[i - 1]
                gain = (gain * 13 + maxOf(d, 0.0)) / 14
                loss = (loss * 13 + maxOf(-d, 0.0)) / 14
            }
            assertEquals(ema, blood[i]!!, 0.0)
            assertEquals(100.0 - 100.0 / (1 + gain / loss), rsi[i]!!, 0.0)
        }
    }

    /** The real chart on a real screen: made-up prices, real touches, a picture in the files folder. */
    private fun candles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // The daily app beside this one keeps its accessibility service.
        val ui = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        var price = 68_000.0
        val bars =
            List(300) { i ->
                val open = price
                price *= 1 + ((i * 7919) % 101 - 49) / 12_000.0
                Candle(1_798_000_000_000L + i * 3_600_000L, open, maxOf(open, price) * 1.002, minOf(open, price) * 0.998, price, 1.0)
            }
        val last = bars.last().close
        val input =
            ChartInput(
                bars,
                listOf(Drawing(DrawingType.TREND_LINE, listOf(bars[240].openTime to bars[240].low, bars[299].openTime to bars[299].low), "trend")),
                listOf(Position("p", Kind.PAPER, null, "BTCUSDT", Side.LONG, last * 0.998, 1.0, last * 0.99, last * 1.005, 1L, 1L)),
            )

        fun read(): android.view.accessibility.AccessibilityNodeInfo {
            fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
                if (n == null || n.contentDescription?.contains("RSI 14") == true) return n
                return (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it)) }
            }
            repeat(50) {
                find(ui.rootInActiveWindow)?.let { return it }
                Thread.sleep(100)
            }
            error("no chart on the screen")
        }
        val finger = Array(2) { android.view.MotionEvent.PointerProperties().apply { id = it } }

        fun touch(
            down: Long,
            action: Int,
            vararg at: Pair<Float, Float>,
        ) {
            val where =
                Array(at.size) { i ->
                    android.view.MotionEvent.PointerCoords().apply {
                        x = at[i].first
                        y = at[i].second
                        pressure = 1f
                        size = 1f
                    }
                }
            val now = android.os.SystemClock.uptimeMillis()
            val event = android.view.MotionEvent.obtain(down, now, action, at.size, finger, where, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            check(ui.rootInActiveWindow?.packageName == context.packageName) { "another app came to the front" }
            assertTrue(ui.injectInputEvent(event, true))
            event.recycle()
        }

        fun settled(before: CharSequence): String {
            repeat(30) {
                read().contentDescription.toString().takeIf { it != before.toString() }?.let { return it }
                Thread.sleep(100)
            }
            return before.toString()
        }

        fun photo(name: String) = File(root, name).outputStream().use { ui.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ClaventTheme(
                        dev.clavent.settings.AppSettings.Theme.DARK,
                    ) { CandleChart(input, Timeframe.H1, Modifier.fillMaxSize().background(Cp.colors.bgBase).safeDrawingPadding()) }
                }
            }
            val box = android.graphics.Rect().also { read().getBoundsInScreen(it) }
            val newest = read().contentDescription.toString()
            photo("candles.png")
            val y = box.exactCenterY()
            val start = box.left + box.width() * 0.3f
            val down = android.os.SystemClock.uptimeMillis()
            touch(down, android.view.MotionEvent.ACTION_DOWN, start to y)
            touch(down, android.view.MotionEvent.ACTION_UP, start to y)
            val held = settled(newest)
            assertNotEquals("a tap reads another candle", newest, held)
            val pan = android.os.SystemClock.uptimeMillis()
            touch(pan, android.view.MotionEvent.ACTION_DOWN, start to y)
            for (i in 1..10) touch(pan, android.view.MotionEvent.ACTION_MOVE, (start + i * box.width() * 0.04f) to y)
            touch(pan, android.view.MotionEvent.ACTION_UP, (start + box.width() * 0.4f) to y)
            val older = settled(held)
            assertNotEquals("a drag brings older candles under the cursor", held, older)
            val mid = box.left + box.width() * 0.45f
            val pinch = android.os.SystemClock.uptimeMillis()
            touch(pinch, android.view.MotionEvent.ACTION_DOWN, (mid - 40) to y)
            touch(pinch, android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), (mid - 40) to y, (mid + 40) to y)
            for (i in 1..10) touch(pinch, android.view.MotionEvent.ACTION_MOVE, (mid - 40 - i * 15f) to y, (mid + 40 + i * 15f) to y)
            touch(pinch, android.view.MotionEvent.ACTION_POINTER_UP or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), (mid - 190) to y, (mid + 190) to y)
            touch(pinch, android.view.MotionEvent.ACTION_UP, (mid - 190) to y)
            instrumentation.waitForIdleSync()
            Thread.sleep(400)
            photo("candles-near.png")
        }
    }

    private fun accessibility() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ui = instrumentation.uiAutomation
        val original = ui.serviceInfo
        val changed = ui.serviceInfo
        changed.flags = changed.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        ui.serviceInfo = changed
        val demo = Demonstration()
        try {
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                scenario.onActivity { activity ->
                    val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    panel.addView(
                        Button(activity).apply {
                            id = R.id.widget_ask
                            text = "Example"
                        },
                    )
                    panel.addView(
                        EditText(activity).apply {
                            id = R.id.widget_voice
                            hint = "Editable"
                        },
                    )
                    activity.setContentView(panel)
                }
                instrumentation.waitForIdleSync()

                fun click(id: Int) {
                    val event =
                        ui.executeAndWaitForEvent({
                            scenario.onActivity {
                                val view = it.findViewById<android.view.View>(id)
                                check(view.isShown)
                                view.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED)
                            }
                        }, { it.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && it.packageName == context.packageName }, 15000)
                    try {
                        assertEquals(context.resources.getResourceName(id), event.source?.viewIdResourceName)
                        recordDemonstrationClick(demo, event)
                    } finally {
                        @Suppress("DEPRECATION")
                        event.recycle()
                    }
                }
                demo.begin(context.packageName)
                click(R.id.widget_voice)
                click(R.id.widget_ask)
                val steps = demo.stop()
                click(R.id.widget_ask)
                assertTrue(demo.stop().isEmpty())
                assertTrue(steps.single().contains("widget_ask"))
                val drafts = SkillDrafts(root)
                drafts.save("example", "Example", steps.single())
                assertTrue(drafts.list().isNotEmpty())
                assertFalse(File(root, "dsh-home/skills/example").exists())
            }
        } finally {
            ui.serviceInfo = original
        }
    }

    /** A simulated order with made-up votes; no exchange client exists on this path. */
    private fun paperOrder(): PaperCouncil.Result {
        val idea = PaperCouncil.Idea("phone", "demo", "TEST", Side.LONG, 1, Long.MAX_VALUE)
        val votes = Seat.entries.map { Ballot(it, true) }
        return PaperCouncil.simulate(File(root, "paper"), idea, idea, votes, PaperCouncil.Check.entries.toSet(), Long.MAX_VALUE, System.currentTimeMillis())
    }

    private fun pauseForExternalStop(tag: String) {
        File(root, "$tag.ready").writeText("ready")
        Thread.sleep(60000)
        error("Stop not received")
    }

    private fun rpc(
        name: String,
        json: String,
        refused: Boolean = false,
    ) = rpc(name, Json.parseToJsonElement(json).jsonObject, refused)

    private fun rpc(
        name: String,
        input: JsonObject,
        refused: Boolean = false,
    ): JsonObject {
        val request =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "tools/call")
                putJsonObject("params") {
                    put("name", name)
                    put("arguments", input)
                }
            }
        val conn = URL("http://127.0.0.1:18790/mcp").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Authorization", "Bearer " + File(root, "pair").readText().trim())
            conn.doOutput = true
            conn.outputStream.use { it.write(request.toString().toByteArray()) }
            val result = Json.parseToJsonElement(conn.inputStream.bufferedReader().use { it.readText() }).jsonObject.getValue("result").jsonObject
            assertEquals(refused, result["isError"]?.jsonPrimitive?.boolean ?: false)
            return if (refused) args else Json.parseToJsonElement(result.getValue("content").jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content).jsonObject
        } finally {
            conn.disconnect()
        }
    }
}
