package org.imdtv.iptvtv.data.sports

/** Keep Home's independent fetch small, including when many competitions are followed. */
internal const val HOME_UPCOMING_DAYS = 7
internal const val HOME_UPCOMING_LIMIT = 12

/** A provider may reuse an event ID in another competition. */
internal fun homeGameKey(game: Game) = "${game.league.id}:${game.id}"

/** Future fixtures in explicitly followed leagues, never live, finished or without a reliable start time. */
internal fun homeUpcomingGames(games: List<Game>, followed: Set<String>, now: Long): List<Game> =
    games.asSequence()
        .filter { it.league.id in followed && it.state == GameState.PRE && it.timed && it.start > now }
        .sortedWith(compareBy<Game> { it.start }.thenBy(::homeGameKey))
        .distinctBy(::homeGameKey)
        .take(HOME_UPCOMING_LIMIT)
        .toList()
