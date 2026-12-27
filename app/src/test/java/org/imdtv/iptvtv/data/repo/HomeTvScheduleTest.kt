package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.db.ChannelEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTvScheduleTest {
    private val minute = 60_000L
    private fun row(name: String, category: String? = null, country: String? = null, genre: String? = null) =
        AutoRow(1, name, category, country, genre)
    private fun ch(id: Long, name: String) = ChannelEntity(id = id, providerId = 1, categoryId = null, remoteId = "$id",
        name = name, logo = null, number = null, tvgId = null, streamUrl = "")
    private fun p(title: String, start: Long, length: Long = 30, fromName: Boolean = false) =
        GuideProgramme(title, null, null, start * minute, (start + length) * minute, fromName = fromName)

    @Test fun recognisesDanishLabelsAndExplicitChannelCountry() {
        assertTrue(isDanishHomeChannel(row("TV 2", "Danmark")))
        assertTrue(isDanishHomeChannel(row("TV3", "Danske kanaler")))
        assertTrue(isDanishHomeChannel(row("DR1 HD", "Mixed")))
        assertTrue(isDanishHomeChannel(row("DK: TV 2", "Mixed", "SE")))
        assertTrue(isDanishHomeChannel(row("TV 2 Charlie", country = "DK")))
        assertFalse(isDanishHomeChannel(row("NO: TV2", "Danmark", "DK")))
        assertFalse(isDanishHomeChannel(row("TV2", "Norway", "NO")))
        assertFalse(isDanishHomeChannel(row("BBC One", "UK", "GB")))
        assertFalse(isDanishHomeChannel(row("TV2")))
    }

    @Test fun identifiesSportsChannelsFromNamesCategoriesAndEPG() {
        assertTrue(isHomeSportChannel(row("TV3 Sport")))
        assertTrue(isHomeSportChannel(row("Channel 10", "Sports")))
        assertTrue(isHomeSportChannel(row("Channel 11", genre = "SPORTS")))
        assertFalse(isHomeSportChannel(row("DR1", "Dansk", "DK")))
        assertTrue(isHomeSportProgramme(p("Håndbold: Danmark – Sverige", 15), false))
        assertTrue(isHomeSportProgramme(p("Premier League", 15), true))
        assertFalse(isHomeSportProgramme(p("Superliga highlights", 15), true))
        assertFalse(isHomeSportProgramme(p("Bagedysten", 15), false))
    }

    @Test fun startersAreRealFutureProgrammesAndDeduplicatedAcrossQualityCopies() {
        val dr = ch(1, "DR1 HD"); val dr4k = ch(2, "DR1 4K"); val tv2 = ch(3, "TV 2")
        val schedules = mapOf(1L to listOf(p("Already on", 0), p("No information available", 11), p("Aftenshowet", 20)),
            2L to listOf(p("Aftenshowet", 20)),
            3L to listOf(p("TV 2", 12), p("Træner", 13, fromName = true), p("Kort trailer", 14, 2), p("Nyhederne", 15), p("For sent", 70)))
        assertEquals(listOf("Nyhederne", "Aftenshowet"), homeTvStarts(listOf(dr, dr4k, tv2), schedules,
            10 * minute, 60 * minute, emptySet()).map { it.p.title })
    }

    @Test fun liveSportExcludesUpcomingFinishedReplaysNewsAndGenericShows() {
        val dr = ch(1, "DR1"); val sport = ch(2, "TV3 Sport"); val copy = ch(3, "TV3 Sport 4K"); val news = ch(4,"News"); val replay = ch(5,"Sport X"); val later = ch(6,"Sport Y")
        val schedules = mapOf(1L to listOf(p("Direkte håndbold: Danmark – Sverige", 10, 90)),
            2L to listOf(p("Arsenal v Chelsea", 20, 90)), 3L to listOf(p("Arsenal v Chelsea", 20, 90)),
            4L to listOf(p("Live: nyheder", 15, 60)), 5L to listOf(p("Live NFL replay", 15, 60)),
            6L to listOf(p("Premier League", 10, 15), p("Live Test Cricket", 60, 90)))
        val channels = listOf(dr, sport, copy, news, replay, later)
        val live = homeLiveSport(channels, schedules, 30 * minute, setOf(2L,3L,5L,6L))
        assertEquals(listOf("Arsenal v Chelsea", "Direkte håndbold: Danmark – Sverige"), live.map { it.p.title })
        assertEquals(listOf("Live Test Cricket"), homeTvStarts(channels, schedules, 30 * minute + 1, 90 * minute, setOf(2L,3L,5L,6L), onlySport = true).map { it.p.title })
        assertFalse(isHomeLiveSportEvent(p("Sportsnyheder", 10), true))
        assertFalse(isHomeLiveSportEvent(p("NFL Fantasy", 10), true))
        assertFalse(isHomeLiveSportEvent(p("Fodbold: genudsendelse", 10), true))
        assertTrue(isHomeLiveSportEvent(p("Direkte: Tour de France", 10), false))
    }

    @Test fun sportAndDanishRowsChooseDifferentUpcomingProgrammesAndRespectAgeFilters() {
        val dr = ch(1, "DR1"); val tv2 = ch(2, "TV 2"); val sport = ch(3, "TV3 Sport")
        val channels = listOf(dr, tv2, sport)
        val schedules = mapOf(1L to listOf(p("Håndbold: Danmark – Sverige", 15), p("Aftenshowet", 45)),
            2L to listOf(p("Nyhederne", 20)), 3L to listOf(p("Sportsnyheder", 12), p("Arsenal v Chelsea", 25)))
        val ids = setOf(3L)
        val sports = homeTvStarts(channels, schedules, 10 * minute, 60 * minute, ids, onlySport = true)
        val danish = homeTvStarts(channels, schedules, 10 * minute, 60 * minute, ids, excludeSport = true,
            permits = { it.title != "Sportsnyheder" })
        assertEquals(listOf("Håndbold: Danmark – Sverige", "Arsenal v Chelsea"), sports.map { it.p.title })
        assertEquals(listOf("Nyhederne", "Aftenshowet"), danish.map { it.p.title })
    }
}
