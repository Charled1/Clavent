package dev.clavent.apivault

/**
 * ADR-0067 §2: the ready-made Live Football API definition. It carries no key of any kind;
 * the user's own key stays in SecretStore. The free tier grants 500 credits once, hence the
 * 20/day cap and the 60-second minimum interval.
 */
object BuiltInServices {
    val liveFootballApi: ServiceDefinition by lazy {
        ServiceDefinitions.parse(FOOTBALL_JSON).getOrThrow()
    }

    fun definitions(): List<ServiceDefinition> = listOf(liveFootballApi)

    /** Seeds the built-ins once; a stored (possibly user-edited) copy wins over the default. */
    fun seedInto(vault: PrefsApiVault) {
        definitions().forEach { def ->
            if (vault.service(def.id) == null) vault.saveService(def)
        }
    }

    private const val FOOTBALL_JSON =
        """{"schema":1,"id":"live-football-api","name":"Live Football API",""" +
            """"baseUrl":"https://live-football-api.com/api/v1","auth":{"type":"query","name":"api_key"},""" +
            """"endpoints":""" +
            """[{"name":"matches","method":"GET","path":"/matches","query":["date","lang"],""" +
            """"params":{"date":{"type":"date"},"lang":{"type":"enum","values":["tr","en"]}}},""" +
            """{"name":"live_match_details","method":"GET","path":"/live_match_details","query":["match_id"],""" +
            """"params":{"match_id":{"type":"string","pattern":"^[A-Za-z0-9_-]{1,64}$"}}},""" +
            """{"name":"lineups","method":"GET","path":"/lineups","query":["match_id"],""" +
            """"params":{"match_id":{"type":"string","pattern":"^[A-Za-z0-9_-]{1,64}$"}}},""" +
            """{"name":"league_standings","method":"GET","path":"/league_standings","query":["league_id","season"],""" +
            """"params":{"league_id":{"type":"string","pattern":"^[A-Za-z0-9_-]{1,64}$"},""" +
            """"season":{"type":"string","pattern":"^[0-9]{4}(-[0-9]{4})?$"}}},""" +
            """{"name":"leagues","method":"GET","path":"/leagues"}],""" +
            """"response":{"success":"success","credits":"credits_remaining","data":"data"},""" +
            """"limits":{"dailyRequests":20,"minIntervalMs":60000}}"""
}
