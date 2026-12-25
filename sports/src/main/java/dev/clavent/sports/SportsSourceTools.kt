package dev.clavent.sports

import dev.clavent.apivault.ApiExecutor
import dev.clavent.apivault.ApiVault
import dev.clavent.apivault.ServiceDefinition
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.failed
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.time.LocalDate

private const val MAX_MAPPING_CHARS = 32_768
private const val SUMMARY_TOKEN_MAX = 64
private const val SAMPLE_MAX = 3
private const val SAMPLE_TEXT_MAX = 80
private const val SAFE_MESSAGE_MAX = 300

/**
 * ADR-0076: the agent manages its sports source mappings itself, without a card. These tools change
 * only local mapping data — never a vault definition, a key or a limit — and every change is audited
 * by the store. `sports_source_set` validates the mapping, makes ONE dry-run fetch through the vault
 * executor and reports what parsed, so the agent can correct the field paths and call it again.
 */
fun sportsSourceTools(
    hub: SportsHub,
    store: SportsSourceMappingStore,
    vault: ApiVault,
    executor: ApiExecutor,
): List<PhoneTool> =
    listOf(
        sportsSourceListTool(hub, store, vault),
        sportsSourceSetTool(hub, store, vault, executor),
        sportsSourceRemoveTool(hub, store),
    )

private fun sportsSourceListTool(
    hub: SportsHub,
    store: SportsSourceMappingStore,
    vault: ApiVault,
): PhoneTool =
    object : SimpleTool(
        "sports_source_list",
        "sports",
        Risk.READ,
        "List the agent-managed sports source mappings: id, vault service and host, sport/league, " +
            "capabilities and the last fetch outcome. Mappings are app-local data; list and change them " +
            "here, never by editing a vault service.\nPolicy: runs directly.",
        {},
    ) {
        override suspend fun run(args: Args): ToolResult {
            val mappings = store.list()
            if (mappings.isEmpty()) {
                return ToolResult("No sports source mappings are connected yet.", Effect.NO_CHANGE)
            }
            val lines =
                mappings.map { mapping ->
                    val host = vault.service(mapping.serviceId)?.let { URI(it.baseUrl).host } ?: mapping.serviceId
                    val league = hub.leagueById(mapping.resolvedLeagueId)?.name ?: mapping.resolvedLeagueId
                    val capabilities =
                        listOfNotNull(
                            mapping.games?.let { "games" },
                            mapping.standings?.let { "standings" },
                            mapping.summary?.let { "summary" },
                            mapping.teams?.let { "teams" },
                        ).joinToString(",")
                    val fetch = store.fetchStatus(mapping.id)
                    val lastFetch = fetch?.let { "last=${it.status}(${it.count})" } ?: "last=never"
                    "${mapping.id} | service=${mapping.serviceId} host=${clean(host)} | " +
                        "${mapping.sport}/$league | capabilities=$capabilities | $lastFetch"
                }
            return ToolResult(lines.joinToString("\n"), Effect.NO_CHANGE)
        }
    }

private fun sportsSourceSetTool(
    hub: SportsHub,
    store: SportsSourceMappingStore,
    vault: ApiVault,
    executor: ApiExecutor,
): PhoneTool =
    object : SimpleTool(
        "sports_source_set",
        "sports",
        Risk.WRITE,
        "Create or replace one sports source mapping (strict JSON; follow the bundled spor-kaynagi " +
            "skill): which vault service endpoint feeds which sport/league and how its fields map. " +
            "The mapping is validated, then ONE dry-run call is made through the vault executor and " +
            "the result reports how many games parsed with a sample, so the paths can be corrected " +
            "by calling again. A failed dry run saves nothing. This never changes a vault service, " +
            "a key or a limit.\nPolicy: runs directly.",
        { string("mapping", "The strict JSON sports source mapping (see the spor-kaynagi skill)", required = true) },
    ) {
        override fun summarize(args: JsonObject): String {
            val id =
                (args["mapping"] as? JsonPrimitive)?.contentOrNull?.let {
                    SportsSourceMappings.parse(it).getOrNull()?.id
                }?.let(::clean) ?: "?"
            return "sports_source_set: $id"
        }

        override suspend fun run(args: Args): ToolResult {
            val raw = args.reqStr("mapping")
            return if (raw.length > MAX_MAPPING_CHARS) {
                failed(ErrorCode.INVALID_ARGUMENT, "the mapping is too large")
            } else {
                setMapping(hub, store, vault, executor, raw)
            }
        }
    }

private suspend fun setMapping(
    hub: SportsHub,
    store: SportsSourceMappingStore,
    vault: ApiVault,
    executor: ApiExecutor,
    raw: String,
): ToolResult {
    val parsed = SportsSourceMappings.parse(raw)
    val mapping = parsed.getOrNull()
    val service = mapping?.let { vault.service(it.serviceId) }
    return when {
        mapping == null ->
            failed(ErrorCode.INVALID_ARGUMENT, safeMessage(parsed.exceptionOrNull()))
        service == null ->
            failed(
                ErrorCode.NOT_FOUND,
                "unknown API service ${mapping.serviceId}; propose it with api_service_propose " +
                    "and let the user approve it first",
            )
        else -> finishSet(hub, store, executor, mapping, service)
    }
}

private suspend fun finishSet(
    hub: SportsHub,
    store: SportsSourceMappingStore,
    executor: ApiExecutor,
    mapping: SportsSourceMapping,
    service: ServiceDefinition,
): ToolResult {
    val knownEndpoints = service.endpoints.map { it.name }.toSet()
    val bindings =
        listOfNotNull(
            mapping.games?.let { "games" to it },
            mapping.standings?.let { "standings" to it },
            mapping.summary?.let { "summary" to it },
            mapping.teams?.let { "teams" to it },
        )
    val unknown = bindings.firstOrNull { (_, binding) -> binding.endpoint !in knownEndpoints }
    val league = mapping.toLeague()
    return when {
        unknown != null ->
            failed(
                ErrorCode.INVALID_ARGUMENT,
                "${unknown.first} endpoint ${unknown.second.endpoint} is not defined " +
                    "by service ${mapping.serviceId}",
            )
        league == null -> failed(ErrorCode.INVALID_ARGUMENT, "the league binding is invalid")
        else -> dryRunAndStore(hub, store, executor, mapping, league)
    }
}

private suspend fun dryRunAndStore(
    hub: SportsHub,
    store: SportsSourceMappingStore,
    executor: ApiExecutor,
    mapping: SportsSourceMapping,
    league: League,
): ToolResult {
    val day = hub.today()
    val dry = VaultMappedSource(mapping, executor).games(league, day)
    val games = dry.getOrNull()
    return when {
        games == null ->
            failed(
                ErrorCode.UNAVAILABLE,
                "dry run failed, nothing was saved: ${dry.exceptionOrNull()?.message.orEmpty()}",
            )
        else -> {
            val stored = store.put(mapping)
            if (stored.isFailure) {
                failed(ErrorCode.INVALID_ARGUMENT, safeMessage(stored.exceptionOrNull()))
            } else {
                store.recordFetch(mapping.id, "OK", games.size)
                hub.clear()
                ToolResult(dryRunText(mapping, league, day, games), Effect.CHANGED)
            }
        }
    }
}

private fun dryRunText(
    mapping: SportsSourceMapping,
    league: League,
    day: LocalDate,
    games: List<Game>,
): String {
    val warning =
        if (games.isEmpty()) {
            " Warning: no games parsed for $day — check the items path and field paths " +
                "against a day with games."
        } else {
            ""
        }
    val sample =
        games.take(SAMPLE_MAX).joinToString("\n") { game ->
            val home = clean(game.home.name)
            val away = clean(game.away.name)
            val line =
                if (game.home.score == null || game.away.score == null) {
                    "$home – $away"
                } else {
                    "$home ${game.home.score}-${game.away.score} $away"
                }
            line.take(SAMPLE_TEXT_MAX)
        }.ifEmpty { "(no games parsed)" }
    return "Sports source '${mapping.id}' saved for ${mapping.sport}/${clean(league.name)} " +
        "via ${mapping.serviceId}. Dry run parsed ${games.size} game(s) for $day.$warning\n" +
        untrusted("sports_source", sample)
}

private fun sportsSourceRemoveTool(
    hub: SportsHub,
    store: SportsSourceMappingStore,
): PhoneTool =
    object : SimpleTool(
        "sports_source_remove",
        "sports",
        Risk.WRITE,
        "Delete one agent-managed sports source mapping by its id from sports_source_list. Only the " +
            "local mapping goes away; the vault service and any key stay untouched.\nPolicy: runs directly.",
        { string("id", "The mapping id from sports_source_list", required = true) },
    ) {
        override fun summarize(args: JsonObject): String {
            val id = (args["id"] as? JsonPrimitive)?.contentOrNull?.let(::clean) ?: "?"
            return "sports_source_remove: $id"
        }

        override suspend fun run(args: Args): ToolResult {
            val id = args.reqStr("id").trim()
            return if (store.remove(id)) {
                hub.clear()
                ToolResult("Sports source mapping '$id' removed.", Effect.CHANGED)
            } else {
                failed(ErrorCode.NOT_FOUND, "unknown sports source mapping")
            }
        }
    }

private fun safeMessage(error: Throwable?): String =
    if (error is IllegalArgumentException) {
        error.message?.filter { !it.isISOControl() }?.take(SAFE_MESSAGE_MAX) ?: "the mapping is invalid"
    } else {
        "the mapping does not match the strict schema"
    }

private fun clean(raw: String): String = raw.filter { !it.isISOControl() }.take(SUMMARY_TOKEN_MAX)
