package dev.clavent.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

/** ADR-0053: whether Clavent is the phone's digital assistant. Clavent never takes the role itself; the user picks it. */
object AssistRole {
    enum class State { CLAVENT, OTHER, NONE }

    fun state(
        held: Boolean,
        current: String?,
    ): State =
        when {
            held -> State.CLAVENT
            current.isNullOrBlank() -> State.NONE
            else -> State.OTHER
        }

    /** "pkg/cls" from Settings.Secure voice_interaction_service → pkg. */
    fun packageOf(component: String?): String? = component?.takeIf { it.isNotBlank() }?.substringBefore('/')

    /** The state and the current assistant's name (null when none or Clavent). */
    fun read(context: Context): Pair<State, String?> {
        val held = runCatching { context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT) }.getOrDefault(false)
        val pkg = packageOf(runCatching { Settings.Secure.getString(context.contentResolver, "voice_interaction_service") }.getOrNull())
        val label =
            pkg?.let { p ->
                runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
            }
        val s = state(held, pkg)
        return s to label.takeIf { s == State.OTHER }
    }

    /** The system page where the user picks the digital assistant. */
    fun settingsIntent(context: Context): Intent =
        listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
            .map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            .first { it.resolveActivity(context.packageManager) != null }

    /** HyperOS keeps the power-button shortcut in its own settings; the general page is the reliable door. */
    fun powerKeyIntent(): Intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
