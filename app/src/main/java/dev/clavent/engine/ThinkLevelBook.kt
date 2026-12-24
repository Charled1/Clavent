package dev.clavent.engine

import android.content.SharedPreferences
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * What the engine last said about each model's thinking levels, kept so that the settings and the chat's model menu
 * can show them while the engine is stopped.
 */
class ThinkLevelBook(private val prefs: SharedPreferences) {
    private val json = Json { ignoreUnknownKeys = true }
    private val data = MutableStateFlow(load())
    val all: StateFlow<Map<String, ThinkLevels>> get() = data

    /** Asks the running engine about [routes]; a model it cannot resolve keeps what was known. */
    suspend fun learn(
        routes: List<DshRoute>,
        ask: suspend (List<DshRoute>) -> Map<String, ThinkLevels>,
    ) {
        val said = routes.distinctBy(::routeKey).chunked(AT_ONCE).fold(emptyMap<String, ThinkLevels>()) { known, some -> known + ask(some) }
        val next = data.value + said
        if (next == data.value) return
        data.value = next
        prefs.edit().putString(KEY, json.encodeToString(next)).apply()
    }

    private fun load(): Map<String, ThinkLevels> =
        runCatching { json.decodeFromString<Map<String, ThinkLevels>>(prefs.getString(KEY, "{}")!!) }.getOrDefault(emptyMap())

    private companion object {
        const val KEY = "levels"
        const val AT_ONCE = 100
    }
}

/** What to offer for [route]: what the engine said, else the usual three. */
internal fun Map<String, ThinkLevels>.of(route: DshRoute): ThinkLevels = this[routeKey(route)] ?: ThinkLevels.UNKNOWN

/** Each time the engine comes up: its word on every model that can be picked, shortly after it started so a waiting message goes first. */
internal suspend fun ClaventApp.learnThinkLevels(): Nothing =
    dshEngine.alive.collect { up ->
        if (!up) return@collect
        delay(AFTER_START_MS)
        val client = dshEngine.current ?: return@collect
        val ready = dshProviders.catalog().definitions().filter { !it.requiresKey || dshProviders.hasKey(it.id) }
        val offered = ready.flatMap { spec -> dshProviders.modelsFor(spec).map { DshRoute(spec.id, it) } }
        val picked = listOf(DshRoute.DEFAULT, DshRoute(settings.dshProvider.value, settings.dshModel.value)) + settings.backupRoutes.value
        try {
            thinkLevels.learn(picked + offered) { client.thinkLevels(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.log("engine", "thinking levels not read: ${e.javaClass.simpleName}")
        }
    }

private const val AFTER_START_MS = 3_000L
