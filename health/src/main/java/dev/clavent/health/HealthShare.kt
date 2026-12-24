package dev.clavent.health

import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext

/** Health readings follow the user's area switch (ADR-0100): the model sees numbers only while it is on "Modelle". */
object HealthShare {
    /** The tool whose answer the switch closes. */
    const val QUERY = "health_query"

    /** Code that may call any health tool has read health. */
    fun reads(tool: String): Boolean = tool.startsWith("health_")

    /** What the model is told instead of a number. */
    const val KEPT =
        "KEPT_ON_PHONE: the user keeps health numbers on the phone, so you do not get them. " +
            "Say so and do not guess them. " +
            "Only the user can open them to you, in Settings (Ayarlar) > Proactive (Proaktif) > What may I look at? " +
            "(Hangi veriye bakayım?) > Health (Sağlık) > With model (Modelle)."

    /** Whether the caller must be kept from the numbers now. */
    suspend fun closed(modelMayRead: () -> Boolean): Boolean = !modelMayRead() && !staysHere()

    /** The answer goes to code on this phone, an own tool or a mini app. Every other caller counts as the model. */
    suspend fun staysHere(): Boolean {
        val by = currentCoroutineContext()
        return by[TaskCalls.OwnTool] != null || by[TaskCalls.MiniApp] != null
    }
}
