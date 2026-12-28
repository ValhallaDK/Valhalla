package org.imdtv.iptvtv.data.addons

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DanishMetadataRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun cacheReusedAcrossRepositoryInstancesAndBounded() = runTest {
        val dir = folder.newFolder()
        var calls = 0
        fun repo() = DanishMetadataRepository(dir,
            fetchTitle = { _, _, _, _ -> calls++; DanishVodMetadata("Dansk", "Drama") },
            fetchEpisode = { _, _, _, _, _ -> calls++; "Dansk afsnit" },
            maxEntries = 2, maxBytes = 10_000)
        assertEquals("Dansk", repo().title("key", false, "Example (2020)", null, 0)?.overview)
        assertEquals("Dansk", repo().title("key", false, "Example", 2020, 0)?.overview)
        assertEquals(1, calls)
        assertEquals("Dansk afsnit", repo().episode("key", 22, 1, 1, "en", 0))
        assertEquals("Dansk afsnit", repo().episode("key", 22, 1, 1, "en", 0))
        assertEquals(2, calls)
        repo().title("key", true, "Other", 2020, 0)
        assertEquals(2, dir.listFiles()?.count { it.name.endsWith(".json") })
    }

    @Test fun failedRequestIsNotCached() = runTest {
        val dir = folder.newFolder()
        var now = 100_000L
        var calls = 0
        val repo = DanishMetadataRepository(dir,
            fetchTitle = { _, _, _, _ -> if (++calls == 1) throw java.io.IOException("offline") else DanishVodMetadata("Dansk", null) },
            fetchEpisode = { _, _, _, _, _ -> null },
            now = { now })
        assertNull(repo.title("key", false, "Example", 2020, 0))
        assertEquals(0, dir.listFiles()?.size)
        now += 5_000
        assertEquals("Dansk", repo.title("key", false, "Example", 2020, 0)?.overview)
        assertEquals(2, calls)
    }

    @Test fun rapidFocusChangeCancelsBeforeNetworkLookup() = runTest {
        var calls = 0
        val repo = DanishMetadataRepository(folder.newFolder(),
            fetchTitle = { _, _, _, _ -> calls++; DanishVodMetadata("Dansk", null) },
            fetchEpisode = { _, _, _, _, _ -> null })
        val pending = async { repo.title("key", false, "Example", 2020, 60_000L) }
        pending.cancelAndJoin()
        assertEquals(0, calls)
    }
}
