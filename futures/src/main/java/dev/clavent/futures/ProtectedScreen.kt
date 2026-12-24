package dev.clavent.futures

/** Counter-based screen guard: nested Compose screens stay protected until the last one leaves. */
object ProtectedScreen {
    private var openCount = 0

    @Synchronized fun isOpen(): Boolean = openCount > 0

    @Synchronized fun enter() {
        openCount += 1
    }

    @Synchronized fun leave() {
        openCount = (openCount - 1).coerceAtLeast(0)
    }

    /** One screen's share of the guard: held while that screen is visible, never counted twice. */
    class Hold {
        private var held = false

        @Synchronized fun visible(on: Boolean) {
            if (on == held) return
            held = on
            if (on) enter() else leave()
        }
    }
}
