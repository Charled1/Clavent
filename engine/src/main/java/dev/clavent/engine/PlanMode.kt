package dev.clavent.engine

import dev.clavent.brain.BrainCall
import dev.clavent.brain.BrainDid
import dev.clavent.brain.ToolCard
import dev.clavent.chat.PlanPrompt
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.UUID

/** Plan first: the chat reads and asks, and changes nothing until the user agrees to its plan. Outlives a restart. */
internal class PlanMode(
    home: File,
    private val session: String,
    private val ask: (suspend (QuestionRequest) -> List<QuestionAnswer>)?,
    private val agreed: (String) -> Unit,
) {
    private val mark = File(File(home, FOLDER), session)

    val on get() = mark.exists()

    fun set(on: Boolean) {
        if (on) {
            mark.parentFile?.mkdirs()
            mark.writeText("")
        } else {
            mark.delete()
        }
    }

    /** The answer to a call while planning; null lets it through. The policy's own questions come on top of this. */
    suspend fun meets(
        c: BrainCall,
        reads: Boolean,
    ): BrainDid? =
        when {
            c.tool == GIVE ->
                if (on) {
                    review(
                        (c.arguments["plan"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(),
                    )
                } else {
                    BrainDid("FAILED", "You are not planning any more. Carry the agreed plan out.")
                }
            !on || reads || c.tool in FREE -> null
            else -> BrainDid("FAILED", "You are planning: only look and ask. Nothing may change before the user agrees to the plan. Put this into the plan instead.")
        }

    private suspend fun review(plan: String): BrainDid {
        if (plan.isEmpty()) return BrainDid("FAILED", "Write the whole plan in `plan`.")
        val asker = ask ?: return BrainDid("FAILED", "Nobody is there to agree. End here with the plan as your answer.")
        val q = UserQuestion("plan-review", "", null, listOf(QuestionOption(YES, null), QuestionOption(NO, null)), false, plan, PlanPrompt.REVIEW_KIND, YES)
        val said = asker(QuestionRequest("plan-${UUID.randomUUID()}", session, listOf(q))).firstOrNull()
        val words = said?.custom?.trim().orEmpty()
        return when {
            said?.selected == listOf(YES) -> {
                set(false)
                val final = words.ifEmpty { plan }
                agreed(final)
                BrainDid(
                    "NO_CHANGE",
                    "The user agreed to this plan${if (words.isEmpty() || words == plan) "" else " after changing it"}. Carry it out now, step by step, and keep its steps in ${TurnWork.TODO}. Give a helper its part of the plan in full. Agreeing to the plan approves no single action: the app still asks where it must.\n\n$final",
                )
            }
            !on -> BrainDid("FAILED", "The user left plan mode without agreeing. Do not carry the plan out; ask what they want.")
            words.isNotEmpty() || said?.selected == listOf(NO) ->
                BrainDid(
                    "NO_CHANGE",
                    "The user does not agree yet${if (words.isEmpty()) ". Ask what should be different" else " and says: $words"}. Change the plan and give it again with $GIVE.",
                )
            else -> BrainDid("NO_CHANGE", "The user has not decided. End your answer here; nothing may be done yet.")
        }
    }

    companion object {
        const val GIVE = "give_plan"
        const val FOLDER = ".plan"
        private const val YES = "Approve"
        private const val NO = "Keep planning"
        private val FREE = setOf(TurnWork.ASK, TurnWork.TODO, TurnWork.ABORT, TurnTeam.audit.name)

        val CARD =
            ToolCard(
                GIVE,
                "Show the user the whole plan. They may change it, agree, or ask for another. Call it again with the whole plan when it changes.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("plan") {
                            put("type", "string")
                            put("description", "Markdown, in the user's language.")
                        }
                    }
                    putJsonArray("required") { add("plan") }
                },
                write = false,
                resource = GIVE,
            )

        const val RULES = """PLAN MODE. The user wants a plan before anything is done.
- Only look and ask: read what the work touches. Every tool that changes something is closed until the user agrees.
- Ask with ${TurnWork.ASK} what the request leaves open and what would change the result: at most four short questions at once, with choices. Do not ask what you can find out.
- Then call $GIVE with the whole plan: what will be there in the end; numbered steps, each with what it touches and, when the crew works on it, which agent does it; what can go wrong and what you do then; how the result is checked; and what the user may not have thought of.
- For code, name the files and the tests. For a video or a picture story, the steps are the scenes: what is seen, what is said, how long. For money, messages and deleting, say exactly what would be sent, paid or removed.
- Keep it as short as the work allows. After $GIVE says that the user agreed, carry the plan out in the same turn."""
    }
}
