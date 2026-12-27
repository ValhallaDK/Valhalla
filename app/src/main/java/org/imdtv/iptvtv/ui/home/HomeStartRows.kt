package org.imdtv.iptvtv.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.repo.HomeTvSchedule
import org.imdtv.iptvtv.data.repo.HOME_SOON_WINDOW
import org.imdtv.iptvtv.data.repo.homeEveningWindow
import org.imdtv.iptvtv.data.repo.homeTvStarts
import org.imdtv.iptvtv.data.repo.RadarOptions
import org.imdtv.iptvtv.data.search.GuideHit
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.homeRowOrder
import org.imdtv.iptvtv.data.sports.Game
import org.imdtv.iptvtv.data.sports.homeUpcomingGames
import org.imdtv.iptvtv.ui.sports.SportsViewModel

internal data class HomeTvStartRow(val key: String, val title: Int, val picks: List<GuideHit>)

internal fun homeTvStartRows(feed: HomeTvSchedule, settings: AppSettings, now: Long): List<HomeTvStartRow> {
    val hide = settings.homeHidden
    val permitted: (org.imdtv.iptvtv.data.repo.GuideProgramme) -> Boolean = RadarOptions.from(settings)::permits
    val (eveningFrom, eveningUntil) = homeEveningWindow(now)
    return listOfNotNull(
        if ("soon" in hide) null else HomeTvStartRow("soon", R.string.home_row_soon_danish,
            homeTvStarts(feed.danish, feed.near, now + 1, now + HOME_SOON_WINDOW, feed.sportIds, excludeSport = "sport_soon" !in hide, permits = permitted)),
        if ("sport_soon" in hide) null else HomeTvStartRow("sport_soon", R.string.home_row_sport_soon,
            homeTvStarts(feed.sports, feed.near, now + 1, now + HOME_SOON_WINDOW, feed.sportIds, onlySport = true, permits = permitted)),
        if ("tonight" in hide) null else HomeTvStartRow("tonight", R.string.home_row_tonight_danish,
            homeTvStarts(feed.danish, feed.evening, maxOf(eveningFrom, now + HOME_SOON_WINDOW), eveningUntil, feed.sportIds, permits = permitted)),
    ).filter { it.picks.isNotEmpty() }.sortedBy { homeRowOrder(settings.homeOrder).indexOf(it.key) }
}

/** Shared by the regular Home and Celestial Q's own Home. */
@Composable
internal fun followedUpcomingGames(sports: SportsViewModel, settings: AppSettings, now: Long): List<Game> {
    val enabled = "upcoming" !in settings.homeHidden && settings.sportsTab && settings.sportsLeagues.isNotEmpty()
    val followed = settings.sportsLeagues
    val feed by produceState(emptyList<Game>(), enabled, followed) {
        value = emptyList()
        if (enabled) sports.pollHomeUpcoming(followed) { value = it }
    }
    return remember(enabled, followed, feed, now) {
        if (enabled) homeUpcomingGames(feed, followed, now) else emptyList()
    }
}
