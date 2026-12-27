package org.imdtv.iptvtv.data.sports

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeUpcomingTest {
    private val premier = LEAGUES.first { it.slug == "eng.1" }
    private val nba = LEAGUES.first { it.slug == "nba" }
    private val liga = LEAGUES.first { it.slug == "esp.1" }
    private val side = Side("1", "Team", "Team", "T", null, null)
    private fun game(id: String, league: League = premier, start: Long = 2000, state: GameState = GameState.PRE, timed: Boolean = true) =
        Game(id, league, league.name, null, start, state, "", side, side, emptyList(), timed = timed)

    @Test fun followsOnlyChosenLeaguesAndSortsAcrossSports() {
        val games = listOf(game("late", start = 4000), game("other", liga), game("early", nba, 1500), game("mid"))
        assertEquals(listOf("early", "mid", "late"), homeUpcomingGames(games, setOf(premier.id, nba.id), 1000).map { it.id })
        assertEquals(emptyList<Game>(), homeUpcomingGames(games, emptySet(), 1000))
    }

    @Test fun hidesOldLiveFinishedAndUntimedGames() {
        val games = listOf(game("now", start = 1000), game("past", start = 999), game("live", state = GameState.IN),
            game("done", state = GameState.POST), game("unknown", timed = false), game("next"))
        assertEquals(listOf("next"), homeUpcomingGames(games, setOf(premier.id), 1000).map { it.id })
    }

    @Test fun deduplicatesAcrossDaysWithoutLosingSameIdsInDifferentLeagues() {
        val a = game("same")
        val b = game("same", nba, 3000)
        assertEquals(listOf(a, b), homeUpcomingGames(listOf(b, a, a), setOf(premier.id, nba.id), 1000))
    }

    @Test fun limitsHomeRowToSoonestTwelveFixtures() {
        val games = (1..20).reversed().map { game(it.toString(), start = 1000L + it) }
        assertEquals((1..12).map(Int::toString), homeUpcomingGames(games, setOf(premier.id), 1000).map { it.id })
    }
}
