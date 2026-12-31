package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.backup.BSettings
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.settings.AppSettings
import org.junit.Assert.*
import org.junit.Test

class RadarTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val automatic = RadarOptions(true, emptySet(), false, 12, false)
    private fun ch(id: Long, name: String, category: String? = null, country: String? = null) =
        RadarChannel(ChannelEntity(id = id, providerId = 1, categoryId = null, remoteId = id.toString(),
            name = name, logo = null, number = null, tvgId = null, streamUrl = "https://example.test/$id"), category, country, null)
    private fun p(title: String, start: Int = -10, stop: Int = 30, rating: Int? = null, desc: String? = null, name: Boolean = false) =
        GuideProgramme(title, desc, null, now + start * min, now + stop * min, rating, fromName = name)

    @Test fun explicitInterestsOutrankFamiliarChannels() {
        val history = ch(1, "DR2", country = "DK")
        val sport = ch(2, "Sport", "Sports")
        val result = rankRadar(listOf(history, sport), mapOf(1L to listOf(p("Vikingernes historie")), 2L to listOf(p("Fodbold"))),
            now, setOf(2L), listOf(2L), automatic.copy(interests = setOf(RadarTopic.HISTORY)))
        assertEquals(1L, result.first().channel.id)
        assertEquals(RadarReason.INTEREST, result.first().reason)
        assertEquals(RadarTopic.HISTORY, result.first().topic)
    }

    @Test fun recentAndFavouriteChannelsInfluenceSimilarProgrammes() {
        val familiar = ch(1, "News 24", "News")
        val similar = ch(2, "DR1")
        val other = ch(3, "Channel X")
        val result = rankRadar(listOf(familiar, similar, other), mapOf(2L to listOf(p("TV Avisen")), 3L to listOf(p("Fodbold"))),
            now, setOf(1L), listOf(1L), automatic)
        assertEquals(2L, result.first().channel.id)
        assertEquals(RadarReason.SIMILAR, result.first().reason)
    }

    @Test fun oneProgrammePerChannelPeriodAndDuplicateBroadcastsRemoved() {
        val a = ch(1, "DR1 SD", country = "DK")
        val duplicate = ch(2, "DR1 HD", country = "DK")
        val upcoming = p("Dokumentar", 40, 100)
        val rows = rankRadar(listOf(a, duplicate), mapOf(1L to listOf(p("TV Avisen"), upcoming), 2L to listOf(p("TV Avisen"))),
            now, setOf(1L), emptyList(), automatic)
        assertEquals(listOf("TV Avisen", "Dokumentar"), rows.map { it.programme.title })
        assertEquals(listOf(1L, 1L), rows.map { it.channel.id })
        assertTrue(rows[1].programme.start > now)
    }

    @Test fun expiredRestrictedFakeAndHiddenProgrammesAreExcluded() {
        val a = ch(1, "DR1")
        val hidden = ch(2, "Hidden").let { it.copy(channel = it.channel.copy(hidden = true)) }
        val locked = ch(3, "Locked").let { it.copy(channel = it.channel.copy(parentalLock = true)) }
        val rows = rankRadar(listOf(a, hidden, locked), mapOf(
            1L to listOf(p("Expired", -40, -1, 0), p("Ends too soon", -10, 2, 0), p("Age 18", 0, 60, 18),
                p("Unknown rating"), p("Name as guide", rating = 0, name = true), p("For family", 20, 50, 0)),
            2L to listOf(p("Hidden", rating = 0)), 3L to listOf(p("Locked", rating = 0))),
            now, emptySet(), emptyList(), automatic.copy(protect = true, lockUnrated = true))
        assertEquals(listOf("For family"), rows.map { it.programme.title })
    }

    @Test fun hiddenRadarAndBackupPreferences() {
        assertFalse(RadarOptions.from(AppSettings(homeHidden = setOf("radar"))).enabled)
        val prefs = AppSettings(radarInterests = setOf("NEWS", "HISTORY"))
        assertEquals(prefs.radarInterests, BSettings.of(prefs).toAppSettings(null).radarInterests)
    }
}
