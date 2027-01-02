package dev.clavent.pc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val pcJson =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

/** The paired computer. [n] is the number of the last order: the computer does none of them twice. */
@Serializable
data class PcPair(
    val id: String,
    val key: String,
    val at: List<String>,
    val port: Int,
    val name: String,
    val n: Long = 0,
) {
    override fun toString() = "PcPair($name)"
}

@Serializable
data class PcQuery(
    val question: String,
    val options: List<String> = emptyList(),
    val many: Boolean = false,
)

/** [kind]: card, quest, plan, or here for one that is answered only at the computer. */
@Serializable
data class PcAsk(
    val kind: String,
    val id: String,
    val head: String,
    val note: String = "",
    val code: String = "",
    val yes: String = "",
    val pays: Boolean = false,
    val print: String = "",
    val asks: List<PcQuery> = emptyList(),
    /** Who asks, as the computer draws it. */
    val look: String = "",
)

@Serializable
data class PcLane(
    val name: String,
    val stand: String,
    val ms: Long = 0,
    val busy: Boolean = false,
    val look: String = "",
)

@Serializable
data class PcSaid(
    val me: Boolean,
    val who: String = "",
    val text: String,
    val look: String = "",
)

@Serializable
data class PcStep(
    val text: String,
    val state: String = "",
    val note: String = "",
)

/** [state]: works, asks, done, or open for one that stopped before its end. */
@Serializable
data class PcWork(
    val id: Long,
    val title: String,
    val folder: String = "",
    val state: String,
    val at: Long = 0,
    val asks: List<PcAsk> = emptyList(),
    val lanes: List<PcLane> = emptyList(),
    val talk: List<PcSaid> = emptyList(),
    val plan: List<PcStep> = emptyList(),
    val goal: String = "",
    /** The steps of its plan, and how many are behind it; told in the short list too. */
    val steps: Int = 0,
    val made: Int = 0,
)

/** An app an agent built, offered for a try. [mine]: this phone said yes to it already. */
@Serializable
data class PcTrial(
    val id: String,
    val name: String,
    val about: String = "",
    val who: String = "",
    val size: Long,
    val print: String,
    val mine: Boolean = false,
    val look: String = "",
)

@Serializable
data class PcFolder(
    val path: String,
    val name: String,
)

@Serializable
data class PcView(
    val ok: String = "",
    val name: String = "",
    val now: Long = 0,
    val works: List<PcWork> = emptyList(),
    val trials: List<PcTrial> = emptyList(),
    val folders: List<PcFolder> = emptyList(),
    /** Who begins a new job; blank when nobody is ready there. */
    val agent: String = "",
)

@Serializable
data class PcAnswer(
    val picked: List<String>,
    val own: String,
)

@Serializable
internal data class PcReceipt(
    val ok: String = "",
    val name: String = "",
    val data: String = "",
)
