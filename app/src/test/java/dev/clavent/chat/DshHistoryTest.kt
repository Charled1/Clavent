package dev.clavent.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** The app-side dsh event log behind the drawer, against the recorded engine turns. */
class DshHistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir() = File(tmp.root, "dsh-log")

    private fun fixture(name: String): List<Pair<String, JsonObject>> =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream("dsh/$name.jsonl")).bufferedReader().readLines()
            .filter { it.isNotBlank() }
            .map {
                val p = Json.parseToJsonElement(it).jsonObject["params"]!!.jsonObject
                p["sessionId"]!!.jsonPrimitive.content to p["event"]!!.jsonObject
            }

    private fun ev(
        type: String,
        seq: Long,
    ) = buildJsonObject {
        put("type", type)
        put("seq", seq)
    }

    private fun loggedSeqs(id: String) = File(dir(), "$id.jsonl").readLines().map { Json.parseToJsonElement(it).jsonObject["seq"]!!.jsonPrimitive.content.toLong() }

    @Test fun sessionsListedAfterRestart() {
        val first = DshHistory(dir())
        fixture("turn-basic").forEach { (sid, e) -> first.append(sid, e) }

        val after = DshHistory(dir()) // the app was restarted: nothing in memory
        val entry = after.sessions().single()
        assertEquals("rec-basic", entry.id)
        assertEquals("the provider's title replaces the fallback one", "ok", entry.title)
        assertTrue(entry.modified > 0)
        assertTrue(after.has("rec-basic"))
        assertFalse(after.has("unknown"))
    }

    @Test fun seqOffsetAcrossEngineGenerations() {
        val h = DshHistory(dir())
        val genA = Any()
        (0L..7L).forEach { h.append("s", ev("x", it), genA) }
        // The engine died after notifying seq 11 with the log ending at 7; its successor reuses seq 5..: no collision.
        val genB = Any()
        (5L..7L).forEach { h.append("s", ev("x", it), genB) }
        assertEquals((0L..10L).toList(), loggedSeqs("s"))
        // A generation that continues past the log keeps its seqs (offset 0).
        h.append("s", ev("x", 20), Any())
        assertEquals(20L, loggedSeqs("s").last())
        // The offset survives an app restart: a new DshHistory reads the log's tail.
        val again = DshHistory(dir())
        again.append("s", ev("x", 3), Any())
        assertEquals(21L, loggedSeqs("s").last())
    }

    @Test fun transcriptReplaysThroughMapper() {
        val h = DshHistory(dir())
        fixture("turn-tool").forEach { (sid, e) -> h.append(sid, e) }
        val t = DshHistory(dir()).transcript("rec-tool")
        val first = t.first { it !is StreamEvent.Init } as StreamEvent.UserText
        assertEquals("[case:tool] Show a.txt.", first.text)
        assertTrue("D.13: the message id comes back with the text", !first.id.isNullOrEmpty())
        assertEquals(listOf("read", "bash"), t.filterIsInstance<StreamEvent.ToolUse>().map { it.name })
        assertEquals(listOf("call_1", "call_2"), t.filterIsInstance<StreamEvent.ToolResult>().map { it.toolUseId })
        assertTrue(t.filterIsInstance<StreamEvent.Text>().isNotEmpty())
        assertTrue(t.last() is StreamEvent.Done)
    }

    @Test fun theAppsContinuePromptIsNotShownAsTheUsersMessage() {
        val h = DshHistory(dir())

        fun message(
            seq: Long,
            text: String,
        ) = buildJsonObject {
            put("type", "user/message")
            put("seq", seq)
            putJsonObject("data") {
                put("id", "m$seq")
                putJsonObject("source") { put("kind", "user") }
                put(
                    "content",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            },
                        )
                    },
                )
            }
        }
        h.append("s", message(0, "raporu gönder"))
        h.append("s", message(1, resumePrompt("Motor yeniden başladı.")))
        val texts = { events: List<StreamEvent> -> events.filterIsInstance<StreamEvent.UserText>().map { it.text } }
        assertEquals(listOf("raporu gönder"), texts(h.transcript("s")))
        assertEquals(listOf("raporu gönder"), texts(h.transcriptPage("s", -1, 50).first))
    }

    @Test fun secretsAreRedactedBeforeTheEventLogIsWritten() {
        val h = DshHistory(dir())
        val event =
            buildJsonObject {
                put("type", "tool/result")
                put("seq", 1)
                put(
                    "data",
                    buildJsonObject {
                        put(
                            "message",
                            buildJsonObject {
                                put("content", "password: hunter2")
                            },
                        )
                    },
                )
            }
        h.append("s", event)
        val stored = File(dir(), "s.jsonl").readText()
        assertFalse(stored.contains("hunter2"))
        assertTrue(stored.contains("[redacted:password]"))
    }

    @Test fun imagePayloadsAreNotPersistedInTheEventLog() {
        val h = DshHistory(dir())
        val payload = "QUJDREVGRw==".repeat(100)
        val event =
            buildJsonObject {
                put("type", "tool/result")
                put("seq", 1)
                put(
                    "data",
                    buildJsonObject {
                        put(
                            "message",
                            buildJsonObject {
                                put("toolCallId", "c1")
                                put("isError", false)
                                put(
                                    "content",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "image")
                                                put("mimeType", "image/png")
                                                put("data", payload)
                                            },
                                        )
                                        add(
                                            buildJsonObject {
                                                put("type", "image")
                                                putJsonObject("source") {
                                                    put("type", "base64")
                                                    put("media_type", "image/jpeg")
                                                    put("data", payload)
                                                }
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }

        h.append("s", event)

        val stored = File(dir(), "s.jsonl").readText()
        assertFalse("base64 payload must not reach disk", stored.contains(payload))
        assertTrue(stored.contains("image/png"))
        val result = h.transcript("s").filterIsInstance<StreamEvent.ToolResult>().single()
        assertEquals("c1", result.toolUseId)
        assertEquals(null, result.image)
    }

    @Test fun partialLastLineDoesNotSwallowTheNextEvent() {
        val h = DshHistory(dir())
        h.append("s", ev("x", 0))
        File(dir(), "s.jsonl").appendText("{\"type\":\"x\",\"se") // crash mid-write: no newline
        DshHistory(dir()).append("s", ev("y", 1))
        val lines = File(dir(), "s.jsonl").readLines()
        assertEquals(3, lines.size)
        assertEquals("y", Json.parseToJsonElement(lines.last()).jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun unreadableLogSkipsThatChatNotTheListing() {
        val h = DshHistory(dir())
        fixture("turn-basic").forEach { (sid, e) -> h.append(sid, e) }
        File(dir(), "gone.jsonl").mkdirs() // a log that cannot be read (deleted or replaced under the listing)
        assertEquals(listOf("rec-basic"), h.sessions().map { it.id })
        assertTrue(h.transcript("gone").isEmpty())
    }

    @Test fun eventsOfAnEngineGenerationTheChatHasNotOpenedAreNotLogged() {
        // session/resume may make an engine emit a stored session's past events; the chat only listens to a
        // generation after its resume returned, so a replay can never duplicate the log.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeDshEngine(scope)
        val h = DshHistory(dir())
        val run =
            ChatDshRun(
                engine,
                scope,
                "rec-basic",
                object : ChatDshRun.Sink {
                    override fun event(e: StreamEvent) = Unit

                    override fun notice(
                        res: Int,
                        isError: Boolean,
                    ) = Unit

                    override fun failed(e: Throwable) = Unit
                },
                history = h,
            )
        try {
            kotlinx.coroutines.runBlocking { engine.client() }
            val gen = engine.gens.single()
            checkNotNull(javaClass.classLoader!!.getResourceAsStream("dsh/turn-basic.jsonl")).bufferedReader().readLines()
                .filter { it.isNotBlank() }.forEach(gen::send)
            Thread.sleep(400)
            assertFalse(h.has("rec-basic"))
            assertFalse(run.busy)
        } finally {
            engine.gens.forEach { it.die() }
            scope.cancel()
        }
    }

    @Test fun deleteRemovesLogAndNeverResendsId() {
        val h = DshHistory(dir())
        fixture("turn-basic").forEach { (sid, e) -> h.append(sid, e) }
        h.delete("rec-basic")
        assertFalse(File(dir(), "rec-basic.jsonl").exists())
        assertTrue(h.sessions().isEmpty())
        assertTrue(h.isDeleted("rec-basic"))
        // A late event of the deleted chat does not bring it back.
        h.append("rec-basic", ev("x", 99))
        assertFalse(File(dir(), "rec-basic.jsonl").exists())

        // ... and a message still queued for that id never reaches the engine (no resume, no prompt).
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeDshEngine(scope)
        val events = CopyOnWriteArrayList<StreamEvent>()
        val run =
            ChatDshRun(
                engine,
                scope,
                "rec-basic",
                object : ChatDshRun.Sink {
                    override fun event(e: StreamEvent) {
                        events += e
                    }

                    override fun notice(
                        res: Int,
                        isError: Boolean,
                    ) = Unit

                    override fun failed(e: Throwable) = Unit
                },
                history = h,
            )
        try {
            run.send("stale", emptyList())
            Thread.sleep(400)
            assertTrue("no engine was even started", engine.gens.none { it.frames.isNotEmpty() })
            assertFalse(run.busy)
            assertEquals(0, run.pendingCount())
        } finally {
            engine.gens.forEach { it.die() }
            scope.cancel()
        }
    }
}
