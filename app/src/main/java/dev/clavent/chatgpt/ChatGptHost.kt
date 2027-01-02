package dev.clavent.chatgpt

import android.app.Application
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.ProviderSpec
import dev.clavent.social.LoopbackDoor
import dev.clavent.social.SocialWire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class ChatGptState(
    val email: String? = null,
    val signingIn: Boolean = false,
    val trouble: PlanTrouble? = null,
    /** Signed out here, but OpenAI did not confirm; the user can take the right back there. */
    val leftOver: Boolean = false,
)

/** The user's ChatGPT plan as one more service in the model list; its key is the sign-in's short-lived token. */
internal class ChatGptHost(private val app: ClaventApp) {
    private val plan by lazy { ChatGptPlan(app.secrets, SocialWire) }
    private val now = MutableStateFlow(ChatGptState())
    private var job: Job? = null
    val state: StateFlow<ChatGptState> = now

    fun look() {
        app.scope.launch(Dispatchers.IO) { if (!now.value.signingIn) now.value = now.value.copy(email = plan.account()?.email) }
    }

    fun signIn(open: (String) -> Unit) {
        if (now.value.signingIn) return
        now.value = ChatGptState(signingIn = true)
        job =
            app.scope.launch(Dispatchers.IO) {
                now.value =
                    try {
                        val account =
                            LoopbackDoor(path = ChatGptPlan.CALLBACK).use { door ->
                                val sign = plan.begin(door.redirect)
                                withContext(Dispatchers.Main) { open(sign.page) }
                                plan.finish(sign, door.await(app.getString(R.string.social_back)) ?: throw PlanException(PlanTrouble.DENIED))
                            }
                        val models = plan.models().map { it.slug }
                        if (models.isEmpty()) throw PlanException(PlanTrouble.NO_PLAN_RIGHT)
                        app.dshProviders.upsert(ProviderSpec(ChatGptPlan.PROVIDER, app.getString(R.string.chatgpt_name), ChatGptPlan.RESOURCE, ProviderSpec.API_RESPONSES, models, vision = true))
                        app.dshProviders.setKey(ChatGptPlan.PROVIDER, account.access)
                        ChatGptState(email = account.email)
                    } catch (e: PlanException) {
                        ChatGptState(trouble = e.why)
                    } catch (_: IOException) {
                        ChatGptState(trouble = PlanTrouble.NETWORK)
                    }
            }
    }

    fun giveUp() {
        job?.cancel()
        now.value = ChatGptState()
    }

    fun signOut() {
        app.scope.launch(Dispatchers.IO) {
            val over = plan.signOut()
            app.dshProviders.delete(ChatGptPlan.PROVIDER)
            now.value = ChatGptState(leftOver = !over)
        }
    }

    /**
     * Before the keys are handed on. Only the app's own process turns the token: two that turned it at once would end the
     * session. Blocking, off the main thread, and a failed turn leaves the old token to be refused by the service itself.
     */
    fun renew() {
        if (Application.getProcessName() != app.packageName || !app.dshProviders.hasKey(ChatGptPlan.PROVIDER)) return
        try {
            app.dshProviders.setKey(ChatGptPlan.PROVIDER, plan.access())
        } catch (e: PlanException) {
            if (e.why == PlanTrouble.ENDED) {
                app.dshProviders.setKey(ChatGptPlan.PROVIDER, null)
                now.value = ChatGptState(trouble = PlanTrouble.ENDED)
            }
        } catch (_: IOException) {
            // Offline: the token that is there may still hold.
        }
    }
}
