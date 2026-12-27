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
