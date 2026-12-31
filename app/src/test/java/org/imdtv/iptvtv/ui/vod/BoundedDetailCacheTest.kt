package org.imdtv.iptvtv.ui.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BoundedDetailCacheTest {
    @Test fun playingSeriesSurvivesNavigationAndNewDetailsStayBounded() {
        var cache: Map<Int, String> = mapOf(0 to "playing")
        repeat(100) { i -> cache = boundedDetailCache(cache, i + 1, "detail", 24, setOf(0)) }
        assertEquals(24, cache.size)
        assertEquals("playing", cache[0])
        assertEquals("detail", cache[100])
        assertFalse(cache.containsKey(1))
    }
}
