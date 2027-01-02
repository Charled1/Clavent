package dev.clavent.navpaths

/** A short, explicitly armed demonstration in one app. No labels, typed text or coordinates. */
class Demonstration(private val clock: () -> Long = System::nanoTime) {
    private var app: String? = null
    private var start = 0L
    private val steps = mutableListOf<String>()

    @Synchronized fun begin(pkg: String) {
        check(pkg.matches(Regex("[A-Za-z0-9_.]{1,180}")))
        app = pkg
        start = clock()
        steps.clear()
    }

    @Synchronized fun accepts(pkg: String): Boolean = app == pkg && clock() - start in 0 until 60_000_000_000L && steps.size < 20

    @Synchronized fun click(
        pkg: String,
        id: String?,
        sensitive: Boolean,
    ) {
        if (sensitive || !accepts(pkg)) return
        if (id == null || !id.startsWith("$pkg:id/")) return
        val key = id.substringAfter(":id/")
        if (!key.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")) ||
            Regex("password|pin|otp|passcode|credit|card|secret|keypad|digit|pay|send|delete|confirm|[0-9]{3}", RegexOption.IGNORE_CASE).containsMatchIn(key)
        ) {
            return
        }
        steps += key
    }

    @Synchronized fun stop(): List<String> {
        val pkg = app ?: return emptyList()
        app = null
        val result = steps.map { "Find one visible $pkg:id/$it. Check the current screen and request any required approval before acting." }
        steps.clear()
        return result
    }
}
