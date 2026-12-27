package org.imdtv.iptvtv.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {
    @Test fun defaultPutsRadarThenSportAndFavouritesFirst() =
        assertEquals(listOf("radar", "sport", "upcoming", "sport_soon", "soon", "favourites", "tonight", "recent", "movies", "series"), homeRowOrder(emptyList()))

    @Test fun savedOrderKeepsUnknownOutAndNewRowsAtTheEnd() =
        assertEquals(listOf("recent", "movies", "radar", "sport", "upcoming", "sport_soon", "soon", "favourites", "tonight", "series"), homeRowOrder(listOf("recent", "gone", "movies")))

    @Test fun newSportsRowsStayNextToSportsInExistingOrder() =
        assertEquals(listOf("favourites", "sport", "upcoming", "sport_soon", "recent", "radar", "soon", "tonight", "movies", "series"), homeRowOrder(listOf("favourites", "sport", "recent")))

    @Test fun moveSwapsWithTheRowAtThatPosition() {
        assertEquals(listOf("recent", "sport", "upcoming", "sport_soon", "soon", "favourites", "tonight", "radar", "movies", "series"), moveHomeRow(emptyList(), "recent", 0))
        assertEquals(homeRowOrder(emptyList()), moveHomeRow(emptyList(), "sport", 10))
    }
}
