package dev.clavent.sports

/**
 * ADR-0046 catalog, as of the public BYOK build: football comes from the user's own live-football-api
 * key (ADR-0067 §7); basketball and volleyball stay catalogued so their toggles can honestly say that
 * no source covers them yet, instead of showing scraped data or disappearing.
 */
object Leagues {
    /** [path] holds the provider league names to match, '|' separated (see LiveFootballLeagueMap). */
    private fun football(
        id: String,
        region: Region,
        name: String,
        providerNames: String,
    ) = League(id, Sport.FOOTBALL, region, name, Source.LIVE_FOOTBALL, providerNames)

    private fun unsupported(
        sport: Sport,
        id: String,
        region: Region,
        name: String,
    ) = League(id, sport, region, name, Source.NONE, id)

    val ALL: List<League> =
        listOf(
            football("tur.1", Region.TR, "Süper Lig", "Süper Lig|Trendyol Süper Lig|Super Lig|Turkish Super Lig"),
            football("tur.2", Region.TR, "1. Lig", "1. Lig|TFF 1. Lig|Turkish First League"),
            football(
                "uefa.champions",
                Region.INT,
                "UEFA Şampiyonlar Ligi",
                "Champions League|UEFA Champions League|Şampiyonlar Ligi",
            ),
            football("uefa.europa", Region.INT, "UEFA Avrupa Ligi", "Europa League|UEFA Europa League|Avrupa Ligi"),
            football(
                "uefa.europa.conf",
                Region.INT,
                "UEFA Konferans Ligi",
                "Conference League|UEFA Conference League|UEFA Europa Conference League|Konferans Ligi",
            ),
            football("eng.1", Region.INT, "Premier League", "Premier League|English Premier League"),
            football("esp.1", Region.INT, "La Liga", "La Liga"),
            football("ger.1", Region.INT, "Bundesliga", "Bundesliga"),
            football("ita.1", Region.INT, "Serie A", "Serie A"),
            football("fra.1", Region.INT, "Ligue 1", "Ligue 1"),
            unsupported(Sport.BASKETBALL, "nba", Region.INT, "NBA"),
            unsupported(Sport.BASKETBALL, "fiba", Region.INT, "FIBA"),
            unsupported(Sport.BASKETBALL, "el.E", Region.INT, "EuroLeague"),
            unsupported(Sport.BASKETBALL, "el.U", Region.INT, "EuroCup"),
            unsupported(Sport.VOLLEYBALL, "tvf.efeler", Region.TR, "Efeler Ligi"),
            unsupported(Sport.VOLLEYBALL, "tvf.sultanlar", Region.TR, "Sultanlar Ligi"),
        )

    /** Followed when the user has not chosen yet. */
    val DEFAULT_FOLLOWED = setOf("tur.1", "uefa.champions", "el.E", "tvf.efeler", "tvf.sultanlar")

    fun byId(id: String?) = ALL.firstOrNull { it.id == id }

    fun of(sport: Sport) = ALL.filter { it.sport == sport }

    /** Sports with at least one catalogued league; these get a toggle even when no source covers them yet. */
    fun sports(): List<Sport> = Sport.entries.filter { s -> ALL.any { it.sport == s } }

    /** True when a keyed source actually serves this sport (football only in the public build). */
    fun covered(sport: Sport): Boolean = ALL.any { it.sport == sport && it.source == Source.LIVE_FOOTBALL }
}
