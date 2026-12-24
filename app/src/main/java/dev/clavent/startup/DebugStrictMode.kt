package dev.clavent.startup

/**
 * Debug-only StrictMode tripwire (perf report #3): the caller passes `BuildConfig.DEBUG`, so a
 * release build never installs a policy — this object only decides whether [enable] runs at all,
 * which keeps the gate itself unit-testable without Android's StrictMode on the test classpath.
 */
object DebugStrictMode {
    fun install(
        isDebug: Boolean,
        enable: () -> Unit,
    ) {
        if (isDebug) enable()
    }
}
