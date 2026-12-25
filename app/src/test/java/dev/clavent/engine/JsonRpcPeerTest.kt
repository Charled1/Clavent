package dev.clavent.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.io.PrintWriter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Piped fake engine: [toClient] is what the engine writes, [fromClient] what it reads. */
class FakeEngine(pipeBufferBytes: Int = 1 shl 16) {
    private val toClientOut = PipedOutputStream()
    private val toClientIn = PipedInputStream(toClientOut, pipeBufferBytes)
    private val fromClientOut = PipedOutputStream()
    private val fromClientIn = PipedInputStream(fromClientOut, 1 shl 16)
    private val frames = LinkedBlockingQueue<String>()
    private val pump =
        Thread {
            runCatching {
                val r = BufferedReader(InputStreamReader(fromClientIn))
                while (true) frames.put(r.readLine() ?: break)
            }
        }.apply {
            isDaemon = true
            start()
        }
    private val writer = PrintWriter(toClientOut, true)

    val clientInput get() = toClientIn
    val clientOutput get() = fromClientOut

    fun readFrame(): JsonObject =
        Json.parseToJsonElement(
            frames.poll(5, TimeUnit.SECONDS) ?: error("no frame from client"),
        ).jsonObject

    fun send(json: String) {
        writer.println(json)
        writer.flush()
    }

    fun close() {
        runCatching { writer.close() }
        runCatching { fromClientOut.close() }
    }
}

class JsonRpcPeerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeEngine()
    private val peer = JsonRpcPeer(engine.clientInput, engine.clientOutput, scope)

    @After fun tearDown() {
        peer.close()
        engine.close()
        scope.cancel()
    }

    @Test fun requestResponseMatchById() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val a = async { peer.request("a", buildJsonObject { put("x", 1) }) }
                val fa = engine.readFrame()
                val b = async { peer.request("b", buildJsonObject { put("x", 2) }) }
                val fb = engine.readFrame()
                assertEquals("a", fa["method"]!!.jsonPrimitive.content)
                assertEquals("b", fb["method"]!!.jsonPrimitive.content)
                // answer out of order
                engine.send("""{"jsonrpc":"2.0","id":${fb["id"]},"result":{"v":"B"}}""")
                engine.send("""{"jsonrpc":"2.0","id":${fa["id"]},"result":{"v":"A"}}""")
                assertEquals("A", a.await().jsonObject["v"]!!.jsonPrimitive.content)
                assertEquals("B", b.await().jsonObject["v"]!!.jsonPrimitive.content)
            }
        }

    @Test fun errorResponseThrows() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val a = async { runCatching { peer.request("a", JsonObject(emptyMap())) } }
                val f = engine.readFrame()
                engine.send("""{"jsonrpc":"2.0","id":${f["id"]},"error":{"code":-32602,"message":"bad"}}""")
                val e = a.await().exceptionOrNull() as JsonRpcException
                assertEquals(-32602, e.code)
                assertEquals("bad", e.message)
            }
        }

    @Test fun notificationsKeepWireOrder() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val got = async { peer.notifications.take(50).toList() }
                peer.notificationSubscribers.first { it > 0 }
                repeat(50) { engine.send("""{"jsonrpc":"2.0","method":"n","params":{"i":$it}}""") }
                val list = got.await()
                assertEquals((0 until 50).toList(), list.map { it.second["i"]!!.jsonPrimitive.content.toInt() })
            }
        }

    @Test fun unknownRequestGetsErrorResponse() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                engine.send("""{"jsonrpc":"2.0","id":77,"method":"user-question/ask","params":{}}""")
                val f = engine.readFrame()
                assertEquals("77", f["id"].toString())
                assertEquals(-32601, f["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
            }
        }

    @Test fun onRequestResultIsAnswered() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                peer.onRequest = { _, _ -> JsonPrimitive("ok") }
                engine.send("""{"jsonrpc":"2.0","id":5,"method":"x","params":{}}""")
                val f = engine.readFrame()
                assertEquals("ok", f["result"]!!.jsonPrimitive.content)
            }
        }

    @Test fun pendingRequestFailsWhenChannelCloses() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val a = async { runCatching { peer.request("a", JsonObject(emptyMap())) } }
                engine.readFrame()
                peer.close()
                assertTrue(a.await().exceptionOrNull() is JsonRpcException)
            }
        }

    @Test fun engineEofFailsPendingRequests() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val a = async { runCatching { peer.request("a", JsonObject(emptyMap())) } }
                engine.readFrame()
                engine.close()
                assertEquals(-32000, (a.await().exceptionOrNull() as JsonRpcException).code)
            }
        }

    @Test fun requestAfterCloseThrows() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                peer.close()
                val e = runCatching { peer.request("a", JsonObject(emptyMap())) }.exceptionOrNull()
                assertTrue(e is JsonRpcException)
            }
        }

    @Test fun requestAfterEofThrowsInsteadOfHanging() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                engine.close()
                repeat(200) {
                    val e = runCatching { peer.request("a", JsonObject(emptyMap())) }.exceptionOrNull()
                    assertTrue(e is JsonRpcException)
                }
            }
        }

    @Test fun requestHandlerIsCancelledWhenTheChannelEnds() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val entered = CompletableDeferred<Unit>()
                val cancelled = CompletableDeferred<Unit>()
                peer.onRequest = { _, _ ->
                    entered.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
                engine.send("""{"jsonrpc":"2.0","id":9,"method":"approval/request","params":{}}""")
                entered.await()
                engine.close() // the engine died while the card was up
                cancelled.await()
                assertTrue(peer.isClosed)
            }
        }

    @Test fun closedIsTheLastNotificationEvenAfterClose() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val seen = CopyOnWriteArrayList<String>()
                val job = launch { peer.notifications.collect { seen += it.first } }
                peer.notificationSubscribers.first { it > 0 }
                engine.send("""{"jsonrpc":"2.0","method":"n","params":{}}""")
                while (seen.isEmpty()) delay(5)
                peer.close() // cancels the reader coroutine
                engine.close() // the blocked read ends inside the cancelled reader: Closed must still be emitted
                while (seen.size < 2) delay(5)
                job.cancel()
                assertEquals(listOf("n", JsonRpcPeer.CLOSED_METHOD), seen.toList())
            }
        }

    /** G1 verified ORTA O-3: an engine that never answers must not hang the caller forever. */
    @Test fun requestTimesOutWhenEngineNeverAnswers() =
        runBlocking(Dispatchers.Default) {
            val engine2 = FakeEngine()
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val peer2 =
                JsonRpcPeer(engine2.clientInput, engine2.clientOutput, scope2, requestTimeoutMs = 1_000)
            try {
                withTimeout(5000) {
                    val a = async { runCatching { peer2.request("hang", JsonObject(emptyMap())) } }
                    engine2.readFrame() // the request reached the engine; it never answers
                    val e = a.await().exceptionOrNull() as JsonRpcException
                    assertEquals(JsonRpcPeer.TIMEOUT, e.code)
                    assertFalse(peer2.isClosed) // a timeout fails one request, not the channel
                }
            } finally {
                peer2.close()
                engine2.close()
                scope2.cancel()
            }
        }

    /** G1 verified ORTA O-3: a slow notification collector must not stop the reader from delivering responses. */
    @Test fun slowNotificationCollectorDoesNotBlockResponses() =
        runBlocking(Dispatchers.Default) {
            // 1 MiB pipe: every flooded line fits even if the reader stops reading (the old bug).
            val engine2 = FakeEngine(1 shl 20)
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val peer2 = JsonRpcPeer(engine2.clientInput, engine2.clientOutput, scope2)
            var slowJob: Job? = null
            try {
                withTimeout(5000) {
                    slowJob =
                        launch {
                            peer2.notifications.collect { delay(60_000) }
                        }
                    peer2.notificationSubscribers.first { it > 0 }
                    val a = async { peer2.request("ping", JsonObject(emptyMap())) }
                    val f = engine2.readFrame()
                    // Past the 4096 shared-flow buffer: the old reader suspended in flow.emit here and
                    // never reached the response line below.
                    repeat(4100) { engine2.send("""{"jsonrpc":"2.0","method":"n","params":{"i":$it}}""") }
                    engine2.send("""{"jsonrpc":"2.0","id":${f["id"]},"result":{"ok":true}}""")
                    assertEquals("true", a.await().jsonObject["ok"]!!.jsonPrimitive.content)
                    slowJob?.cancel() // child of this block: must end before the block completes
                    Unit
                }
            } finally {
                slowJob?.cancel()
                peer2.close()
                engine2.close()
                scope2.cancel()
            }
        }
}
