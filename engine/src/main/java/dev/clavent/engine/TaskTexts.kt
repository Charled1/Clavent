package dev.clavent.engine

/** What a background job's result says when it is not the agent's own words (strings.xml in production). */
interface TaskTexts {
    /** The work broke off for a reason that has no words of its own. */
    fun engineClosed(): String

    fun noAnswer(): String

    /** [unconfirmed]: what the agent itself said it could not confirm. */
    fun needsCheck(unconfirmed: String? = null): String

    fun notificationFailed(): String

    /** Why the work could not start. */
    fun trouble(why: ChatTrouble): String
}
