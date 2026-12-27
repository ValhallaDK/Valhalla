package org.imdtv.iptvtv.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {
    @Test fun defaultPutsRadarThenSportAndFavouritesFirst() =
        assertEquals(listOf("radar", "sport", "upcoming", "favourites", "soon", "tonight", "recent", "movies", "series"), homeRowOrder(emptyList()))

    @Test fun savedOrderKeepsUnknownOutAndNewRowsAtTheEnd() =
        assertEquals(listOf("recent", "movies", "radar", "sport", "upcoming", "favourites", "soon", "tonight", "series"), homeRowOrder(listOf("recent", "gone", "movies")))

    @Test fun moveSwapsWithTheRowAtThatPosition() {
        assertEquals(listOf("recent", "sport", "upcoming", "favourites", "soon", "tonight", "radar", "movies", "series"), moveHomeRow(emptyList(), "recent", 0))
        assertEquals(homeRowOrder(emptyList()), moveHomeRow(emptyList(), "sport", 9))
    }
}
