package org.imdtv.iptvtv.ui.live

import org.junit.Assert.*
import org.junit.Test

class GuideViewportTest {
    @Test fun largeCategoriesOnlyRequestNearbyRows() {
        val channels = (0 until 20_278).toList()
        assertEquals((0 until 128).toList(), guideViewportChannels(channels, 0))
        val middle = guideViewportChannels(channels, 150)
        assertEquals(192, middle.size)
        assertTrue(150 * GUIDE_CHANNEL_PAGE in middle)
        val last = guideViewportChannels(channels, Int.MAX_VALUE)
        assertTrue(last.size <= 192)
        assertEquals(channels.last(), last.last())
    }

    @Test fun smallCategoriesAndNonGridConsumersKeepAllRows() {
        val channels = (0 until 24).toList()
        assertEquals(channels, guideViewportChannels(channels, 0))
        val specialised = (0 until 250).toList()
        assertEquals(specialised, guideViewportChannels(specialised, null))
    }
}
