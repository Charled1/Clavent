package dev.clavent.ui.welcome

/** The pages of the first start, in the order somebody new sees them (ADR-0124). */
internal enum class WelcomeStage {
    /** The waking and "Merhaba, ben Clavent." */
    HELLO,

    /** Only talk, or use the phone too. */
    WAY,

    /** Why a service is needed and how Google's free one is got. */
    SERVICE,

    /** The key is pasted here and tried. */
    KEY,

    /** Another service, on the model page. */
    OTHER,

    /** The permissions for using the phone, in the detailed setup. */
    PHONE,

    /** The first job. */
    FIRST,

    /** The detailed setup, for somebody who knows it. */
    DETAIL,
}

internal object WelcomeFlow {
    /** Where the back key leads; null leaves the app, as it would on any first page. */
    fun back(stage: WelcomeStage): WelcomeStage? =
        when (stage) {
            WelcomeStage.HELLO -> null
            WelcomeStage.WAY, WelcomeStage.DETAIL -> WelcomeStage.HELLO
            WelcomeStage.SERVICE -> WelcomeStage.WAY
            WelcomeStage.KEY, WelcomeStage.OTHER -> WelcomeStage.SERVICE
            WelcomeStage.PHONE, WelcomeStage.FIRST -> stage
        }

    fun afterModel(usesPhone: Boolean): WelcomeStage = if (usesPhone) WelcomeStage.PHONE else WelcomeStage.FIRST

    /** The thread at the top: how much of the way is behind. */
    fun progress(stage: WelcomeStage): Float =
        when (stage) {
            WelcomeStage.HELLO, WelcomeStage.DETAIL -> 0f
            WelcomeStage.WAY -> 0.2f
            WelcomeStage.SERVICE, WelcomeStage.OTHER -> 0.4f
            WelcomeStage.KEY -> 0.6f
            WelcomeStage.PHONE -> 0.8f
            WelcomeStage.FIRST -> 1f
        }
}
