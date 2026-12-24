package dev.clavent.engine

/** Model route sent with `initialize`. Third-party routes come from Settings → Model services. */
data class DshRoute(val provider: String, val model: String, val effort: String? = null) {
    companion object {
        val DEFAULT = DshRoute("deepseek-official", "deepseek-flash")
    }
}
