package dev.clavent.sports

import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.apivault.DefaultApiExecutor
import dev.clavent.apivault.androidApiVault
import dev.clavent.invest.price.Http
import dev.clavent.invest.price.HttpRequest
import java.net.URI

/** The sports area's sources and settings. */
internal fun wireSports(app: ClaventApp): SportsHub {
    // ADR-0067 §7 + ADR-0076: football from the user's own live-football-api key, plus any
    // agent-managed vault mappings (the mapped source wins for its league).
    val footballVault = androidApiVault(app, app.secrets)
    val sportsExecutor = DefaultApiExecutor(footballVault, audit = app.audit::write)
    val sportsKv = SharedKv(app)
    val sportsMappings =
        SportsSourceMappingStore(
            sportsKv,
            app.audit::write,
            hostOf = { serviceId ->
                footballVault.service(serviceId)?.let { URI(it.baseUrl).host }
            },
        )
    val sportsPrefs =
        SportsPrefs(sportsKv, BuildConfig.PERSONAL_SPORTS, onFeedNotice = { league, failed ->
            SportsNotifier(app, app.proactiveFeed).sourceNotice(league, failed)
        })
    val espn =
        EspnSource(sportsPrefs) { url ->
            Http.default.get(HttpRequest(url))
        }
    return SportsHub(
        SourceRouter(
            LiveFootballSource(
                sportsExecutor,
                footballVault,
            ),
            personalSource = { league ->
                when (sportsPrefs.feed(league)) {
                    "espn" -> espn
                    "off" -> UnsupportedSource
                    else -> null
                }
            },
            mappedProvider = {
                sportsMappings.list().map { mapping ->
                    VaultMappedSource(
                        mapping,
                        sportsExecutor,
                        vault = footballVault,
                        onFetch = { status, count -> sportsMappings.recordFetch(mapping.id, status, count) },
                    )
                }
            },
        ),
        sportsPrefs,
        keyPresent = { footballVault.keyPresent(LiveFootballSource.SERVICE_ID) },
        mappingStore = sportsMappings,
    )
}
