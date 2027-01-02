package dev.clavent.ui.welcome

import dev.clavent.ClaventApp
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.RoleTestFailure
import dev.clavent.engine.RoleTestResult
import dev.clavent.engine.RoleToolTest
import dev.clavent.setup.FirstModel
import kotlinx.coroutines.delay

/** Why a key did not lead to a model that answers; each has one sentence that says what to do. */
internal enum class ConnectSnag { WRONG_KEY, NO_NET, LIMIT, NO_MODEL, SERVICE, REFUSED }

internal sealed interface Connected {
    data class Yes(
        val models: List<String>,
        val model: String,
        val profiles: Map<String, ModelProfile>,
    ) : Connected

    /** [why] is the service's own short reason, never the key. */
    data class No(
        val snag: ConnectSnag,
        val why: String? = null,
    ) : Connected
}

/** Tries a key for real: asks the service for its models, then has one of them answer and use a tool. */
internal class ModelConnect(
    private val fetch: suspend (ProviderSpec, String) -> ModelCheckResult,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val test: suspend (ProviderSpec, String, String) -> RoleTestResult,
) {
    suspend fun connect(key: String): Connected {
        val spec = FirstModel.spec()
        val listed =
            when (val answer = fetch(spec, key)) {
                is ModelCheckResult.Fetched -> answer
                is ModelCheckResult.Failed -> return Connected.No(listSnag(answer), answer.detail)
                is ModelCheckResult.Tested -> return Connected.No(ConnectSnag.SERVICE)
            }
        var no = Connected.No(ConnectSnag.NO_MODEL)
        for (model in FirstModel.toTry(listed.models)) {
            when (val answer = patient { test(spec, model, key) }) {
                is RoleTestResult.Passed ->
                    return Connected.Yes(FirstModel.talkers(listed.models), model, listed.profiles.mapKeys { FirstModel.bare(it.key) })
                is RoleTestResult.Failed -> {
                    if (answer.kind == RoleTestFailure.NETWORK) return Connected.No(ConnectSnag.NO_NET)
                    // A spent allowance is what waiting mends, so it is told before anything another model said.
                    if (no.snag != ConnectSnag.LIMIT) no = Connected.No(testSnag(answer), answer.detail)
                }
            }
        }
        return no
    }

    /** A crowded model is asked once more after a moment. */
    private suspend fun patient(ask: suspend () -> RoleTestResult): RoleTestResult {
        val first = ask()
        if (first !is RoleTestResult.Failed || (first.code ?: 0) < SERVER) return first
        pause(AGAIN_MS)
        return ask()
    }

    companion object {
        private const val BAD_REQUEST = 400
        private const val TOO_MANY = 429
        private const val SERVER = 500
        private const val AGAIN_MS = 2_000L

        internal fun testSnag(failed: RoleTestResult.Failed): ConnectSnag =
            when {
                failed.kind == RoleTestFailure.QUOTA -> ConnectSnag.LIMIT
                failed.kind == RoleTestFailure.TIMEOUT || (failed.code ?: 0) >= SERVER -> ConnectSnag.SERVICE
                failed.code != null -> ConnectSnag.REFUSED
                else -> ConnectSnag.NO_MODEL
            }

        /** Google answers a wrong key with 400: the list is asked with nothing else that could be wrong. */
        internal fun listSnag(failed: ModelCheckResult.Failed): ConnectSnag =
            when {
                failed.kind == ModelCheckFailure.AUTH || failed.code == BAD_REQUEST -> ConnectSnag.WRONG_KEY
                failed.kind == ModelCheckFailure.NETWORK -> ConnectSnag.NO_NET
                failed.code == TOO_MANY -> ConnectSnag.LIMIT
                else -> ConnectSnag.SERVICE
            }

        fun real(): ModelConnect {
            val discovery = ModelDiscovery()
            return ModelConnect(discovery::fetch) { spec, model, key -> RoleToolTest.test(spec, model, key) }
        }

        /** Keeps the key and makes the model that answered the main one. Nothing is kept of a key that failed. */
        fun keep(
            app: ClaventApp,
            key: String,
            found: Connected.Yes,
        ) {
            val id = FirstModel.ID
            app.dshProviders.setKey(id, key)
            app.dshProviders.upsert(FirstModel.spec(found.models))
            app.dshProviders.profiles.scanned(id, found.profiles)
            app.dshProviders.saveModels(id, found.models)
            app.dshProviders.profiles.update(id, found.model) { it.copy(probes = it.probes + mapOf(ModelFeature.CHAT to true, ModelFeature.TOOLS to true)) }
            app.settings.setDshProvider(id)
            app.settings.setDshModel(found.model)
        }
    }
}
