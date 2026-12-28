package org.imdtv.iptvtv.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {
    @Test fun defaultHasOnlyThreeLightweightWidgets() =
        assertEquals(listOf("sport", "sport_soon", "soon"), homeRowOrder(emptyList()))

    @Test fun savedOrderDropsRetiredHomeRowsAndKeepsUnknownOut() =
        assertEquals(listOf("soon", "sport", "sport_soon"), homeRowOrder(listOf("recent", "radar", "movies", "soon", "multiview", "favourites", "tonight", "upcoming", "series")))

    @Test fun newSportsRowsStayNextToSportsInExistingOrder() =
        assertEquals(listOf("soon", "sport", "sport_soon"), homeRowOrder(listOf("favourites", "soon", "sport", "recent")))

    @Test fun moveSwapsWithTheRowAtThatPosition() {
        assertEquals(listOf("soon", "sport_soon", "sport"), moveHomeRow(emptyList(), "soon", 0))
        assertEquals(homeRowOrder(emptyList()), moveHomeRow(emptyList(), "sport", 10))
    }
}
