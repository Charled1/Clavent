package dev.clavent.sports

/** Screen logic of the sports area kept out of Compose (ADR-0046, maket 3). */
object SportsView {
    enum class Section { FAVORITE, LIVE, COMING, DONE }

    /** Takip: the favourite team's games first, then live, coming (by start), finished (latest first); empty ones dropped. */
    fun sections(
        games: List<Game>,
        isFavorite: (Game) -> Boolean,
    ): List<Pair<Section, List<Game>>> {
        val (fav, rest) = games.partition(isFavorite)
        return listOf(
            Section.FAVORITE to fav.sortedBy { it.start },
            Section.LIVE to rest.filter { it.state == GameState.LIVE }.sortedBy { it.start },
            Section.COMING to rest.filter { it.state == GameState.PRE }.sortedBy { it.start },
            Section.DONE to rest.filter { it.state == GameState.POST }.sortedByDescending { it.start },
        ).filter { it.second.isNotEmpty() }
    }

    /** One sport needs no picker. */
    fun showPicker(visible: List<Sport>) = visible.size > 1
}
