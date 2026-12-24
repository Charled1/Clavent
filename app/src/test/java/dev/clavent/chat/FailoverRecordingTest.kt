package dev.clavent.chat

import dev.clavent.engine.DshRoute
import dev.clavent.engine.FailoverReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Stitch 32: the failover recording hook — a turn that actually re-runs on a backup records one
 * history event (from/to route keys + reason kind, never error text); a candidate that never
 * answers (credential blocked, or the failover blocked outright) records nothing.
 */
class FailoverRecordingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeDshEngine(scope)
    private val events = CopyOnWriteArrayList<StreamEvent>()
    private val hops = CopyOnWriteArrayList<Triple<DshRoute, DshRoute, FailoverReason>>()
    private val dir = Files.createTempDirectory("failover-recording").toFile()
    private val history = FailoverHistoryStore(File(dir, "history.json"))
    private val primary = DshRoute("prov-a", "model-a")
    private val backup1 = DshRoute("prov-b", "model-b")
    private val backup2 = DshRoute("prov-c", "model-c")

    private val sink =
        object : ChatDshRun.Sink {
            override fun event(e: StreamEvent) {
                events += e
            }

            override fun notice(
                res: Int,
                isError: Boolean,
            ) = Unit

            override fun failed(e: Throwable) = Unit
        }

    @After fun tearDown() {
        engine.gens.forEach { it.die() }
        scope.cancel()
    }

    private fun run(
        backups: List<DshRoute>,
        credentialCheck: suspend (DshRoute) -> Int? = { null },
    ): ChatDshRun =
        ChatDshRun(
            engine,
            scope,
            "rec-failover-history",
            sink,
            newSessionId = { "rec-failover-history" },
        ).also { r ->
            r.failoverSource =
                BackupFailoverSource(
                    backups = { backups },
                    usable = { true },
                    credentialCheck = credentialCheck,
                    onFailover = { from, to, reason ->
                        if (from != null) {
                            hops += Triple(from, to, reason)
                            history.record(
                                FailoverHistoryStore.Event(
                                    System.currentTimeMillis(),
                                    dev.clavent.engine.routeKey(from),
                                    dev.clavent.engine.routeKey(to),
                                    reason,
                                ),
                            )
                        }
                    },
                )
        }

    private fun waitFor(
        what: String,
        ms: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what; hops=$hops" }
            Thread.sleep(10)
        }
    }

    private fun errorEvent(
        message: String,
        status: Int,
        seq: Int,
    ) = """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-failover-history",""" +
        """ "event":{"type":"turn/end","seq":$seq,"time":1,"data":{"turn":1,""" +
        """ "reason":{"kind":"error","error":{"message":"$message","code":"PROV","status":$status}}}}}}"""

    private fun JsonObject.method() = this["method"]!!.jsonPrimitive.content

    private fun prompts(gen: Gen) = gen.frames.filter { it.method() == "session/prompt" }

    @Test fun aSwitchToABackupRecordsTheHopOnce() {
        val r = run(listOf(backup1))
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(errorEvent("Incorrect API key provided", 401, 1))
        waitFor("backup prompt") { prompts(gen).size == 2 }
        assertEquals(listOf(Triple(primary, backup1, FailoverReason.AUTH)), hops.toList())
        val recorded = history.recent(3)
        assertEquals(1, recorded.size)
        assertEquals("prov-a/model-a", recorded.single().fromLabel)
        assertEquals("prov-b/model-b", recorded.single().toLabel)
        assertEquals(FailoverReason.AUTH, recorded.single().reason)
        assertTrue(recorded.single().at > 0)
    }

    @Test fun aCredentialBlockedCandidateIsNotRecorded() {
        val blocked = DshRoute("prov-blocked", "model-x")
        val r =
            run(listOf(blocked, backup2)) { route ->
                if (route.provider == "prov-blocked") 7 else null
            }
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(errorEvent("Incorrect API key provided", 401, 1))
        waitFor("second backup prompt") { prompts(gen).size == 2 }
        assertEquals(listOf(Triple(primary, backup2, FailoverReason.AUTH)), hops.toList())
        assertEquals(listOf("prov-c/model-c"), history.recent(3).map { it.toLabel })
    }
}
