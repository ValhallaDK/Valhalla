package org.imdtv.iptvtv.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {
    @Test fun defaultPutsRadarThenSportAndFavouritesFirst() =
        assertEquals(listOf("radar", "sport", "sport_soon", "upcoming", "soon", "favourites", "tonight", "recent", "movies", "series"), homeRowOrder(emptyList()))

    @Test fun savedOrderKeepsUnknownOutAndNewRowsAtTheEnd() =
        assertEquals(listOf("recent", "movies", "radar", "sport", "sport_soon", "upcoming", "soon", "favourites", "tonight", "series"), homeRowOrder(listOf("recent", "gone", "movies")))

    @Test fun newSportsRowsStayNextToSportsInExistingOrder() =
        assertEquals(listOf("favourites", "sport", "sport_soon", "upcoming", "recent", "radar", "soon", "tonight", "movies", "series"), homeRowOrder(listOf("favourites", "sport", "recent")))

    @Test fun moveSwapsWithTheRowAtThatPosition() {
        assertEquals(listOf("recent", "sport", "sport_soon", "upcoming", "soon", "favourites", "tonight", "radar", "movies", "series"), moveHomeRow(emptyList(), "recent", 0))
        assertEquals(homeRowOrder(emptyList()), moveHomeRow(emptyList(), "sport", 10))
    }
}
