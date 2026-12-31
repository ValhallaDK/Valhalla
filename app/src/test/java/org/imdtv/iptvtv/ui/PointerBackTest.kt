package org.imdtv.iptvtv.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerBackTest {
    @Test fun showOnMenusAndNestedPagesButNotRootTabsOrVideo() {
        assertTrue(pointerBackVisible(Screen.Settings(), 2, false))
        assertTrue(pointerBackVisible(Screen.Setup(), 1, false))
        assertTrue(pointerBackVisible(Screen.Search, 2, false))
        assertTrue(pointerBackVisible(Screen.Vod, 1, true))
        assertFalse(pointerBackVisible(Screen.Vod, 1, false))
        assertFalse(pointerBackVisible(Screen.Home, 1, false))
        assertFalse(pointerBackVisible(Screen.Live, 1, false))
        assertFalse(pointerBackVisible(Screen.Player("test", true), 2, false))
        assertFalse(pointerBackVisible(Screen.Loading, 1, false))
    }
}
