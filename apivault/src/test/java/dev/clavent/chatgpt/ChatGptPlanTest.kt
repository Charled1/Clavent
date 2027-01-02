package dev.clavent.chatgpt

import dev.clavent.settings.ProviderSecrets
import dev.clavent.social.SocialHttp
import dev.clavent.social.WebReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** A made-up OpenAI answers here; no request leaves the machine. */
class ChatGptPlanTest {
    private val door = "http://127.0.0.1:1455/auth/callback"
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private var clock = 1_000_000_000L
    private val sent = mutableListOf<Pair<String, Map<String, String>>>()
    private val secrets =
        object : ProviderSecrets {
            val map = mutableMapOf<String, String>()

            override fun get(name: String) = map[name]

            override fun put(
                name: String,
                value: String?,
            ) {
                if (value == null) map.remove(name) else map[name] = value
            }

            override fun has(name: String) = name in map
        }
    private var nonce = ""
    private var scope = "openid chatgpt.tokens.use.direct"
    private var issuer = "https://auth.openai.com"
    private var refreshAnswer = WebReply(200, """{"access_token":"a2","refresh_token":"r2","expires_in":3600}""")

    private fun fields(q: String) = q.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun idToken(): String {
        val body =
            b64.encodeToString("""{"alg":"RS256","kid":"k"}""".toByteArray()) + "." +
                b64.encodeToString("""{"iss":"$issuer","aud":["c1"],"sub":"kisi","email":"ornek","nonce":"$nonce","exp":${clock / 1000 + 60}}""".toByteArray())
        val s =
            Signature.getInstance("SHA256withRSA").apply {
                initSign(keys.private)
                update(body.toByteArray())
            }.sign()
        return "$body.${b64.encodeToString(s)}"
    }

    private val http =
        SocialHttp { url, headers, body ->
            sent += url to body?.let { fields(String(it)) }.orEmpty()
            when {
                url.endsWith("openid-configuration") -> WebReply(200, """{"jwks_uri":"https://auth.openai.com/jwks","revocation_endpoint":"https://auth.openai.com/revoke"}""")
                url.endsWith("/jwks") -> {
                    val k = keys.public as RSAPublicKey
                    WebReply(200, """{"keys":[{"kid":"k","kty":"RSA","n":"${b64.encodeToString(k.modulus.toByteArray())}","e":"${b64.encodeToString(k.publicExponent.toByteArray())}"}]}""")
                }
                url.endsWith("/models") ->
                    WebReply(200, """{"models":[{"slug":"m1","display_name":"Bir","visibility":"list"},{"slug":"m2","visibility":"hide"}]}""").also {
                        assertEquals("Bearer a1", headers["Authorization"])
                    }
                url.endsWith("/revoke") -> WebReply(200, "")
                sent.last().second["grant_type"] == "refresh_token" -> refreshAnswer
                else -> WebReply(200, """{"id_token":"${idToken()}","access_token":"a1","refresh_token":"r1","expires_in":3600,"scope":"$scope"}""")
            }
        }
    private val plan = ChatGptPlan(secrets, http, { clock })

    private fun signIn(back: (PlanSignIn) -> String = { "$door?code=kod&state=${it.state}&client_id=c1" }): PlanAccount {
        val s = plan.begin(door)
        nonce = s.nonce
        return plan.finish(s, back(s))
    }

    private fun trouble(run: () -> Unit) = runCatching(run).exceptionOrNull().let { (it as? PlanException)?.why }

    @Test fun `first sign-in registers this phone and later ones reuse it`() {
        val first = fields(plan.begin(door).page.substringAfter('?'))
        assertEquals("dynamic_agent_client", first["client_id"])
        assertEquals("Clavent", first["agent_name_hint"])
        assertEquals("S256", first["code_challenge_method"])
        assertEquals(door, first["redirect_uri"])
        assertEquals("kisi", signIn().subject)
        val exchange = sent.first { it.second["grant_type"] == "authorization_code" }.second
        assertEquals("c1", exchange["client_id"])
        assertFalse("client_secret" in exchange)
        val again = fields(plan.begin(door).page.substringAfter('?'))
        assertEquals("c1", again["client_id"])
        assertNull(again["agent_name_hint"])
        assertEquals("the phone keeps its made-up name", first["ext_agent_host_id"], again["ext_agent_host_id"])
        assertEquals(listOf(PlanModel("m1", "Bir")), plan.models())
    }

    @Test fun `a foreign answer, a no, a missing right and a wrong signer keep nothing`() {
        assertEquals(PlanTrouble.REFUSED, trouble { signIn { "$door?code=kod&state=baska&client_id=c1" } })
        assertEquals(PlanTrouble.DENIED, trouble { signIn { "$door?error=access_denied&state=${it.state}" } })
        assertEquals("no issued id", PlanTrouble.REFUSED, trouble { signIn { "$door?code=kod&state=${it.state}" } })
        scope = "openid"
        assertEquals(PlanTrouble.NO_PLAN_RIGHT, trouble { signIn() })
        scope = "openid chatgpt.tokens.use.direct"
        issuer = "https://kotu.example"
        assertEquals(PlanTrouble.REFUSED, trouble { signIn() })
        assertNull(plan.account())
    }

    @Test fun `the token turns in time, and an ended session is forgotten`() {
        signIn()
        assertEquals("a1", plan.access())
        clock += 3_500_000
        assertEquals("a2", plan.access())
        assertEquals("r2", plan.account()?.refresh)
        clock += 3_600_000
        refreshAnswer = WebReply(503, "")
        assertEquals(PlanTrouble.NETWORK, trouble { plan.access() })
        assertTrue("a broken moment loses nothing", plan.account() != null)
        refreshAnswer = WebReply(400, """{"error":"invalid_grant"}""")
        assertEquals(PlanTrouble.ENDED, trouble { plan.access() })
        assertNull(plan.account())
    }

    @Test fun `signing out tells OpenAI and clears the phone`() {
        signIn()
        assertTrue(plan.signOut())
        assertEquals("r1", sent.last().second["token"])
        assertNull(plan.account())
    }
}
