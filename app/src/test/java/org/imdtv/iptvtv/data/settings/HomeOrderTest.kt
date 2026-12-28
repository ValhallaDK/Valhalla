package org.imdtv.iptvtv.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {
    @Test fun defaultPutsRadarThenSportAndFavouritesFirst() =
        assertEquals(listOf("radar", "sport", "sport_soon", "upcoming", "soon", "favourites", "tonight", "movies", "series"), homeRowOrder(emptyList()))

    @Test fun savedOrderDropsRetiredHomeRowsAndKeepsUnknownOut() =
        assertEquals(listOf("movies", "radar", "sport", "sport_soon", "upcoming", "soon", "favourites", "tonight", "series"), homeRowOrder(listOf("recent", "gone", "multiview", "movies")))

    @Test fun newSportsRowsStayNextToSportsInExistingOrder() =
        assertEquals(listOf("favourites", "sport", "sport_soon", "upcoming", "radar", "soon", "tonight", "movies", "series"), homeRowOrder(listOf("favourites", "sport", "recent")))

    @Test fun moveSwapsWithTheRowAtThatPosition() {
        assertEquals(listOf("movies", "sport", "sport_soon", "upcoming", "soon", "favourites", "tonight", "radar", "series"), moveHomeRow(emptyList(), "movies", 0))
        assertEquals(homeRowOrder(emptyList()), moveHomeRow(emptyList(), "sport", 10))
    }
}
