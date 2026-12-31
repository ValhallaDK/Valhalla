package org.imdtv.iptvtv.ui.home

import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.repo.HomeTvSchedule
import org.imdtv.iptvtv.data.repo.isPreferredHomeSportProgramme
import org.imdtv.iptvtv.data.repo.isPreferredHomeLeague
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.sports.Game
import org.imdtv.iptvtv.data.sports.GameState
import org.imdtv.iptvtv.data.sports.Side
import org.imdtv.iptvtv.data.sports.leagueById
import org.junit.Assert.*
import org.junit.Test

class PreferredHomeSportTest {
    private val minute = 60_000L
    private val now = 100 * minute
    private fun p(title: String, start: Long = now - minute, desc: String? = null) =
        GuideProgramme(title, desc, null, start, start + 120 * minute)
    private fun ch(id: Long) = ChannelEntity(id = id, providerId = 1, categoryId = null, remoteId = "$id",
        name = "Sport $id", logo = null, number = null, tvgId = null, streamUrl = "")

    @Test fun explicitCompetitionsAndOtherSports() {
        val allowed = listOf("Live: Premier League", "UEFA Champions League", "3F Superliga", "Live: NHL",
            "SHL: Frölunda - Färjestad", "Metal Ligaen", "HockeyAllsvenskan", "Elitehockeyligaen",
            "F1: Saudi Arabian Grand Prix", "Formel 1: træning", "UFC Fight Night", "UEFA Nations League",
            "LaLiga", "Bundesliga", "Serie A")
        val rejected = listOf("Live NFL", "Live: NBA", "Direkte håndbold", "EHF Champions League",
            "Champions League: handball", "AFC Champions League", "MLS: Miami vs LA", "Saudi Pro League",
            "Indian Premier League", "Brasileirão Série A", "World Cup", "LIVE F2", "F1 Academy", "Formula E",
            "NHL highlights", "UFC Countdown", "PFL MMA", "Live boxing", "KHL", "Liiga",
            "Live: unknown event", "Ishockey", "Football")
        allowed.forEach { assertTrue(it, isPreferredHomeSportProgramme(p(it))) }
        rejected.forEach { assertFalse(it, isPreferredHomeSportProgramme(p(it))) }
        assertTrue(isPreferredHomeSportProgramme(p("MNF", desc = "Live coverage of the Premier League fixture.")))
        assertFalse(isPreferredHomeSportProgramme(p("Champions League", desc = "Live coverage of EHF handball.")))
        assertFalse(isPreferredHomeSportProgramme(p("NHL", desc = "Recorded earlier.")))
    }

    private fun game(id: String, start: Long = now): Game {
        val league = checkNotNull(leagueById(id))
        return Game("g", league, league.name, null, start, GameState.IN, "",
            Side("1", "Arsenal", "Arsenal", "ARS", null, null),
            Side("2", "Chelsea", "Chelsea", "CHE", null, null), emptyList())
    }

    @Test fun cachedScoresOnlyIdentifyAllowedCurrentFixtures() {
        val programme = p("Arsenal v Chelsea")
        assertTrue(isPreferredHomeSportProgramme(programme, listOf(game("soccer/eng.1"))))
        assertFalse(isPreferredHomeSportProgramme(programme, listOf(game("soccer/usa.1"))))
        assertFalse(isPreferredHomeSportProgramme(programme, listOf(game("soccer/eng.1", now + 180 * minute))))
        assertTrue(isPreferredHomeLeague(checkNotNull(leagueById("soccer/uefa.nations"))))
        assertFalse(isPreferredHomeLeague(checkNotNull(leagueById("mma/pfl"))))
    }

    @Test fun bothHomeRowsFilterBeforeSelectingAndKeepTheirTimeWindows() {
        val channels = (1L..8L).map(::ch)
        val feed = HomeTvSchedule(danish = listOf(channels.last()), sports = channels,
            sportIds = channels.dropLast(1).map { it.id }.toSet(),
            near = mapOf(
                1L to listOf(p("Live NFL"), p("NHL: Oilers - Flames", now + 10 * minute)),
                2L to listOf(p("Live: NHL"), p("UFC Fight Night", now + 20 * minute)),
                3L to listOf(p("Live: Håndbold"), p("Live: NBA", now + 5 * minute)),
                4L to listOf(p("Direkte SHL: Frölunda - Färjestad"), p("F1: Qualifying", now + 35 * minute)),
                5L to listOf(p("Live: UEFA Champions League"), p("Champions League replay", now + 4 * minute), p("Premier League", now + 40 * minute)),
                6L to listOf(p("Live: UEFA Europa League", now - 150 * minute), p("NHL", now + 65 * minute)),
                7L to listOf(p("Live: PFL"), p("Premier League highlights", now + 8 * minute)),
                8L to listOf(p("Aftenshowet", now + 15 * minute)),
            ), ready = true, sportCountryById = channels.associate { it.id to "DK" })
        val rows = homeTvStartRows(feed, AppSettings(), now).associateBy { it.key }
        assertEquals(setOf("Live: NHL", "Direkte SHL: Frölunda - Färjestad", "Live: UEFA Champions League"),
            rows.getValue("sport").picks.map { it.p.title }.toSet())
        assertEquals(listOf("NHL: Oilers - Flames", "UFC Fight Night", "F1: Qualifying", "Premier League"),
            rows.getValue("sport_soon").picks.map { it.p.title })
        assertEquals(listOf("Aftenshowet"), rows.getValue("soon").picks.map { it.p.title })
    }
    @Test fun bothSportRowsUseOnlyAllowedCountriesAndPreferDanishCopies() {
        val channels = (1L..7L).map(::ch)
        val feed = HomeTvSchedule(
            sports = channels, sportIds = channels.map { it.id }.toSet(),
            sportCountryById = mapOf(1L to "US", 2L to "DK", 3L to "GB", 4L to "CA", 5L to "SE", 6L to "AU"),
            near = mapOf(
                1L to listOf(p("Live: NHL", now - minute), p("NHL: Oilers - Flames", now + 5 * minute)),
                2L to listOf(p("Live: NHL", now - 2 * minute), p("NHL: Oilers - Flames", now + 6 * minute)),
                3L to listOf(p("Live: UEFA Champions League"), p("Premier League", now + minute)),
                4L to listOf(p("Live: UFC Fight Night"), p("F1: Qualifying", now + 2 * minute)),
                5L to listOf(p("Live: SHL"), p("HockeyAllsvenskan", now + minute)),
                6L to listOf(p("Live: UFC 300"), p("UFC 301", now + minute)),
                7L to listOf(p("Live: Formula 1"), p("Serie A", now + minute)),
            ), ready = true,
        )
        val rows = homeTvStartRows(feed, AppSettings(), now).associateBy { it.key }
        assertEquals(listOf(2L, 3L, 4L), rows.getValue("sport").picks.map { it.ch.id })
        assertEquals(listOf(2L, 3L, 4L), rows.getValue("sport_soon").picks.map { it.ch.id })
    }
}
