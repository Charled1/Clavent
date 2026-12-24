package dev.clavent.engine

import dev.clavent.chat.Attachment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class DshClientTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeEngine()
    private val peer = JsonRpcPeer(engine.clientInput, engine.clientOutput, scope)
    private val client = DshClient(peer)

    @After fun tearDown() {
        peer.close()
        engine.close()
        scope.cancel()
    }

    private fun JsonObject.method() = this["method"]!!.jsonPrimitive.content

    private fun JsonObject.params() = this["params"]!!.jsonObject

    private fun ok(
        f: JsonObject,
        result: String = "{}",
    ) = engine.send("""{"jsonrpc":"2.0","id":${f["id"]},"result":$result}""")

    @Test fun promptSendsPermissionThenModeThenPrompt() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s1", "hello", emptyList(), steer = false) }
                val perm = engine.readFrame()
                assertEquals("android/session/permission", perm.method())
                assertEquals("workspace-write", perm.params()["preset"]!!.jsonPrimitive.content)
                assertEquals("false", perm.params()["fullApproval"]!!.jsonPrimitive.content)
                assertEquals("s1", perm.params()["sessionId"]!!.jsonPrimitive.content)
                ok(perm)
                val mode = engine.readFrame()
                assertEquals("android/session/mode", mode.method())
                assertEquals(JsonNull, mode.params()["mode"])
                ok(mode)
                val prompt = engine.readFrame()
                assertEquals("session/prompt", prompt.method())
                val blocks = prompt.params()["contentBlocks"]!!.jsonArray
                assertEquals("hello", blocks[0].jsonObject["text"]!!.jsonPrimitive.content)
                assertFalse(prompt.params().containsKey("mode"))
                ok(prompt, """{"messageId":"m1","delivery":"turn"}""")
                assertEquals("m1", p.await())
            }
        }

    /** Dongu-korumasi slice 4: full approval rides the per-prompt permission call so the engine's loop
     *  guard never asks there; the preset itself stays workspace-write. */
    @Test fun promptSendsFullApprovalFlagWithPermission() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                client.fullApproval = { true }
                val p = async { client.prompt("s1", "hello", emptyList(), steer = false) }
                val perm = engine.readFrame()
                assertEquals("android/session/permission", perm.method())
                assertEquals("workspace-write", perm.params()["preset"]!!.jsonPrimitive.content)
                assertEquals("true", perm.params()["fullApproval"]!!.jsonPrimitive.content)
                ok(perm)
                ok(engine.readFrame()) // android/session/mode
                val prompt = engine.readFrame()
                assertEquals("session/prompt", prompt.method())
                ok(prompt, """{"messageId":"m1","delivery":"turn"}""")
                assertEquals("m1", p.await())
            }
        }

    /** D.13: a chat's own route goes with android/session/model before its prompt; a steer keeps the turn's route. */
    @Test fun promptWithRouteSendsModelBeforePrompt() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s1", "hi", emptyList(), steer = false, route = DshRoute("openrouter", "m1", "high")) }
                assertEquals("android/session/permission", engine.readFrame().also { ok(it) }.method())
                assertEquals("android/session/mode", engine.readFrame().also { ok(it) }.method())
                val model = engine.readFrame()
                assertEquals("android/session/model", model.method())
                assertEquals("s1", model.params()["sessionId"]!!.jsonPrimitive.content)
                assertEquals("openrouter", model.params()["provider"]!!.jsonPrimitive.content)
                assertEquals("m1", model.params()["model"]!!.jsonPrimitive.content)
                assertEquals("high", model.params()["reasoningEffort"]!!.jsonPrimitive.content)
                ok(model)
                val prompt = engine.readFrame()
                assertEquals("session/prompt", prompt.method())
                ok(prompt, """{"messageId":"m1","delivery":"turn"}""")
                assertEquals("m1", p.await())
            }
        }

    @Test fun thinkLevelsAreReadPerModel() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.thinkLevels(listOf(DshRoute("a", "m1"), DshRoute("a", "m2"), DshRoute("b", "gone"))) }
                val ask = engine.readFrame()
                assertEquals("android/models/reasoning", ask.method())
                assertEquals("m1", ask.params()["models"]!!.jsonArray[0].jsonObject["model"]!!.jsonPrimitive.content)
                ok(
                    ask,
                    """{"models":[{"provider":"a","model":"m1","efforts":[{"id":"low","name":"Low"},{"id":"max","name":"Max"}],"defaultEffort":"max"},""" +
                        """{"provider":"a","model":"m2","efforts":[]},{"provider":"b","model":"gone","error":"no"}]}""",
                )
                assertEquals(mapOf("a/m1" to ThinkLevels(listOf("low", "max"), "max"), "a/m2" to ThinkLevels(emptyList())), p.await())
            }
        }

    @Test fun steerSendsNoModel() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s1", "and", emptyList(), steer = true, route = DshRoute("openrouter", "m1")) }
                assertEquals("android/session/permission", engine.readFrame().also { ok(it) }.method())
                assertEquals("session/prompt", engine.readFrame().also { ok(it, """{"messageId":"m2","delivery":"step"}""") }.method())
                assertEquals("m2", p.await())
            }
        }

    @Test fun forkSendsParamsAndReturnsInherited() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.fork("s1", "c1", "msg7") }
                val f = engine.readFrame()
                assertEquals("android/session/fork", f.method())
                assertEquals("s1", f.params()["sessionId"]!!.jsonPrimitive.content)
                assertEquals("c1", f.params()["childSessionId"]!!.jsonPrimitive.content)
                assertEquals("msg7", f.params()["beforeMessageId"]!!.jsonPrimitive.content)
                ok(f, """{"sessionId":"c1","inherited":7,"closers":[{"type":"turn/end","seq":8}]}""")
                val r = p.await()
                assertEquals(7, r.inherited)
                assertEquals("turn/end", r.closers.single()["type"]!!.jsonPrimitive.content)
            }
        }

    @Test fun steerSetsModeSteer() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s1", "hey", emptyList(), steer = true) }
                ok(engine.readFrame())
                val prompt = engine.readFrame()
                assertEquals("steer", prompt.params()["mode"]!!.jsonPrimitive.content)
                ok(prompt, """{"messageId":"m2","delivery":"step"}""")
                assertEquals("m2", p.await())
            }
        }

    /** ADR-0037 D4: a turn's mode goes with android/session/mode; a steer keeps the running turn's mode. */
    @Test fun turnModeIsSentAndSteerSendsNone() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s1", "hi", emptyList(), steer = false, mode = dev.clavent.decision.chatOnlyMode()) }
                ok(engine.readFrame())
                val mode = engine.readFrame()
                assertEquals("android/session/mode", mode.method())
                assertEquals("chat-only", mode.params()["mode"]!!.jsonObject["id"]!!.jsonPrimitive.content)
                ok(mode)
                val prompt = engine.readFrame()
                ok(prompt, """{"messageId":"m3","delivery":"turn"}""")
                assertEquals("m3", p.await())
                val s = async { client.prompt("s1", "and", emptyList(), steer = true, mode = dev.clavent.decision.chatOnlyMode()) }
                assertEquals("android/session/permission", engine.readFrame().also { ok(it) }.method())
                assertEquals("session/prompt", engine.readFrame().also { ok(it, """{"messageId":"m4","delivery":"step"}""") }.method())
                assertEquals("m4", s.await())
            }
        }

    @Test fun imagesAreSentAsImageBlocks() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val img = Attachment("a.jpg", "/root/uploads/a.jpg", "image/jpeg" to "QUJD")
                val file = Attachment("b.txt", "/root/uploads/b.txt", null)
                val p = async { client.prompt("s1", "see", listOf(img, file), steer = false) }
                ok(engine.readFrame())
                ok(engine.readFrame())
                val prompt = engine.readFrame()
                val blocks = prompt.params()["contentBlocks"]!!.jsonArray
                assertEquals(2, blocks.size)
                assertEquals("image", blocks[1].jsonObject["type"]!!.jsonPrimitive.content)
                assertEquals("image/jpeg", blocks[1].jsonObject["mimeType"]!!.jsonPrimitive.content)
                assertEquals("QUJD", blocks[1].jsonObject["data"]!!.jsonPrimitive.content)
                ok(prompt, """{"messageId":"m"}""")
                p.await().let { }
            }
        }

    @Test fun alreadyExistsTriggersResumeAndRetry() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s9", "again", emptyList(), steer = false) }
                ok(engine.readFrame())
                ok(engine.readFrame())
                val first = engine.readFrame()
                assertEquals("session/prompt", first.method())
                engine.send("""{"jsonrpc":"2.0","id":${first["id"]},"error":{"code":-32000,"message":"session \"s9\" already exists"}}""")
                val resume = engine.readFrame()
                assertEquals("session/resume", resume.method())
                assertEquals("s9", resume.params()["sessionId"]!!.jsonPrimitive.content)
                ok(resume)
                val retry = engine.readFrame()
                assertEquals("session/prompt", retry.method())
                assertEquals(first.params(), retry.params())
                ok(retry, """{"messageId":"m3"}""")
                assertEquals("m3", p.await())
            }
        }

    @Test fun otherPromptErrorsPropagate() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { runCatching { client.prompt("s1", "x", emptyList(), steer = false) } }
                ok(engine.readFrame())
                ok(engine.readFrame())
                val prompt = engine.readFrame()
                engine.send("""{"jsonrpc":"2.0","id":${prompt["id"]},"error":{"code":-32000,"message":"boom"}}""")
                assertEquals("boom", p.await().exceptionOrNull()!!.message)
            }
        }

    @Test fun approvalRequestAnswered() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                var seen: ApprovalRequest? = null
                client.approvals = {
                    seen = it
                    dev.clavent.policy.ApprovalAnswer.ALLOWED
                }
                engine.send(
                    """{"jsonrpc":"2.0","id":11,"method":"approval/request","params":{"sessionId":"s1","toolName":"shell",""" +
                        """"reason":"r","input":{"command":"ls","cwd":"/h"}}}""",
                )
                val f = engine.readFrame()
                assertEquals("allowed-once", f["result"]!!.jsonObject["outcome"]!!.jsonPrimitive.content)
                assertEquals("shell", seen!!.toolName)
                assertEquals("ls", seen!!.input["command"]!!.jsonPrimitive.content)
                client.approvals = { dev.clavent.policy.ApprovalAnswer.refused(dev.clavent.policy.Refusal.USER_DENIED) }
                engine.send(
                    """{"jsonrpc":"2.0","id":12,"method":"approval/request","params":{"sessionId":"s1","toolName":"write",""" +
                        """"input":{"path":"/x"}}}""",
                )
                assertEquals("rejected", engine.readFrame()["result"]!!.jsonObject["outcome"]!!.jsonPrimitive.content)
                client.approvals = { dev.clavent.policy.ApprovalAnswer.refused(dev.clavent.policy.Refusal.NOT_ANSWERED) }
                engine.send(
                    """{"jsonrpc":"2.0","id":13,"method":"approval/request","params":{"sessionId":"s1","toolName":"bash","input":{}}}""",
                )
                val timedOut = engine.readFrame()["result"]!!.jsonObject
                assertEquals("rejected", timedOut["outcome"]!!.jsonPrimitive.content)
                assertEquals("approval_timeout", timedOut["reason"]!!.jsonPrimitive.content)
            }
        }

    @Test fun userQuestionGetsErrorNotHang() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                engine.send(
                    """{"jsonrpc":"2.0","id":21,"method":"user-question/ask","params":{"requestId":"q","sessionId":"s1","questions":[]}}""",
                )
                assertTrue(engine.readFrame().containsKey("error"))
            }
        }

    @Test fun eventsCarrySessionId() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val got = async { client.events.first() }
                peer.notificationSubscribers.first { it > 0 }
                engine.send("""{"jsonrpc":"2.0","method":"session.status","params":{"sessionId":"s1","status":"idle"}}""")
                engine.send("""{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"s1","event":{"type":"t","seq":1}}}""")
                val (sid, ev) = got.await()
                assertEquals("s1", sid)
                assertEquals("t", ev["type"]!!.jsonPrimitive.content)
            }
        }

    @Test fun neverSendsDangerFullAccess() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.prompt("s1", "x", emptyList(), steer = false) }
                val frames = mutableListOf<JsonObject>()
                repeat(3) {
                    val f = engine.readFrame()
                    frames += f
                    ok(f, """{"messageId":"m"}""")
                }
                p.await().let { }
                val q = async { client.setPermission("s1") }
                val f = engine.readFrame()
                frames += f
                ok(f)
                q.await()
                assertTrue(frames.none { it.toString().contains("danger-full-access") })
                assertEquals("workspace-write", f.params()["preset"]!!.jsonPrimitive.content)
            }
        }

    @Test fun initializeSendsRoute() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val p = async { client.initialize("deepseek-official", "m", "high", "/home") }
                val f = engine.readFrame()
                assertEquals("initialize", f.method())
                assertEquals("deepseek-official", f.params()["provider"]!!.jsonPrimitive.content)
                assertEquals("high", f.params()["reasoningEffort"]!!.jsonPrimitive.content)
                assertEquals("true", f.params()["approvalRequests"]!!.jsonPrimitive.content)
                ok(f)
                p.await().let { }
            }
        }

    @Test fun accountMethodsUseTheSdkExtensionChannel() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val state = async { client.accountState() }
                val stateFrame = engine.readFrame()
                assertEquals("account/state", stateFrame.method())
                ok(stateFrame, """{"status":"signed-out"}""")
                assertEquals("signed-out", state.await()["status"]!!.jsonPrimitive.content)

                val start = async { client.startAccountSignIn() }
                val startFrame = engine.readFrame()
                assertEquals("account/sign-in/start", startFrame.method())
                ok(
                    startFrame,
                    """{"status":"signed-out","attempt":{"id":"a1","phase":"initializing","authorizeUrl":"https://example.com"}}""",
                )
                assertEquals("https://example.com", start.await()["attempt"]!!.jsonObject["authorizeUrl"]!!.jsonPrimitive.content)

                val cancel = async { client.cancelAccountSignIn("a1") }
                val cancelFrame = engine.readFrame()
                assertEquals("account/sign-in/cancel", cancelFrame.method())
                assertEquals("a1", cancelFrame.params()["attemptId"]!!.jsonPrimitive.content)
                ok(cancelFrame)
                cancel.await().let { }

                val out = async { client.signOutAccount() }
                val outFrame = engine.readFrame()
                assertEquals("account/sign-out", outFrame.method())
                ok(outFrame)
                out.await().let { }
            }
        }

    @Test fun relaySeesEventsSentRightAfterAttachThenClosed() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                val relay = EngineRelay(scope)
                val got = async { relay.updates.take(2).toList() }
                relay.subscribers.first { it > 0 }
                relay.attach(client)
                // No wait between attach and the engine's first event: the subscription is already in place.
                engine.send(
                    """{"jsonrpc":"2.0","method":"session.event",""" +
                        """"params":{"sessionId":"s1","event":{"type":"turn/start","data":{"turn":1}}}}""",
                )
                engine.close()
                val list = got.await()
                assertEquals("s1", (list[0] as EngineUpdate.Event).sessionId)
                assertTrue(list[1] is EngineUpdate.Closed)
                assertTrue(client.isClosed)
            }
        }

    @Test
    fun initializeOffersUserQuestionsOnlyWithAHandler() =
        runBlocking(Dispatchers.Default) {
            val first = async { client.initialize("p", "m", null) }
            val withoutQuestions = engine.readFrame()
            assertNull(withoutQuestions.params()["capabilities"])
            ok(withoutQuestions)
            first.await()

            client.questions = { req -> UserQuestions.skipped(req.questions) }
            val second = async { client.initialize("p", "m", null) }
            val withQuestions = engine.readFrame()
            val caps = withQuestions.params()["capabilities"]!!.jsonObject
            assertEquals(true, caps["userQuestions"]!!.jsonPrimitive.content.toBoolean())
            ok(withQuestions)
            second.await()
        }

    @Test
    fun userQuestionAnsweredWithSelectedLabelsAndCustomText() =
        runBlocking {
            val seen = CopyOnWriteArrayList<QuestionRequest>()
            client.questions = { req ->
                seen += req
                listOf(QuestionAnswer("q1", listOf("Evet"), null), QuestionAnswer("q2", emptyList(), "mavi"))
            }
            engine.send(
                """{"jsonrpc":"2.0","id":21,"method":"user-question/ask","params":{"requestId":"r1","sessionId":"s1","questions":[""" +
                    """{"id":"q1","question":"Devam?","header":"Onay",""" +
                    """"options":[{"label":"Evet","description":"sürdür"},{"label":"Hayır"}]},""" +
                    """{"id":"q2","question":"Renk?","multiSelect":true}]}}""",
            )
            val reply = engine.readFrame()
            val req = seen.single()
            assertEquals("r1", req.requestId)
            assertEquals("s1", req.sessionId)
            assertEquals("Onay", req.questions[0].header)
            assertEquals(listOf("Evet", "Hayır"), req.questions[0].options.map { it.label })
            assertEquals("sürdür", req.questions[0].options[0].description)
            assertFalse(req.questions[0].multiSelect)
            assertTrue(req.questions[1].multiSelect)
            val answers = reply["result"]!!.jsonObject["answers"]!!.jsonArray.map { it.jsonObject }
            assertEquals("q1", answers[0]["id"]!!.jsonPrimitive.content)
            assertEquals("Evet", answers[0]["selected"]!!.jsonArray.single().jsonPrimitive.content)
            assertNull(answers[0]["custom"])
            assertEquals("mavi", answers[1]["custom"]!!.jsonPrimitive.content)
        }

    @Test
    fun userQuestionWithoutHandlerIsRefused() =
        runBlocking {
            engine.send(
                """{"jsonrpc":"2.0","id":22,"method":"user-question/ask",""" +
                    """"params":{"requestId":"r1","sessionId":"s1","questions":[]}}""",
            )
            assertTrue(engine.readFrame().containsKey("error"))
        }

    @Test
    fun cancelledQuestionReachesUpdateCollectors() =
        runBlocking {
            val cancelled = CopyOnWriteArrayList<String>()
            client.questionCancelled = { cancelled += it }
            val update = async { client.updates.first() }
            peer.notificationSubscribers.first { it > 0 }
            engine.send("""{"jsonrpc":"2.0","method":"user-question.cancelled","params":{"requestId":"r10","sessionId":"s1"}}""")
            engine.send("""{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"s1","event":{"seq":0,"type":"turn/start"}}}""")
            withTimeout(5_000) { update.await() }
            assertEquals(listOf("r10"), cancelled)
        }

    /** Settings › Agent limits: the parametric limits ride the per-prompt permission call, clamped. */
    @Test fun promptSendsAgentLimitsWithPermission() =
        runBlocking(Dispatchers.Default) {
            withTimeout(5000) {
                client.agentLimits = { AgentLimits(phoneToolTurnLimit = 77, outwardToolTurnLimit = 500) }
                val p = async { client.prompt("s1", "hello", emptyList(), steer = false) }
                val perm = engine.readFrame()
                assertEquals("android/session/permission", perm.method())
                assertEquals("false", perm.params()["fullApproval"]!!.jsonPrimitive.content)
                val limits = perm.params()["limits"]!!.jsonObject
                assertEquals("77", limits["phone"]!!.jsonObject["toolTurnLimit"]!!.jsonPrimitive.content)
                // Outward stays within its hard cap even when the app asks for more.
                assertEquals("8", limits["outward"]!!.jsonObject["toolTurnLimit"]!!.jsonPrimitive.content)
                assertEquals("120", limits["stepLimit"]!!.jsonPrimitive.content)
                ok(perm)
                ok(engine.readFrame()) // android/session/mode
                val prompt = engine.readFrame()
                assertEquals("session/prompt", prompt.method())
                ok(prompt, """{"messageId":"m1","delivery":"turn"}""")
                assertEquals("m1", p.await())
            }
        }
}
