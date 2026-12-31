package org.imdtv.iptvtv.ui.sports

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class SportsMenuPositionTest {
    private val window = IntSize(960, 540)
    private val menu = IntSize(280, 300)
    @Test fun staysBelowTheSportsButton() =
        assertEquals(IntOffset(24, 104), sportsMenuPosition(IntRect(24, 62, 180, 100), window, LayoutDirection.Ltr, menu, 4))
    @Test fun opensAboveWhenNearTheBottom() =
        assertEquals(IntOffset(24, 146), sportsMenuPosition(IntRect(24, 450, 180, 488), window, LayoutDirection.Ltr, menu, 4))
    @Test fun clampsToRightEdge() =
        assertEquals(IntOffset(680, 104), sportsMenuPosition(IntRect(820, 62, 950, 100), window, LayoutDirection.Ltr, menu, 4))
    @Test fun alignsToRightInRtl() =
        assertEquals(IntOffset(120, 104), sportsMenuPosition(IntRect(250, 62, 400, 100), window, LayoutDirection.Rtl, menu, 4))
    @Test fun oversizedMenuStaysWithinOrigin() =
        assertEquals(IntOffset.Zero, sportsMenuPosition(IntRect(24, 62, 180, 100), IntSize(200, 200), LayoutDirection.Ltr, menu, 4))
}
