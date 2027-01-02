package dev.clavent.ui.welcome

/** The pages of the first start, in the order somebody new sees them (ADR-0124). */
internal enum class WelcomeStage {
    /** The waking and "Merhaba, ben Clavent." */
    HELLO,

    /** What to begin with: only the picked areas come first, and the first questions are about them. */
    AREAS,

    /** Why a service is needed and how Google's free one is got. */
    SERVICE,

    /** The key is pasted here and tried. */
    KEY,

    /** Another service, on the model page. */
    OTHER,

    /** Only talk, or use the phone too. */
    WAY,

    /** The permissions for using the phone, in the detailed setup. */
    PHONE,

    /** The first question; its answer comes with the card that opens the area. */
    FIRST,

    /** The detailed setup, for somebody who knows it. */
    DETAIL,
}

internal object WelcomeFlow {
    /** Where the back key leads; null leaves the app, as it would on any first page. */
    fun back(stage: WelcomeStage): WelcomeStage? =
        when (stage) {
            WelcomeStage.HELLO -> null
            WelcomeStage.AREAS, WelcomeStage.DETAIL -> WelcomeStage.HELLO
            WelcomeStage.SERVICE -> WelcomeStage.AREAS
            WelcomeStage.KEY, WelcomeStage.OTHER -> WelcomeStage.SERVICE
            WelcomeStage.WAY, WelcomeStage.PHONE, WelcomeStage.FIRST -> stage
        }

    fun afterWay(usesPhone: Boolean): WelcomeStage = if (usesPhone) WelcomeStage.PHONE else WelcomeStage.FIRST

    /** The thread at the top: how much of the way is behind. */
    fun progress(stage: WelcomeStage): Float =
        when (stage) {
            WelcomeStage.HELLO, WelcomeStage.DETAIL -> 0f
            WelcomeStage.AREAS -> 0.2f
            WelcomeStage.SERVICE, WelcomeStage.OTHER -> 0.4f
            WelcomeStage.KEY -> 0.6f
            WelcomeStage.WAY -> 0.7f
            WelcomeStage.PHONE -> 0.85f
            WelcomeStage.FIRST -> 1f
        }
}
