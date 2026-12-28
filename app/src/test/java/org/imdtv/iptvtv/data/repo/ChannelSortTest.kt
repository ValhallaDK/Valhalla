package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.SortBy
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelSortTest {
    @Test fun cachedCollationKeepsExistingAlphabeticalOrderAndTies() {
        val names = listOf("UK: Zulu", "UK: Ålborg", "UK: Alpha", "UK: alpha", "UK: Alpha", "UK: Øst", "UK: Æble")
        val channels = names.mapIndexed { i, name ->
            ChannelEntity(id = i.toLong(), providerId = 1, categoryId = null, remoteId = "$i",
                name = name, logo = null, number = i, tvgId = null, streamUrl = "http://example.test/$i")
        }
        val strip = listOf("UK:")
        assertEquals(channels.sortedWith(ChannelSort.byName(strip)), ChannelSort.sorted(channels, SortBy.AZ, strip))
    }
}
