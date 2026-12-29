package dev.clavent.github

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The sign-in from the first tap to the renewal, against a GitHub that answers from a list (ADR-0129). */
class GithubAccountTest {
    private class Secrets : ProviderSecrets {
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

    private val secrets = Secrets()
    private val tokens = GithubTokens(secrets)
    private var time = 0L
    private val waits = mutableListOf<Long>()
    private val polls = ArrayDeque<String?>()
    private var user: GithubReply? = GithubReply(200, """{"login":"deniz"}""")

    /** A null answer is a lost connection. */
    private val http =
        GithubHttp { url, form, _ ->
            when {
                form == null -> user ?: throw IOException("offline")
                url.endsWith("/device/code") -> GithubReply(200, """{"device_code":"dev-1","user_code":"AB12-CD34","expires_in":900,"interval":5}""")
                else -> GithubReply(200, polls.removeFirst() ?: throw IOException("offline"))
            }
        }

    private fun account(
        id: String = "cid",
        pause: suspend (Long) -> Unit = {
            waits += it / 1000
            time += it
        },
    ) = GithubAccount(secrets, GithubOAuth(id, http) { time }, { time }, Dispatchers.Unconfined, pause)

    private fun signIn(vararg said: String?): GithubState? {
        polls += said
        return account().also { runBlocking { it.signIn() } }.state.value
    }

    @Test fun `waits while the user types, then keeps the token under its own name`() {
        assertEquals(GithubState.In("deniz"), signIn(PENDING, PENDING, GRANTED))
        assertEquals(listOf(5L, 5L, 5L), waits)
        assertEquals(setOf("oauth.github"), secrets.map.keys)
        assertEquals("gho_a", tokens.get()!!.access)
        assertEquals("deniz", tokens.get()!!.login)
    }

    @Test fun `slow_down is obeyed for the rest of the sign-in`() {
        signIn(PENDING, """{"error":"slow_down","interval":10}""", PENDING, """{"error":"slow_down"}""", """{"error":"slow_down","interval":40}""", GRANTED)
        assertEquals(listOf(5L, 5L, 10L, 10L, 15L, 40L), waits)
    }

    @Test fun `a lost connection only slows it down`() {
        assertEquals(GithubState.In("deniz"), signIn(null, GRANTED))
        assertEquals(listOf(5L, 10L), waits)
    }

    @Test fun `refused, late and wrongly set up sign-ins leave nothing behind`() {
        assertEquals(GithubState.Out(GithubTrouble.DENIED), signIn("""{"error":"access_denied"}"""))
        assertEquals(GithubState.Out(GithubTrouble.LATE), signIn("""{"error":"expired_token"}"""))
        assertEquals(GithubState.Out(GithubTrouble.SETUP), signIn("""{"error":"device_flow_disabled"}"""))
        assertTrue(secrets.map.isEmpty())
    }

    @Test fun `asking stops when the code's time is over, also if GitHub never says so`() {
        assertEquals(GithubState.Out(GithubTrouble.LATE), signIn(*Array(300) { PENDING }))
        assertEquals(900L, waits.sum())
        assertEquals(180, waits.size)
    }

    @Test fun `giving up brings the first page back`() {
        val account = account { awaitCancellation() }
        runBlocking {
            val job = async(start = CoroutineStart.UNDISPATCHED) { account.signIn() }
            assertEquals("AB12-CD34", (account.state.value as GithubState.Waiting).code.user)
            job.cancel(CancellationException())
            job.join()
        }
        assertEquals(GithubState.Out(), account.state.value)
    }

    @Test fun `without a client id there is nothing to start`() {
        val account = account("")
        runBlocking { account.signIn() }
        assertEquals(GithubState.Unset, account.state.value)
        assertTrue(waits.isEmpty())
    }

    @Test fun `a token is renewed only shortly before it ends`() {
        tokens.put(GithubToken("gho_a", "ghr_a", 8 * HOUR, "deniz"))
        val account = account()
        account.renew()
        assertEquals("gho_a", tokens.get()!!.access)
        time = 8 * HOUR - 60_000
        polls += null
        account.renew()
        assertEquals("gho_a", tokens.get()!!.access)
        polls += """{"access_token":"gho_b","expires_in":28800,"refresh_token":"ghr_b"}"""
        account.renew()
        val renewed = tokens.get()!!
        assertEquals(listOf("gho_b", "ghr_b", "deniz"), listOf(renewed.access, renewed.refresh, renewed.login))
        assertEquals(time + 8 * HOUR, renewed.endsAt)
    }

    @Test fun `a permission taken back at GitHub ends the sign-in, a lost connection does not`() {
        tokens.put(GithubToken("gho_a", login = "deniz"))
        val account = account()
        user = null
        runBlocking { account.check() }
        assertEquals(GithubState.In("deniz"), account.state.value)
        user = GithubReply(401, "{}")
        runBlocking { account.check() }
        assertEquals(GithubState.Out(GithubTrouble.ENDED), account.state.value)
        assertNull(tokens.get())
    }

    @Test fun `signing out forgets the token`() {
        tokens.put(GithubToken("gho_a", login = "deniz"))
        val account = account()
        runBlocking { account.signOut() }
        assertEquals(GithubState.Out(), account.state.value)
        assertTrue(secrets.map.isEmpty())
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val PENDING = """{"error":"authorization_pending"}"""
        const val GRANTED = """{"access_token":"gho_a","token_type":"bearer","scope":"repo,read:user"}"""
    }
}
