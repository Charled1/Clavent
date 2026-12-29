package dev.clavent.github

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

/** What is asked of GitHub and how its answers are read (ADR-0129), after its device flow documentation. */
class GithubOAuthTest {
    private var reply = GithubReply(200, "{}")
    private val asked = mutableListOf<Triple<String, Map<String, String>?, String?>>()
    private val oauth =
        GithubOAuth("cid", { url, form, bearer ->
            asked += Triple(url, form, bearer)
            reply
        }) { 1_000L }
    private val code = DeviceCode("dev-1", "AB12-CD34", 900, 5)

    private fun said(json: String): GithubAnswer {
        reply = GithubReply(200, json)
        return oauth.poll(code)
    }

    private fun trouble(act: () -> Unit): GithubTrouble = assertThrows(GithubException::class.java) { act() }.why

    @Test fun `the code is asked for with the id and the scope, and no secret`() {
        reply =
            GithubReply(
                200,
                """{"device_code":"dev-1","user_code":"AB12-CD34","verification_uri":"https://evil.example","expires_in":900,"interval":5}""",
            )
        val got = oauth.begin()
        assertEquals(listOf("dev-1", "AB12-CD34", 900L, 5L), listOf(got.device, got.user, got.seconds, got.interval))
        val (url, form, bearer) = asked.single()
        assertEquals("https://github.com/login/device/code", url)
        assertEquals(mapOf("client_id" to "cid", "scope" to "repo read:user"), form)
        assertNull(bearer)
    }

    @Test fun `every answer of the documentation is understood`() {
        assertEquals(GithubAnswer.Wait, said("""{"error":"authorization_pending"}"""))
        assertEquals(GithubAnswer.Slower(10), said("""{"error":"slow_down","interval":10}"""))
        assertEquals(GithubAnswer.Slower(null), said("""{"error":"slow_down"}"""))
        assertEquals(GithubAnswer.Refused(GithubTrouble.LATE), said("""{"error":"expired_token"}"""))
        assertEquals(GithubAnswer.Refused(GithubTrouble.LATE), said("""{"error":"token_expired"}"""))
        assertEquals(GithubAnswer.Refused(GithubTrouble.DENIED), said("""{"error":"access_denied"}"""))
        listOf("device_flow_disabled", "incorrect_client_credentials", "incorrect_device_code", "unsupported_grant_type").forEach {
            assertEquals(it, GithubAnswer.Refused(GithubTrouble.SETUP), said("""{"error":"$it"}"""))
        }
        assertEquals("urn:ietf:params:oauth:grant-type:device_code", asked.last().second!!["grant_type"])
        assertEquals("dev-1", asked.last().second!!["device_code"])
    }

    @Test fun `a token may or may not end by itself`() {
        val lasting = said("""{"access_token":"gho_a","token_type":"bearer","scope":"repo,read:user"}""") as GithubAnswer.Granted
        assertNull(lasting.token.endsAt)
        assertNull(lasting.token.refresh)
        val ending = said("""{"access_token":"gho_a","expires_in":28800,"refresh_token":"ghr_b"}""") as GithubAnswer.Granted
        assertEquals(28_801_000L, ending.token.endsAt)
        assertEquals("ghr_b", ending.token.refresh)
        assertFalse("gho_a" in ending.token.toString())
    }

    @Test fun `renewing sends no secret`() {
        reply = GithubReply(200, """{"error":"bad_refresh_token"}""")
        assertEquals(GithubAnswer.Refused(GithubTrouble.ENDED), oauth.renew("ghr_b"))
        assertEquals(mapOf("client_id" to "cid", "grant_type" to "refresh_token", "refresh_token" to "ghr_b"), asked.single().second)
    }

    @Test fun `an unknown id, a dead token and a hiccup are told apart`() {
        reply = GithubReply(404, """{"error":"Not Found"}""")
        assertEquals(GithubTrouble.SETUP, trouble { oauth.begin() })
        reply = GithubReply(401, """{"message":"Bad credentials"}""")
        assertEquals(GithubTrouble.ENDED, trouble { oauth.whoAmI("gho_a") })
        listOf(GithubReply(502, "<html>"), GithubReply(200, "<html>"), GithubReply(200, "{}")).forEach {
            reply = it
            assertEquals(GithubTrouble.NETWORK, trouble { oauth.poll(code) })
        }
    }

    @Test fun `the wire posts a form and follows no redirect`() {
        val seen = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            seen += "${x.requestMethod} ${x.requestURI} ${x.requestHeaders.getFirst("Authorization")} ${x.requestBody.readBytes().decodeToString()}"
            if (x.requestURI.path == "/moved") x.responseHeaders.add("Location", "/other")
            val body = """{"ok":true}""".toByteArray()
            x.sendResponseHeaders(if (x.requestURI.path == "/moved") 302 else 400, body.size.toLong())
            x.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val posted = GithubWire.send("$base/code", mapOf("scope" to "repo read:user"), null)
            assertEquals(400, posted.status)
            assertTrue(posted.body, "ok" in posted.body)
            assertEquals(302, GithubWire.send("$base/moved", null, "gho_a").status)
            assertEquals(listOf("POST /code null scope=repo+read%3Auser", "GET /moved Bearer gho_a "), seen)
        } finally {
            server.stop(0)
        }
    }
}
