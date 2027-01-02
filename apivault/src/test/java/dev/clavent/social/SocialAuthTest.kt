package dev.clavent.social

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64

/** A pretended network: it checks what a real one would check. No request leaves this machine. */
class SocialAuthTest {
    private class Asked(val url: String, val headers: Map<String, String>, val body: String)

    private val asked = mutableListOf<Asked>()

    private fun net(answer: (Asked) -> WebReply) = SocialHttp { u, h, b -> answer(Asked(u, h, b?.let(::String).orEmpty()).also { asked += it }) }

    private fun part(
        jwt: String,
        i: Int,
    ) = Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(jwt.split('.')[i]))).jsonObject

    /** True when the proof is signed by the key it names. */
    private fun signed(jwt: String): Boolean {
        val jwk = part(jwt, 0).getValue("jwk").jsonObject

        fun n(k: String) = BigInteger(1, Base64.getUrlDecoder().decode(jwk.getValue(k).jsonPrimitive.content))
        val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(n("x"), n("y")), curve))
        return Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initVerify(key)
            update(jwt.substringBeforeLast('.').toByteArray())
            verify(Base64.getUrlDecoder().decode(jwt.substringAfterLast('.')))
        }
    }

    @Test fun xSignsInWithoutASecretAndOnlyForItsOwnQuestion() {
        val auth =
            SocialAuth(
                net {
                    when (it.url) {
                        "https://api.x.com/2/oauth2/token" -> WebReply(200, """{"access_token":"A","refresh_token":"R","expires_in":7200}""")
                        "https://api.x.com/2/users/me" -> WebReply(200, """{"data":{"id":"7","username":"ornek"}}""")
                        else -> WebReply(404, "")
                    }
                },
                { 1_000 },
            )
        val sign = auth.begin(Network.X, "kimlik")
        val ask = SocialAuth.query(sign.page)
        assertEquals("S256", ask["code_challenge_method"])
        assertFalse(sign.page, "secret" in sign.page)
        val wrong = assertThrows(SocialException::class.java) { auth.finish(sign, "${sign.redirect}?code=c&state=baska") }
        assertEquals(SocialTrouble.DENIED, wrong.why)
        assertTrue("nothing was asked for a foreign answer", asked.isEmpty())
        val token = auth.finish(sign, "${sign.redirect}?code=c%2F1&state=${ask["state"]}")
        assertEquals(listOf("@ornek", "7", "A", "R"), listOf(token.name, token.self, token.access, token.refresh))
        val sent = SocialAuth.query("?" + asked.first().body)
        assertEquals("c/1", sent["code"])
        assertEquals(ask["code_challenge"], b64(sha256(sent.getValue("code_verifier"))))
        assertEquals(SocialTrouble.DENIED, assertThrows(SocialException::class.java) { auth.finish(sign, "${sign.redirect}?error=access_denied&state=${ask["state"]}") }.why)
    }

    @Test fun aTokenIsRenewedInTimeAndAnEndedOneSaysSo() {
        var now = 0L
        var status = 200
        val auth = SocialAuth(net { WebReply(status, """{"access_token":"B","expires_in":7200}""") }, { now })
        val old = SocialToken("A", "R", 7_200_000, "@o", "7")
        assertNull(auth.fresh(Network.X, "k", old))
        now = 7_190_000
        val next = auth.fresh(Network.X, "k", old)!!
        assertEquals(listOf("B", "R", "@o"), listOf(next.access, next.refresh, next.name))
        status = 400
        assertEquals(SocialTrouble.ENDED, assertThrows(SocialException::class.java) { auth.fresh(Network.X, "k", old) }.why)
        assertEquals("LinkedIn has no renewal", SocialTrouble.ENDED, assertThrows(SocialException::class.java) { auth.fresh(Network.LINKEDIN, "k", SocialToken("A", null, 1)) }.why)
    }

    private val did = "did:plc:" + "a".repeat(24)

    private fun blueNet(
        iss: String = "https://bsky.social",
        reply: (Asked) -> WebReply? = { null },
    ) = net { a ->
        reply(a) ?: when {
            a.headers["DPoP"]?.let { part(it, 1)["nonce"] == null } == true ->
                WebReply(if ("par" in a.url) 400 else 401, """{"error":"use_dpop_nonce"}""", mapOf("dpop-nonce" to "n1"))
            a.url.endsWith("/par") -> WebReply(201, """{"request_uri":"urn:x"}""", mapOf("DPoP-Nonce" to "n2"))
            a.url.endsWith("/token") -> WebReply(200, """{"access_token":"A","refresh_token":"R","expires_in":300,"sub":"$did","scope":"atproto transition:generic"}""")
            a.url == "https://plc.directory/$did" ->
                WebReply(200, """{"alsoKnownAs":["at://ornek.bsky.social"],"service":[{"id":"#atproto_pds","serviceEndpoint":"https://ev.ornek.net"}]}""")
            a.url == "https://ev.ornek.net/.well-known/oauth-protected-resource" -> WebReply(200, """{"authorization_servers":["$iss"]}""")
            else -> WebReply(404, "")
        }
    }

    @Test fun blueskyBindsTheTokenToAKeyAndChecksWhoseServerItIs() {
        val auth = SocialAuth(blueNet(), { 1_700_000_000_000 })
        val sign = auth.begin(Network.BLUESKY, SocialApps.BLUESKY_CLIENT)
        assertEquals(setOf("client_id", "request_uri"), SocialAuth.query(sign.page).keys)
        val state = SocialAuth.query("?" + asked.last().body)["state"]
        assertThrows("the answer names its server", SocialException::class.java) { auth.finish(sign, "io.github.charled1:/oauth?code=c&state=$state&iss=https%3A%2F%2Fkotu.net") }
        val token = auth.finish(sign, "io.github.charled1:/oauth?code=c&state=$state&iss=https%3A%2F%2Fbsky.social")
        assertEquals(listOf("@ornek.bsky.social", did, "https://ev.ornek.net"), listOf(token.name, token.self, token.server))
        assertTrue(asked.mapNotNull { it.headers["DPoP"] }.also { assertTrue(it.size >= 3) }.all(::signed))
        val strange = SocialAuth(blueNet(iss = "https://baska.net"), { 1 })
        val s2 = strange.begin(Network.BLUESKY, "https://a.b/c")
        val st2 = SocialAuth.query("?" + asked.last().body)["state"]
        assertThrows(SocialException::class.java) { strange.finish(s2, "x:/oauth?code=c&state=$st2&iss=https%3A%2F%2Fbsky.social") }

        // The post itself: the proof names the token, the link is marked in bytes.
        asked.clear()
        val sender =
            OfficialSender(
                blueNet {
                        a ->
                    if ("createRecord" in a.url && part(a.headers.getValue("DPoP"), 1)["nonce"] != null) WebReply(200, """{"uri":"at://$did/app.bsky.feed.post/3k"}""") else null
                },
            )
        val link = sender.send(Post("1", Network.BLUESKY, "Güzel yol https://ornek.net/a", subject = "gezi", at = 0), token)
        assertEquals("https://bsky.app/profile/$did/post/3k", link)
        assertEquals("the nonce refusal did nothing, so one more try", 2, asked.size)
        val last = asked.last()
        assertEquals("DPoP A", last.headers["Authorization"])
        assertEquals(b64(sha256("A")), part(last.headers.getValue("DPoP"), 1).getValue("ath").jsonPrimitive.content)
        val index = Json.parseToJsonElement(last.body).jsonObject.getValue("record").jsonObject.getValue("facets").jsonArray[0].jsonObject.getValue("index").jsonObject
        assertEquals("11", index.getValue("byteStart").jsonPrimitive.content)
    }

    @Test fun aLostAnswerIsUnsureAndARefusalIsNot() {
        fun why(
            n: Network,
            reply: () -> WebReply,
        ) = assertThrows(SocialException::class.java) { OfficialSender(net { reply() }).send(Post("1", n, "a", subject = "s", at = 0), SocialToken("A", self = "7")) }.why
        assertEquals(SocialTrouble.UNSURE, why(Network.X) { throw java.net.SocketTimeoutException() })
        assertEquals(SocialTrouble.UNSURE, why(Network.X) { WebReply(503, "") })
        assertEquals(SocialTrouble.LIMIT, why(Network.X) { WebReply(402, "") })
        assertEquals(SocialTrouble.ENDED, why(Network.LINKEDIN) { WebReply(401, "") })
        assertEquals(SocialTrouble.REFUSED, why(Network.X) { WebReply(403, "") })
        assertEquals("a post by a program never goes there", SocialTrouble.SETUP, why(Network.TIKTOK) { WebReply(200, "{}") })
    }

    @Test fun linkedinKeepsTheUsersOwnSigns() {
        OfficialSender(net { WebReply(201, "", mapOf("x-restli-id" to "urn:li:share:1")) }).send(Post("1", Network.LINKEDIN, "a (b) #c", subject = "s", at = 0), SocialToken("A", self = "7"))
        assertEquals("a \\(b\\) \\#c", Json.parseToJsonElement(asked.last().body).jsonObject.getValue("commentary").jsonPrimitive.content)
    }

    @Test fun theDoorOnThePhoneTakesOnlyItsOwnAnswer() {
        LoopbackDoor(3_000).use { door ->
            val page = java.util.concurrent.CompletableFuture.supplyAsync { door.await("Tamam") }

            fun get(u: String) = (java.net.URL(u).openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection).responseCode
            assertEquals(404, get(door.redirect.replace("/oauth", "/favicon.ico")))
            assertEquals(200, get(door.redirect + "?code=1&state=2"))
            assertEquals(door.redirect + "?code=1&state=2", page.get())
        }
        assertNull(LoopbackDoor(50).use { it.await("") })
    }

    @Test fun aFilmGoesToYoutubeWithItsTitleInOneRequest() {
        val film = java.io.File.createTempFile("film", ".mp4").apply { writeText("FILM") }
        try {
            val sender = OfficialSender(net { WebReply(200, """{"id":"aB-_9"}""") })
            val post = Post("a", Network.YOUTUBE, "Gezi <1>\nİlk gün", media = film.path, subject = "gezi", at = 0)
            assertEquals("https://youtu.be/aB-_9", sender.send(post, SocialToken("A", name = "ornek")))
            val sent = asked.single()
            assertTrue(sent.url.startsWith("https://www.googleapis.com/upload/youtube/v3/videos?uploadType=multipart"))
            assertEquals("Bearer A", sent.headers["Authorization"])
            assertTrue(""""title":"Gezi 1","description":"İlk gün"""" in sent.body && "video/mp4\r\n\r\nFILM\r\n" in sent.body)
            // No film, no post: nothing leaves.
            assertThrows(SocialException::class.java) { sender.send(Post("b", Network.YOUTUBE, "t", subject = "s", at = 0), SocialToken("A")) }
            assertEquals(1, asked.size)
        } finally {
            film.delete()
        }
    }

    @Test fun tokensLiveOnlyInTheVaultAndNeverInText() {
        val kept = mutableMapOf<String, String?>()
        val secrets =
            object : ProviderSecrets {
                override fun get(name: String) = kept[name]

                override fun put(
                    name: String,
                    value: String?,
                ) {
                    kept[name] = value
                }

                override fun has(name: String) = kept[name] != null
            }
        val tokens = SocialTokens(secrets)
        tokens.put(Network.X, SocialToken("gizli", name = "@o"))
        assertEquals("gizli", tokens.get(Network.X)!!.access)
        assertFalse("gizli" in tokens.get(Network.X).toString())
        tokens.put(Network.X, null)
        assertNull(tokens.get(Network.X))
    }
}
