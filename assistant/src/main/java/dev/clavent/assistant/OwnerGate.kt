package dev.clavent.assistant

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ADR-0053 (lock screen A): once the assistant sheet opens on the lock screen the gate is armed. While the phone stays
 * locked, a chat call to anything but an [INFO_TOOLS] tool waits for the owner's fingerprint through the system keyguard
 * ([prompt] shows the sheet's button); the saved-PIN unlocker (ADR-0042) never runs while armed.
 */
class OwnerGate(
    private val locked: () -> Boolean,
    private val prompt: () -> Unit,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    @Volatile var armed = false
        private set

    private val _asking = MutableStateFlow(false)

    /** True while a call waits for the owner: the sheet shows its fingerprint button. */
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    @Volatile private var pending: CompletableDeferred<Boolean>? = null

    fun arm() {
        armed = true
    }

    fun disarm() {
        armed = false
    }

    fun mayAutoUnlock(): Boolean = !armed

    /**
     * Device check 2.8 (2026-12-06): what the model is told while the speaker is unverified, so it does not repeat
     * personal things it may already have in context. The tool gate stays the real protection.
     */
    fun lockedNote(): String? =
        if (armed && locked()) {
            "[Bağlam: Telefon kilitli ve konuşanın telefonun sahibi olduğu doğrulanmadı. Kişisel hiçbir şey paylaşma " +
                "(hafıza, kişiler, mesajlar, bildirimler, konum, önceki sohbetler, kullanıcı hakkında bildiklerin); yalnız " +
                "genel soruları yanıtla. Kişisel bir şey istenirse telefonda parmak iziyle onaylamasını söyle.]\n"
        } else {
            null
        }

    fun needsOwner(tool: String): Boolean = armed && tool !in INFO_TOOLS && locked()

    /** True = the call may go on. */
    suspend fun allow(tool: String): Boolean {
        if (!needsOwner(tool)) return true
        val wait = synchronized(this) { pending ?: CompletableDeferred<Boolean>().also { pending = it } }
        _asking.value = true
        prompt()
        return try {
            withTimeoutOrNull(timeoutMs) { wait.await() } ?: false
        } finally {
            synchronized(this) { if (pending === wait) pending = null }
            _asking.value = false
        }
    }

    /** The keyguard was dismissed by the owner (fingerprint, PIN or face). */
    fun ownerPresent() {
        armed = false
        resolve(true)
    }

    /** The owner check was cancelled or failed. */
    fun declined() = resolve(false)

    private fun resolve(answer: Boolean) {
        val wait = synchronized(this) { pending.also { pending = null } }
        wait?.complete(answer)
    }

    companion object {
        /** General-information tools a lock-screen session may use without the owner (user 2026-12-06). */
        val INFO_TOOLS = setOf("calendar_events")
        const val DEFAULT_TIMEOUT_MS = 60_000L
    }
}
