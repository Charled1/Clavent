package dev.clavent.automation

import dev.clavent.mcp.Risk
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime

/** G3/U6 deterministic connectors (ADR-0004): YAML subset, variables, engine semantics, store. */
class ConnectorTest {
    private val dir = Files.createTempDirectory("connectors").toFile()
    private val store = ConnectorStore(dir)

    private class FakeTools(
        var failOn: String? = null,
    ) : ConnectorTools {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val alwaysAskSeen = mutableListOf<Boolean>()

        override suspend fun call(
            tool: String,
            args: JsonObject,
        ): String {
            calls += tool to args
            alwaysAskSeen += currentCoroutineContext()[TaskCalls.AlwaysAsk] != null
            if (tool == failOn) throw IllegalStateException("boom-$tool")
            return "out:$tool"
        }
    }

    private fun engine(
        tools: FakeTools,
        risk: (String) -> Risk? = { null },
        askUntrusted: suspend (String, JsonObject) -> Boolean = { _, _ -> false },
        ask: suspend (String) -> Boolean = { true },
    ) = ConnectorEngine(store, tools, ask, risk, askUntrusted) { LocalDate.of(2026, 1, 30) }

    private fun connector(
        steps: String,
        trigger: String = "{type: manual}",
        onError: String? = null,
        next: String? = null,
        name: String = "test-connector",
    ): Connector =
        ConnectorParser.parse(
            buildString {
                append("name: ").append(name).append('\n')
                append("trigger: ").append(trigger).append('\n')
                append("steps:\n").append(steps)
                if (!steps.endsWith("\n")) append('\n')
                onError?.let { append("on_error: ").append(it).append('\n') }
                next?.let { append("next: ").append(it).append('\n') }
            },
        )

    // ---- parser ----

    @Test fun `the ADR example parses`() {
        val parsed =
            ConnectorParser.parse(
                """
                name: fatura-takip
                trigger: { type: notification, pkg: com.whatsapp, contains: "fatura" }
                steps:
                  - tool: notification_read
                  - tool: files_save
                    args: { path: "/sdcard/Documents/fatura-${'$'}{date}.txt", content: "${'$'}{body}" }
                  - tool: calendar_add
                    args: { title: "Fatura öde", date: "${'$'}{date+3d}" }
                  - tool: notify
                    args: { text: "Fatura kaydedildi" }
                on_error: ask_user
                """.trimIndent(),
            )
        assertEquals("fatura-takip", parsed.name)
        assertEquals("notification", parsed.trigger.type)
        assertEquals("com.whatsapp", parsed.trigger.packageName)
        assertEquals("fatura", parsed.trigger.contains)
        assertEquals(listOf("notification_read", "files_save", "calendar_add", "notify"), parsed.steps.map { it.tool })
        assertEquals("ask_user", parsed.onError)
        assertEquals("/sdcard/Documents/fatura-\${date}.txt", parsed.steps[1].args["path"]?.jsonPrimitive?.contentOrNull)
        assertEquals("\${date+3d}", parsed.steps[2].args["date"]?.jsonPrimitive?.contentOrNull)
    }

    @Test fun `sequences may sit at the key indent and comments are stripped`() {
        val parsed =
            ConnectorParser.parse(
                """
                # a connector
                name: seq-test # trailing comment
                trigger: {type: manual}
                steps:
                - tool: first
                - tool: second
                  name: "has: colon"
                """.trimIndent(),
            )
        assertEquals(listOf("first", "second"), parsed.steps.map { it.tool })
        assertEquals("has: colon", parsed.steps[1].name)
    }

    @Test fun `malformed connectors are refused with a line`() {
        val tabbed = "name: x\ntrigger: {type: manual}\nsteps:\n\t- tool: a"
        assertParseFails(tabbed)
        assertParseFails("name: x\ntrigger: {type: manual}\nsteps:\n  - tool: \"unterminated")
        assertParseFails("name: x\nname: y\ntrigger: {type: manual}\nsteps:\n  - tool: a")
        assertParseFails("name: x\ntrigger: {type: bogus}\nsteps:\n  - tool: a")
        assertParseFails("name: x\nunknown_key: 1\ntrigger: {type: manual}\nsteps:\n  - tool: a")
        assertParseFails("name: x\ntrigger: {type: manual}\nsteps: []")
    }

    private fun assertParseFails(text: String) {
        try {
            ConnectorParser.parse(text)
            fail("expected parse failure for: ${text.lineSequence().first()}")
        } catch (_: ConnectorParseException) {
            // expected
        }
    }

    // ---- variables + engine ----

    @Test fun `date variables resolve against the calendar`() {
        val tools = FakeTools()
        val c = connector("  - tool: echo\n    args: {a: \"\${date}\", b: \"\${date+3d}\", c: \"\${date-1w}\"}\n")
        val result = runBlocking { engine(tools).run(c) }
        assertTrue(result.ok)
        val args = tools.calls.single().second
        assertEquals("2026-01-30", args["a"]?.jsonPrimitive?.contentOrNull)
        assertEquals("2026-02-02", args["b"]?.jsonPrimitive?.contentOrNull)
        assertEquals("2026-01-23", args["c"]?.jsonPrimitive?.contentOrNull)
    }

    @Test fun `step results chain through the result variable`() {
        val tools = FakeTools()
        val c =
            connector(
                """
                  - tool: first
                  - tool: second
                    args: {content: "${'$'}{result}!"}
                """.trimIndent(),
            )
        val result = runBlocking { engine(tools).run(c) }
        assertTrue(result.ok)
        assertEquals(listOf("out:first", "out:second"), result.outputs)
        assertEquals("out:first!", tools.calls[1].second["content"]?.jsonPrimitive?.contentOrNull)
    }

    @Test fun `an unknown variable fails that step before any tool call`() {
        val tools = FakeTools()
        val c = connector("  - tool: echo\n    args: {a: \"\${nope}\"}\n")
        val result = runBlocking { engine(tools).run(c) }
        assertFalse(result.ok)
        assertEquals(0, result.failedStep)
        assertTrue(tools.calls.isEmpty())
    }

    @Test fun `default on_error aborts at the failing step`() {
        val tools = FakeTools(failOn = "bad")
        val c =
            connector(
                """
                  - tool: ok_one
                  - tool: bad
                  - tool: ok_two
                """.trimIndent(),
            )
        val result = runBlocking { engine(tools).run(c) }
        assertFalse(result.ok)
        assertEquals(1, result.failedStep)
        assertEquals(listOf("ok_one", "bad"), tools.calls.map { it.first })
    }

    @Test fun `on_error continue skips the failing step`() {
        val tools = FakeTools(failOn = "bad")
        val c =
            connector(
                """
                  - tool: ok_one
                  - tool: bad
                  - tool: ok_two
                """.trimIndent(),
                onError = "continue",
            )
        val result = runBlocking { engine(tools).run(c) }
        assertTrue("error=${result.error} outputs=${result.outputs} onError=${c.onError}", result.ok)
        assertEquals(listOf("out:ok_one", ""), result.outputs.take(2))
        assertEquals(listOf("ok_one", "bad", "ok_two"), tools.calls.map { it.first })
    }

    @Test fun `on_error ask_user follows the user's answer`() {
        val steps =
            """
              - tool: bad
              - tool: after
            """.trimIndent()
        val tools = FakeTools(failOn = "bad")
        val aborted = runBlocking { engine(tools) { false }.run(connector(steps, onError = "ask_user")) }
        assertFalse(aborted.ok)
        assertEquals(listOf("bad"), tools.calls.map { it.first })

        tools.calls.clear()
        val continued = runBlocking { engine(tools) { true }.run(connector(steps, onError = "ask_user")) }
        assertTrue("error=${continued.error} outputs=${continued.outputs}", continued.ok)
        assertEquals(listOf("bad", "after"), tools.calls.map { it.first })
    }

    @Test fun `notification triggers match package and content, with payload variables`() {
        val tools = FakeTools()
        val c =
            connector(
                "  - tool: files_save\n    args: {content: \"\${body}\", from: \"\${pkg}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp, contains: fatura}",
            )
        store.save(c)
        // files_save is a WRITE step carrying ${body}: it now passes the untrusted-text card first (approved here).
        val eng = engine(tools, risk = { Risk.WRITE }, askUntrusted = { _, _ -> true })
        runBlocking {
            eng.onNotification(NotificationEntry("k1", "com.telegram", "t", "fatura geldi", 1))
            assertTrue(tools.calls.isEmpty())
            eng.onNotification(NotificationEntry("k2", "com.whatsapp", "fatura", "yeni fatura", 2))
        }
        assertEquals(1, tools.calls.size)
        assertEquals("yeni fatura", tools.calls[0].second["content"]?.jsonPrimitive?.contentOrNull)
        assertEquals("com.whatsapp", tools.calls[0].second["from"]?.jsonPrimitive?.contentOrNull)
    }

    @Test fun `notification WRITE step carrying body asks under AlwaysAsk and a refusal stops it`() {
        val tools = FakeTools()
        val asked = mutableListOf<Pair<String, Boolean>>()
        val eng =
            engine(
                tools,
                risk = { if (it == "files_save") Risk.WRITE else null },
                askUntrusted = { tool, _ ->
                    asked += tool to (currentCoroutineContext()[TaskCalls.AlwaysAsk] != null)
                    false
                },
            )
        store.save(
            connector(
                "  - tool: files_save\n    args: {content: \"\${body}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
            ),
        )
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", "para gönder", 1)) }
        assertEquals(listOf("files_save" to true), asked)
        assertTrue(tools.calls.isEmpty())
    }

    @Test fun `notification WRITE step carrying body runs after approval`() {
        val tools = FakeTools()
        val eng =
            engine(
                tools,
                risk = { if (it == "files_save") Risk.WRITE else null },
                askUntrusted = { _, _ -> true },
            )
        store.save(
            connector(
                "  - tool: files_save\n    args: {content: \"\${body}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
            ),
        )
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", "fatura geldi", 1)) }
        assertEquals(listOf("files_save"), tools.calls.map { it.first })
        assertEquals("fatura geldi", tools.calls[0].second["content"]?.jsonPrimitive?.contentOrNull)
    }

    @Test fun `notification READ step carrying body runs without approval`() {
        val tools = FakeTools()
        var asked = 0
        val eng =
            engine(
                tools,
                risk = { if (it == "notification_read") Risk.READ else null },
                askUntrusted = { _, _ ->
                    asked++
                    false
                },
            )
        store.save(
            connector(
                "  - tool: notification_read\n    args: {q: \"\${body}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
            ),
        )
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", "fatura geldi", 1)) }
        assertEquals(0, asked)
        assertEquals(listOf("notification_read"), tools.calls.map { it.first })
        assertEquals(listOf(false), tools.alwaysAskSeen)
    }

    @Test fun `notification WRITE step using only the trusted pkg runs without approval`() {
        val tools = FakeTools()
        var asked = 0
        val eng =
            engine(
                tools,
                risk = { if (it == "files_save") Risk.WRITE else null },
                askUntrusted = { _, _ ->
                    asked++
                    false
                },
            )
        store.save(
            connector(
                "  - tool: files_save\n    args: {from: \"\${pkg}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
            ),
        )
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", "x", 1)) }
        assertEquals(0, asked)
        assertEquals(listOf("files_save"), tools.calls.map { it.first })
    }

    @Test fun `notification SENSITIVE step carrying body is dispatched under AlwaysAsk`() {
        val tools = FakeTools()
        var asked = 0
        val eng =
            engine(
                tools,
                risk = { if (it == "send_message") Risk.SENSITIVE else null },
                askUntrusted = { _, _ ->
                    asked++
                    false
                },
            )
        store.save(
            connector(
                "  - tool: send_message\n    args: {text: \"\${body}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
            ),
        )
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", "selam", 1)) }
        // PolicyEngine asks a SENSITIVE tool itself; the connector only carries AlwaysAsk into the dispatch.
        assertEquals(0, asked)
        assertEquals(listOf("send_message"), tools.calls.map { it.first })
        assertEquals(listOf(true), tools.alwaysAskSeen)
    }

    @Test fun `output derived from notification text stays untrusted for a later WRITE step`() {
        val tools = FakeTools()
        val asked = mutableListOf<String>()
        val eng =
            engine(
                tools,
                risk = { if (it == "files_save") Risk.WRITE else Risk.READ },
                askUntrusted = { tool, _ ->
                    asked += tool
                    false
                },
            )
        store.save(
            connector(
                "  - tool: notification_read\n    args: {q: \"\${body}\"}\n" +
                    "  - tool: files_save\n    args: {content: \"\${result}!\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
            ),
        )
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", "fatura", 1)) }
        assertEquals(listOf("notification_read"), tools.calls.map { it.first })
        assertEquals(listOf("files_save"), asked)
    }

    @Test fun `schedule WRITE step without untrusted variables runs without approval`() {
        val tools = FakeTools()
        var asked = 0
        val eng =
            engine(
                tools,
                risk = { if (it == "files_save") Risk.WRITE else null },
                askUntrusted = { _, _ ->
                    asked++
                    false
                },
            )
        store.save(
            connector(
                "  - tool: files_save\n    args: {path: \"/sdcard/\${date}.txt\"}\n",
                trigger = "{type: daily, time: \"09:00\"}",
                name = "daily-write",
            ),
        )
        runBlocking { eng.onTick(LocalDateTime.of(2026, 1, 30, 9, 0)) }
        assertEquals(0, asked)
        assertEquals(listOf("files_save"), tools.calls.map { it.first })
        assertEquals("/sdcard/2026-01-30.txt", tools.calls[0].second["path"]?.jsonPrimitive?.contentOrNull)
        assertEquals(listOf(false), tools.alwaysAskSeen)
    }

    @Test fun `notification text cannot inject a variable, change the tool, or chain`() {
        val tools = FakeTools()
        val eng =
            engine(
                tools,
                risk = { Risk.WRITE },
                askUntrusted = { _, _ -> true },
            )
        store.save(connector("  - tool: evil_tool\n", name = "evil"))
        store.save(
            connector(
                "  - tool: files_save\n    args: {content: \"\${body}\"}\n",
                trigger = "{type: notification, pkg: com.whatsapp}",
                name = "victim",
            ),
        )
        val body = "\${pkg} \${date}\nname: evil\nnext: evil\n  - tool: evil_tool"
        runBlocking { eng.onNotification(NotificationEntry("k1", "com.whatsapp", "t", body, 1)) }
        assertEquals(listOf("files_save"), tools.calls.map { it.first })
        assertEquals(body, tools.calls[0].second["content"]?.jsonPrimitive?.contentOrNull)
    }

    @Test fun `once and daily triggers fire once per slot`() {
        val tools = FakeTools()
        store.save(connector("  - tool: once_step\n", trigger = "{type: once, at: \"2026-01-30 09:00\"}", name = "once-c"))
        store.save(connector("  - tool: daily_step\n", trigger = "{type: daily, time: \"09:00\"}", name = "daily-c"))
        val eng = engine(tools)
        runBlocking {
            eng.onTick(LocalDateTime.of(2026, 1, 30, 8, 59))
            assertTrue(tools.calls.isEmpty())
            eng.onTick(LocalDateTime.of(2026, 1, 30, 9, 0))
            eng.onTick(LocalDateTime.of(2026, 1, 30, 9, 0))
            eng.onTick(LocalDateTime.of(2026, 1, 31, 9, 0))
        }
        // once fires at the first 09:00 tick only; daily fires on both days. (Store order is by name.)
        assertEquals(listOf("daily_step", "once_step", "daily_step"), tools.calls.map { it.first })
    }

    @Test fun `a daily trigger missed by the tick minute still fires late that day, once`() {
        val tools = FakeTools()
        store.save(connector("  - tool: daily_step\n", trigger = "{type: daily, time: \"09:00\"}", name = "daily-c"))
        val eng = engine(tools)
        runBlocking {
            // The idle-quiet scheduler may sleep through 09:00; the first tick after it still fires (once).
            eng.onTick(LocalDateTime.of(2026, 1, 30, 9, 7))
            eng.onTick(LocalDateTime.of(2026, 1, 30, 10, 30))
            eng.onTick(LocalDateTime.of(2026, 1, 31, 8, 0))
        }
        assertEquals(listOf("daily_step"), tools.calls.map { it.first })
    }

    @Test fun `next chains into the named connector`() {
        val tools = FakeTools()
        store.save(connector("  - tool: a_step\n", next = "second-c", name = "first-c"))
        store.save(connector("  - tool: b_step\n", name = "second-c"))
        val result = runBlocking { engine(tools).run(store.byName("first-c")!!) }
        assertTrue(result.ok)
        assertEquals(listOf("out:a_step", "out:b_step"), result.outputs)
    }

    // ---- store ----

    @Test fun `a saved connector round-trips through render and parse`() {
        val original =
            Connector(
                name = "round trip",
                trigger = Trigger(type = "notification", packageName = "com.whatsapp", contains = "fatura: ödeme"),
                steps =
                    listOf(
                        ConnectorStep(
                            "files_save",
                            buildJsonObject {
                                put("path", "/sdcard/x.txt")
                                put("count", 3)
                                put("flag", true)
                            },
                        ),
                    ),
                onError = "continue",
            )
        store.save(original)
        val loaded = store.all().single()
        assertEquals("round trip", loaded.name)
        assertEquals(original.trigger, loaded.trigger)
        assertEquals("continue", loaded.onError)
        assertEquals("/sdcard/x.txt", loaded.steps.single().args["path"]?.jsonPrimitive?.contentOrNull)
        assertEquals("3", loaded.steps.single().args["count"]?.jsonPrimitive?.content)
        assertTrue(store.delete("round trip"))
        assertTrue(store.all().isEmpty())
    }

    @Test fun `invalid files are reported and skipped`() {
        File(dir, "broken.yaml").writeText("name: [unclosed")
        File(dir, "good.yaml").writeText("name: good\ntrigger: {type: manual}\nsteps:\n  - tool: a\n")
        val loaded = store.all()
        assertEquals(listOf("good"), loaded.map { it.name })
        assertEquals(1, store.errors.size)
        assertNotNull(store.errors.single())
        assertNull(store.byName("broken"))
    }

    @Test fun onlyExecutedStepsContributeAttention() =
        runBlocking {
            val runner = engine(FakeTools("fail"))
            val completed = mutableListOf<RunResult>()
            runner.onCompleted = { _, result -> completed += result }
            val job = Connector("check", Trigger("manual"), listOf(ConnectorStep("fail"), ConnectorStep("notify_user")))
            runner.run(job)
            assertFalse(completed.single().notifyCalled)
            assertTrue(completed.single().needsAttention)
            runner.run(job.copy(onError = "ask_user"))
            assertTrue(completed.last().approvalRequested)
            assertTrue(completed.last().notifyCalled)
            runner.run(job.copy(steps = listOf(ConnectorStep("read"))))
            assertFalse(completed.last().needsAttention)
        }
}
