package dev.clavent.github

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface GithubState {
    /** This build carries no client id. */
    data object Unset : GithubState

    data class Out(val trouble: GithubTrouble? = null) : GithubState

    data object Starting : GithubState

    data class Waiting(val code: DeviceCode) : GithubState

    /** [login] is blank until GitHub has said it. */
    data class In(val login: String) : GithubState
}

/** The user's GitHub sign-in (ADR-0129): made in the browser, kept in [GithubTokens], renewed before an engine starts. */
class GithubAccount(
    secrets: ProviderSecrets,
    private val oauth: GithubOAuth = GithubOAuth(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val tokens = GithubTokens(secrets)
    private val now = MutableStateFlow<GithubState?>(null)
    private var job: Job? = null

    /** Null until [open] has looked. */
    val state: StateFlow<GithubState?> = now

    suspend fun open() {
        if (now.value == null) withContext(io) { now.compareAndSet(null, known()) }
    }

    /** Asks GitHub whether the sign-in still stands; without a connection nothing changes. */
    suspend fun check() {
        open()
        if (now.value !is GithubState.In) return
        withContext(io) {
            renew()
            val token = tokens.get() ?: return@withContext
            try {
                named(token, oauth.whoAmI(token.access))
            } catch (e: GithubException) {
                if (e.why == GithubTrouble.ENDED) ended(token)
            } catch (_: IOException) {
                // Offline: what is known stays.
            }
        }
    }

    /** In [scope], not the page's: the user is in the browser meanwhile. [onIn] runs once the sign-in stands. */
    fun begin(
        scope: CoroutineScope,
        onIn: () -> Unit = {},
    ) {
        job =
            scope.launch {
                signIn()
                if (now.value is GithubState.In) onIn()
            }
    }

    fun cancel() {
        job?.cancel()
    }

    suspend fun signIn() {
        open()
        val before = now.value
        if (before !is GithubState.Out || !now.compareAndSet(before, GithubState.Starting)) return
        try {
            now.value = withContext(io) { ask() }
        } catch (e: CancellationException) {
            now.value = known()
            throw e
        }
    }

    private suspend fun ask(): GithubState {
        val code =
            try {
                oauth.begin()
            } catch (e: IOException) {
                return GithubState.Out((e as? GithubException)?.why ?: GithubTrouble.NETWORK)
            }
        now.value = GithubState.Waiting(code)
        val until = clock() + code.seconds * SECOND
        var wait = code.interval
        while (true) {
            pause(wait * SECOND)
            if (clock() >= until) return GithubState.Out(GithubTrouble.LATE)
            when (val said = polled(code)) {
                is GithubAnswer.Granted -> return keep(said.token)
                is GithubAnswer.Refused -> return GithubState.Out(said.why)
                is GithubAnswer.Slower -> wait = maxOf(wait + SLOWER, said.interval ?: 0)
                GithubAnswer.Wait -> Unit
            }
        }
    }

    /** A connection lost on the way (the phone changes networks) ends nothing: it only asks more slowly from then on. */
    private fun polled(code: DeviceCode): GithubAnswer =
        try {
            oauth.poll(code)
        } catch (e: IOException) {
            if ((e as? GithubException)?.why == GithubTrouble.SETUP) GithubAnswer.Refused(GithubTrouble.SETUP) else GithubAnswer.Slower(null)
        }

    private fun keep(token: GithubToken): GithubState {
        val login =
            try {
                oauth.whoAmI(token.access)
            } catch (_: IOException) {
                ""
            }
        synchronized(this) { tokens.put(token.named(login)) }
        return GithubState.In(login)
    }

    /**
     * Renews a token that is about to end. Called right before an engine gets it, because renewing ends the old token
     * at once and an engine that is already running keeps the one it was given.
     */
    @Synchronized
    fun renew() {
        val token = tokens.get() ?: return
        val refresh = token.refresh ?: return
        if ((token.endsAt ?: return) - clock() > MARGIN) return
        val said =
            try {
                oauth.renew(refresh)
            } catch (_: IOException) {
                return
            }
        when (said) {
            is GithubAnswer.Granted -> tokens.put(said.token.named(token.login))
            GithubAnswer.Refused(GithubTrouble.ENDED) -> ended(token)
            else -> Unit
        }
    }

    /** Forgets the token on this phone; the permission itself is taken back at GitHub ([GithubApp.permissionPage]). */
    suspend fun signOut() =
        withContext(io) {
            synchronized(this@GithubAccount) {
                tokens.put(null)
                now.value = known()
            }
        }

    @Synchronized
    private fun named(
        token: GithubToken,
        login: String,
    ) {
        if (tokens.get()?.access != token.access) return
        if (login != token.login) tokens.put(token.named(login))
        now.value = GithubState.In(login)
    }

    /** Only the token that was refused: another thread may have renewed it meanwhile. */
    @Synchronized
    private fun ended(token: GithubToken) {
        if (tokens.get()?.access != token.access) return
        tokens.put(null)
        now.value = GithubState.Out(GithubTrouble.ENDED)
    }

    private fun known(): GithubState = tokens.get()?.let { GithubState.In(it.login) } ?: if (oauth.ready) GithubState.Out() else GithubState.Unset

    private companion object {
        const val SECOND = 1000L
        const val SLOWER = 5L
        const val MARGIN = 30 * 60 * SECOND
    }
}
