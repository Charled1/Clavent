package dev.clavent.sports

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0076: mapping validation (paths, fields, templates, sizes) and the versioned JSON store. */
class SportsSourceMappingTest {
    @Test fun validBasketballMappingParses() {
        val mapping = SportsSourceMappings.parse(GAMES_MAPPING).getOrThrow()
        assertEquals("nba", mapping.leagueId)
        assertEquals("nba", mapping.resolvedLeagueId)
        assertEquals(Sport.BASKETBALL, mapping.sportEnum)
    }

    @Test fun customLeagueDerivesACustomId() {
        val mapping = SportsSourceMappings.parse(mappingJson(customLeague = "My Hoops League")).getOrThrow()
        assertEquals("custom.example-hoops-nba", mapping.resolvedLeagueId)
        val league = mapping.toLeague()!!
        assertEquals("My Hoops League", league.name)
        assertEquals(Sport.BASKETBALL, league.sport)
    }

    @Test fun watcherUsesLocalLeagueNamesAndOnlyCachedCustomStandings() =
        runBlocking {
            val kv = MemoryKv()
            val store = SportsSourceMappingStore(kv)
            val mapping = SportsSourceMappings.parse(mappingJson(customLeague = "My Hoops League")).getOrThrow()
            store.put(mapping).getOrThrow()
            var reads = 0
            val source =
                object : SportsSource by UnsupportedSource {
                    override suspend fun standings(league: League): Result<Standings> {
                        reads++
                        return Result.success(Standings(league.id, listOf(StandingRow(2, "a", "A", 3, "6", "", null))))
                    }
                }
            val hub = SportsHub(source, SportsPrefs(kv), mappingStore = store)
            val id = mapping.resolvedLeagueId
            val league = hub.leagueById(id)!!
            assertEquals("My Hoops League", hub.leagueName(id))
            assertEquals("NBA", hub.leagueName("nba"))
            assertEquals(null, hub.watchStandings(league))
            assertEquals(0, reads)
            val table = hub.standings(league).getOrThrow()
            assertEquals(table, hub.watchStandings(league))
            hub.clear()
            assertEquals(null, hub.watchStandings(league))
            assertEquals(1, reads)
            store.remove(mapping.id)
            assertEquals(id, hub.leagueName(id))
        }

    @Test fun unknownLeagueSportMismatchAndAmbiguousBindingAreRejected() {
        assertTrue(SportsSourceMappings.parse(mappingJson(leagueId = "nope")).isFailure)
        assertTrue(SportsSourceMappings.parse(mappingJson(leagueId = "tur.1")).isFailure)
        val both =
            mappingJson().replace(
                "\"leagueId\":\"nba\"",
                "\"leagueId\":\"nba\",\"customLeagueName\":\"X League\"",
            )
        assertTrue(SportsSourceMappings.parse(both).isFailure)
        val neither = mappingJson().replace("\"leagueId\":\"nba\",", "")
        assertTrue(SportsSourceMappings.parse(neither).isFailure)
    }

    @Test fun unknownTopLevelFieldIsRejected() {
        val withKey = GAMES_MAPPING.replace("\"schema\":1", "\"schema\":1,\"apiKey\":\"SENTINEL\"")
        val result = SportsSourceMappings.parse(withKey)
        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull()!!.message.orEmpty().contains("SENTINEL"))
    }

    @Test fun unknownTargetFieldAndBadPathsAreRejected() {
        val unknownField =
            mappingJson().replace(
                "\"home.name\":\"competitors[0].name\"",
                "\"home.label\":\"competitors[0].name\"",
            )
        assertTrue(SportsSourceMappings.parse(unknownField).isFailure)
        for (bad in listOf(
            "competitors..name",
            "competitors[",
            "competitors[x]",
            "competitors[0].name()",
            "a b.c",
            ".name",
            "name.",
            "a".repeat(300),
        )) {
            val parsed = SportsSourceMappings.parse(mappingJson(homeNamePath = bad))
            assertTrue("path should be rejected: $bad", parsed.isFailure)
        }
        val tooDeep = "a.b.c.d.e.f.g.h.i"
        assertTrue(SportsSourceMappings.parse(mappingJson(homeNamePath = tooDeep)).isFailure)
    }

    @Test fun onlyTheDocumentedTemplatesAreAllowed() {
        assertTrue(SportsSourceMappings.parse(mappingJson(dateTemplate = "{date:dd/MM/yyyy}")).isFailure)
        assertTrue(SportsSourceMappings.parse(mappingJson(dateTemplate = "{evil}")).isFailure)
        assertTrue(SportsSourceMappings.parse(mappingJson(dateTemplate = "{date:yyyy-MM-dd")).isFailure)
        val standingsDate =
            mappingJson().replace(
                "\"endpoint\":\"standings\"",
                "\"endpoint\":\"standings\",\"params\":{\"date\":\"{date:yyyyMMdd}\"}",
            )
        assertTrue(SportsSourceMappings.parse(standingsDate).isFailure)
        val summaryGame =
            mappingJson(summaryParams = "\"event\":\"{gameId}\"")
        assertTrue(SportsSourceMappings.parse(summaryGame).isSuccess)
        val summaryDate = mappingJson(summaryParams = "\"event\":\"{date:yyyyMMdd}\"")
        assertTrue(SportsSourceMappings.parse(summaryDate).isFailure)
    }

    @Test fun oversizedParamsAreRejected() {
        val many = (0..16).joinToString(",") { "\"p$it\":\"v\"" }
        val json = mappingJson().replace("\"lang\":\"en\"", many)
        assertTrue(SportsSourceMappings.parse(json).isFailure)
    }

    @Test fun badStateValueKeysAreRejected() {
        val json = mappingJson().replace("\"live\":[\"in\"]", "\"bogus\":[\"in\"]")
        assertTrue(SportsSourceMappings.parse(json).isFailure)
    }

    @Test fun missingRequiredGameFieldsAreRejected() {
        val json = mappingJson().replace("\"start\":\"date\",", "")
        assertTrue(SportsSourceMappings.parse(json).isFailure)
    }

    @Test fun jsonPathsExtractIndexesAndWildcards() {
        val root = SportsSourceMappings.json.parseToJsonElement("""{"a":[{"name":"x"},{"name":"y"}],"b":{"c":2}}""")
        assertEquals("x", SportsJsonPaths.scalar(root, "a[0].name"))
        assertEquals("x", SportsJsonPaths.scalar(root, "a[*].name"))
        assertEquals(2, SportsJsonPaths.extractAll(root, "a[*].name").size)
        assertEquals("2", SportsJsonPaths.scalar(root, "b.c"))
        assertEquals(null, SportsJsonPaths.scalar(root, "a[9].name"))
        assertEquals(null, SportsJsonPaths.scalar(root, "missing"))
        assertEquals(2, SportsJsonPaths.items(root, "a")!!.size)
        assertEquals(2, SportsJsonPaths.items(root, "a[*]")!!.size)
        assertEquals(null, SportsJsonPaths.items(root, "missing"))
    }

    @Test fun storeRoundTripsAuditsAndRecordsFetchStatus() {
        val kv = MemoryKv()
        val audit = mutableListOf<String>()
        val store = SportsSourceMappingStore(kv, audit::add)
        val mapping = SportsSourceMappings.parse(GAMES_MAPPING).getOrThrow()
        assertTrue(store.put(mapping).isSuccess)
        assertEquals(listOf(mapping), store.list())
        assertTrue(store.put(mapping.copy(serviceId = "other-svc")).isSuccess)
        assertTrue(audit.any { it.contains("action=add") })
        assertTrue(audit.any { it.contains("action=change") })
        store.recordFetch(mapping.id, "OK", 12)
        val reopened = SportsSourceMappingStore(kv, audit::add)
        assertEquals("OK", reopened.fetchStatus(mapping.id)?.status)
        assertEquals(12, reopened.fetchStatus(mapping.id)?.count)
        assertTrue(reopened.remove(mapping.id))
        assertFalse(reopened.remove(mapping.id))
        assertTrue(audit.any { it.contains("action=remove") })
        assertTrue(reopened.list().isEmpty())
        assertTrue(audit.none { it.contains("competitors") })
    }

    @Test fun corruptStoreReadsAsEmpty() {
        val kv = MemoryKv()
        kv.put(SportsSourceMappingStore.KEY, "not json")
        assertTrue(SportsSourceMappingStore(kv).list().isEmpty())
    }

    companion object {
        const val GAMES_MAPPING = """{
          "schema":1,"id":"example-hoops-nba","serviceId":"example-hoops","sport":"basketball","leagueId":"nba",
          "games":{"endpoint":"scoreboard","params":{"date":"{date:yyyyMMdd}","lang":"en"},"items":"events",
            "stateValues":{"live":["in"],"final":["post"],"scheduled":["pre"]},
            "fields":{"id":"id","home.teamId":"competitors[0].id","home.name":"competitors[0].name",
              "home.abbr":"competitors[0].abbreviation","home.score":"competitors[0].score",
              "away.teamId":"competitors[1].id","away.name":"competitors[1].name",
              "away.abbr":"competitors[1].abbreviation","away.score":"competitors[1].score",
              "state":"status.type.state","start":"date","clock":"status.displayClock","period":"status.period"}},
          "standings":{"endpoint":"standings","items":"groups","rows":"entries","group":"name",
            "fields":{"rank":"rank","teamId":"team.id","name":"team.name",
              "played":"played","points":"points","diff":"diff","note":"note"}},
          "teams":{"endpoint":"teams","items":"teams","fields":{"id":"id","name":"name","abbr":"abbreviation"}},
          "summary":{"endpoint":"summary","params":{"event":"{gameId}"},"items":"stats",
            "fields":{"label":"label","home":"home","away":"away"}}
        }"""

        fun mappingJson(
            leagueId: String = "nba",
            customLeague: String? = null,
            homeNamePath: String = "competitors[0].name",
            dateTemplate: String = "{date:yyyyMMdd}",
            summaryParams: String = "\"event\":\"{gameId}\"",
        ): String {
            val binding =
                if (customLeague != null) {
                    "\"customLeagueName\":\"$customLeague\""
                } else {
                    "\"leagueId\":\"$leagueId\""
                }
            return GAMES_MAPPING
                .replace("\"leagueId\":\"nba\"", binding)
                .replace("competitors[0].name", homeNamePath)
                .replace("{date:yyyyMMdd}", dateTemplate)
                .replace("\"event\":\"{gameId}\"", summaryParams)
        }
    }
}
