package dev.clavent.futures

/**
 * Holds the chart payload until index.html has loaded: `window.render` does not exist before that, and a call made
 * too early is lost. Each method returns the script to run now, or null. Main-thread only.
 */
class ChartRenderGate {
    private var ready = false
    private var pending: String? = null

    fun submit(payload: String): String? =
        if (ready) {
            script(payload)
        } else {
            pending = payload
            null
        }

    fun pageReady(): String? {
        ready = true
        return pending?.let(::script).also { pending = null }
    }

    fun pageLoading() {
        ready = false
    }

    private fun script(payload: String) = "window.render($payload);"
}
