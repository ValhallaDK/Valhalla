package org.imdtv.iptvtv.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.repo.HomeTvSchedule
import org.imdtv.iptvtv.data.repo.HOME_SOON_WINDOW
import org.imdtv.iptvtv.data.repo.HOME_SPORT_COUNTRIES
import org.imdtv.iptvtv.data.repo.homeTvStarts
import org.imdtv.iptvtv.data.repo.homeLiveSport
import org.imdtv.iptvtv.data.repo.isPreferredHomeSportProgramme
import org.imdtv.iptvtv.data.repo.isPreferredHomeLeague
import org.imdtv.iptvtv.data.repo.RadarOptions
import org.imdtv.iptvtv.data.search.GuideHit
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.homeRowOrder
import org.imdtv.iptvtv.data.sports.Game
import org.imdtv.iptvtv.data.sports.GameState
import org.imdtv.iptvtv.ui.sports.SportsViewModel

internal data class HomeTvStartRow(val key: String, val title: Int, val picks: List<GuideHit>, val live: Boolean = false)

internal fun homeTvStartRows(feed: HomeTvSchedule, settings: AppSettings, now: Long, games: List<Game> = emptyList()): List<HomeTvStartRow> {
    val hide = settings.homeHidden
    val permitted: (org.imdtv.iptvtv.data.repo.GuideProgramme) -> Boolean = RadarOptions.from(settings)::permits
    val sportChannels = feed.sports.filter { feed.sportCountryById[it.id] in HOME_SPORT_COUNTRIES }
    val danishSportIds = feed.sportCountryById.filterValues { it == "DK" }.keys
    val relevant = games.filter { isPreferredHomeLeague(it.league) }
    val playing = relevant.filter { it.state == GameState.IN && it.start <= now && now - it.start < 4 * 3_600_000L }
    val preferred: (org.imdtv.iptvtv.data.repo.GuideProgramme) -> Boolean = { permitted(it) && isPreferredHomeSportProgramme(it, relevant) }
    return listOfNotNull(
        if ("sport" in hide) null else HomeTvStartRow("sport", R.string.home_row_sport_live,
            homeLiveSport(sportChannels, feed.near, now, feed.sportIds, playing, preferChannelIds = danishSportIds, permits = preferred), live = true),
        if ("soon" in hide) null else HomeTvStartRow("soon", R.string.home_row_soon_danish,
            homeTvStarts(feed.danish, feed.near, now + 1, now + HOME_SOON_WINDOW, feed.sportIds, excludeSport = "sport_soon" !in hide, permits = permitted)),
        if ("sport_soon" in hide) null else HomeTvStartRow("sport_soon", R.string.home_row_sport_soon,
            homeTvStarts(sportChannels, feed.near, now + 1, now + HOME_SOON_WINDOW, feed.sportIds, preferChannelIds = danishSportIds, permits = preferred)),
    ).filter { it.picks.isNotEmpty() }.sortedBy { homeRowOrder(settings.homeOrder).indexOf(it.key) }
}

/** Shared, local EPG widgets. Cached scores can identify terse event titles; no extra sports-network requests. */
@Composable
internal fun homeTvWidgets(feed: HomeTvSchedule, settings: AppSettings, sports: SportsViewModel, now: Long): List<HomeTvStartRow> {
    val useScores = ("sport" !in settings.homeHidden || "sport_soon" !in settings.homeHidden) && settings.sportsTab
    val games by produceState(emptyList<Game>(), useScores, now / 300_000L) {
        if (!useScores) value = emptyList() else try {
            value = withContext(Dispatchers.IO) { sports.savedHomeSportGames(now) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
          catch (e: Exception) { android.util.Log.w("ValhallaHome", "Saved match scores unavailable", e) }
    }
    // Filtering many EPG titles/descriptions (including regex and team matching) must not run
    // inside composition. Retain the last small result during a same-playlist refresh.
    val owner = feed.danish.firstOrNull()?.providerId ?: feed.sports.firstOrNull()?.providerId
    val result by produceState<Pair<Long?, List<HomeTvStartRow>>>(null to emptyList(), feed, settings, now, games) {
        if (!feed.ready) value = null to emptyList()
        else value = withContext(Dispatchers.Default) {
            owner to homeTvStartRows(feed, settings, now, if (useScores) games else emptyList())
        }
    }
    // Never show cached rows from a different playlist or newly disabled/locked rows, even briefly.
    val permitted = remember(settings) { RadarOptions.from(settings) }
    return remember(result, owner, feed.ready, settings.homeHidden, permitted) {
        if (!feed.ready || result.first != owner) emptyList()
        else result.second.filterNot { it.key in settings.homeHidden }.mapNotNull { row ->
            row.copy(picks = row.picks.filter { permitted.permits(it.p) }).takeIf { it.picks.isNotEmpty() }
        }
    }
}
