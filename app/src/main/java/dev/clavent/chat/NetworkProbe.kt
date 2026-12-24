package dev.clavent.chat

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Whether this phone can reach the model provider right now (a validated internet connection).
 * Checked before a chat turn is dispatched to the dsh engine and watched while a turn runs, so an
 * offline phone fails fast with a clear notice instead of leaving the turn "working" until the
 * no-reply/silence watchdog fires (2.0 report item 23). The Android implementation is
 * [AndroidNetworkProbe]; tests inject a fake.
 */
interface NetworkProbe {
    /** True when the active network has INTERNET and VALIDATED capabilities right now. */
    fun isOnline(): Boolean

    /** The online state, emitted again whenever it changes. */
    val online: Flow<Boolean>
}

/** The probe used where no connectivity check is wired: always online, never changes. */
object AlwaysOnlineNetworkProbe : NetworkProbe {
    override fun isOnline(): Boolean = true

    override val online: Flow<Boolean> = flowOf(true)
}
