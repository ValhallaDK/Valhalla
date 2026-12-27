package org.imdtv.iptvtv.data.db

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.imdtv.iptvtv.data.model.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadarDaoTest {
    private lateinit var db: AppDatabase
    @Before fun setup() { db = inMemoryDb() }
    @After fun close() { db.close() }

    @Test fun candidatesAreBoundedVisibleUnlockedAndLinked() = runTest {
        val p = db.insertTestProvider()
        db.categoryDao().upsert(listOf(
            CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "dk", name = "Dansk", country = "DK"),
            CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "hide", name = "Hidden", hidden = true),
            CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "lock", name = "Locked", parentalLock = true),
            CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "world", name = "World"),
        ))
        val cats = db.categoryDao().byRemoteIds(p, Kind.LIVE).associateBy { it.remoteId }
        fun channel(name: String, cat: String, hidden: Boolean = false, locked: Boolean = false) =
            ChannelEntity(providerId = p, categoryId = cats.getValue(cat).id, remoteId = name, name = name, logo = null,
                number = null, tvgId = name, streamUrl = "https://example.test/$name", hidden = hidden, parentalLock = locked)
        db.channelDao().upsert(listOf(channel("DR1", "dk"), channel("World", "world"), channel("Missing", "dk"), channel("Hidden category", "hide"),
            channel("Locked category", "lock"), channel("Hidden channel", "dk", hidden = true), channel("Locked channel", "dk", locked = true), channel("No guide", "dk")))
        val source = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "https://example.test/guide", priority = 0))
        val channels = db.channelDao().byProvider(p)
        db.epgDao().upsertLinks(channels.filter { it.name != "Missing" }.map {
            if (it.name == "No guide") EpgLinkEntity.noGuide(it.id) else EpgLinkEntity(it.id, source, it.name, false)
        })
        assertEquals(listOf("DR1", "World"), db.channelDao().radarChannels(p, emptyList(), 10).map { it.channel.name })
        assertEquals(listOf("DR1", "World"), db.channelDao().observeHomeScheduleRows(p).first().map { it.name })
        assertEquals(listOf("DR1"), db.channelDao().radarChannels(p, emptyList(), 1).map { it.channel.name })
        val world = channels.first { it.name == "World" }
        db.recentDao().record(p, world.id, 100L)
        assertEquals(listOf("World"), db.channelDao().radarChannels(p, emptyList(), 1).map { it.channel.name })
    }
}
