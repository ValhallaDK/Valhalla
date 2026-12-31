package org.imdtv.iptvtv.data.epg

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.ProgrammeEntity
import org.imdtv.iptvtv.data.db.inMemoryDb
import org.imdtv.iptvtv.data.db.insertTestProvider
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class EpgImporterTest {
    private val server = MockWebServer()
    private lateinit var db: AppDatabase
    private val now = Instant.parse("2026-11-08T18:15:00Z").toEpochMilli()

    @Before fun setUp() { server.start(); db = inMemoryDb() }
    @Test fun slowPanelDoesNotBlockAnotherGuideOnTheGuideThread() = kotlinx.coroutines.runBlocking {
        val panel = source("/xmltv.php")
        val dk = source("/dk.xml.gz")
        val release = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                if (request.path == "/xmltv.php") {
                    started.countDown()
                    release.await(15, java.util.concurrent.TimeUnit.SECONDS)
                }
                return MockResponse().setBody(generated(2, now))
            }
        }
        val loader = importer()
        val slow = async(kotlinx.coroutines.Dispatchers.IO) { loader.import(panel, 7, 1) }
        try {
            org.junit.Assert.assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val count = kotlinx.coroutines.withTimeout(8000) { loader.import(dk, 7, 1) }
            assertEquals(2, count)
            org.junit.Assert.assertFalse(slow.isCompleted)
        } finally { release.countDown() }
        assertEquals(2, slow.await())
    }

    @After fun tearDown() { db.close(); server.shutdown() }

    private suspend fun source(path: String): EpgSourceEntity {
        val p = db.insertTestProvider()
        val id = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = server.url(path).toString(), priority = 0))
        return db.epgDao().source(id)!!
    }

    private fun importer(sink: ((List<ProgrammeEntity>) -> Unit)? = null) =
        EpgImporter(db, OkHttpClient(), XmltvParser(), now = { now }, programmeSink = sink)

    private fun fixture() = javaClass.getResource("/xmltv/guide.xml")!!.readBytes()

    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { GZIPOutputStream(it).use { g -> g.write(bytes) } }.toByteArray()

    private val fmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

    private fun generated(count: Int, startMs: Long, stepMs: Long = 60_000): String = buildString {
        append("<tv><channel id=\"c\"><display-name>C</display-name></channel>")
        for (i in 0 until count) {
            val s = startMs + i * stepMs
            append("<programme start=\"${fmt.format(Instant.ofEpochMilli(s))} +0000\" stop=\"${fmt.format(Instant.ofEpochMilli(s + stepMs))} +0000\" channel=\"c\"><title>P$i</title></programme>")
        }
        append("</tv>")
    }

    @Test
    fun importsPlainFixture() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        val n = importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(3, n)
        val rows = db.programmeDao().window(listOf(ProgrammeEntity.key(src.id, "bbc1.uk")), 0, Long.MAX_VALUE)
        assertEquals(listOf("News at Six", "Regional News"), rows.map { it.title })
        val names = db.epgDao().channels(src.id).filter { it.xmltvId == "bbc1.uk" }
        assertEquals(setOf("BBC One", "BBC One HD"), names.map { it.displayName }.toSet())
        assertEquals("bbc one hd", names.single { it.displayName == "BBC One HD" }.normalisedName)
    }

    @Test fun setupPrefetchIsConsumedOnceAndFilteredOnImport() = runTest {
        val src = source("/xmltv.php")
        val xml = "<tv><channel id='a'/><channel id='b'/>" + prog("a", 0) + prog("b", 0) + "</tv>"
        server.enqueue(MockResponse().setBody(xml))
        server.enqueue(MockResponse().setResponseCode(400))
        val loader = importer()
        loader.prefetch(src, backgroundScope)
        assertEquals(1, loader.import(src, 7, 1, wantedForRun = { setOf("b") }))
        assertEquals(1, server.requestCount)
        assertEquals(1, db.programmeDao().count())
    }

    @Test fun lateChannelsRestartFromDiskWithoutPublishingPartialBatches() = runTest {
        val src = source("/xmltv.php")
        val xml = "<tv><channel id='a'/>" + prog("a", 0) + "<channel id='b'/>" + prog("b", 0) + prog("c", 0) + "</tv>"
        server.enqueue(MockResponse().setBody(xml))
        val count = importer().import(src, 7, 1, batchSize = 1, wantedForRun = { rows -> rows.map { it.first }.toSet() })
        assertEquals(3, count)
        assertEquals(3, db.programmeDao().count())
        assertEquals(1, server.requestCount)
    }

    private fun prog(ch: String, i: Int): String {
        val s = now + i * 60_000L
        return "<programme start=\"${fmt.format(Instant.ofEpochMilli(s))} +0000\" stop=\"${fmt.format(Instant.ofEpochMilli(s + 60_000))} +0000\" channel=\"$ch\"><title>$ch$i</title></programme>"
    }

    private suspend fun importWanted(xml: String, wanted: Set<String>): Set<String> {
        server.enqueue(MockResponse().setBody(xml))
        val src = source("/guide.xml")
        EpgImporter(db, OkHttpClient(), XmltvParser(), now = { now }, wanted = { { _ -> wanted } }).import(src, daysToKeep = 7, pastDays = 1)
        return listOf("a", "b", "c").filterTo(HashSet()) { db.programmeDao().window(listOf(ProgrammeEntity.key(src.id, it)), 0, Long.MAX_VALUE).isNotEmpty() }
    }

    @Test
    fun channelsFirstGuideStoresOnlyWantedChannels() = runTest {
        val xml = "<tv>" + listOf("a", "b", "c").joinToString("") { "<channel id=\"$it\"><display-name>$it</display-name></channel>" } +
            listOf("a", "b", "c").joinToString("") { prog(it, 0) } + "</tv>"
        assertEquals(setOf("a", "c"), importWanted(xml, setOf("a", "c")))
    }

    @Test
    fun interleavedGuideKeepsOnlySelectedChannels() = runTest { // 1.3: EPGenius-style guides lost all but the first channel
        val xml = "<tv>" + listOf("a", "b", "c").joinToString("") { "<channel id=\"$it\"><display-name>$it</display-name></channel>" + prog(it, 0) } + "</tv>"
        assertEquals(setOf("b"), importWanted(xml, setOf("b")))
    }

    @Test
    fun xtreamInterleavedGuideStoresOnlyWantedIncludingUndeclaredId() = runTest {
        val xml = "<tv>" + listOf("a", "b", "c").joinToString("") {
            "<channel id=\"$it\"><display-name>$it</display-name></channel>" + prog(it, 0)
        } + prog("unlisted", 0) + "</tv>"
        server.enqueue(MockResponse().setBody(xml))
        val src = source("/xmltv.php")
        val bytes = mutableListOf<Long>()
        val importer = EpgImporter(db, OkHttpClient(), XmltvParser(), now = { now }, wanted = { { rows ->
            assertEquals(setOf("a", "b", "c", "unlisted"), rows.map { it.first }.toSet())
            setOf("b", "unlisted")
        } })
        assertEquals(2, importer.import(src, 7, 1, onDownloading = { bytes += it }))
        assertEquals(2, db.programmeDao().count())
        assertEquals(listOf("b0"), db.programmeDao().window(listOf(ProgrammeEntity.key(src.id, "b")), 0, Long.MAX_VALUE).map { it.title })
        assertEquals(listOf("unlisted0"), db.programmeDao().window(listOf(ProgrammeEntity.key(src.id, "unlisted")), 0, Long.MAX_VALUE).map { it.title })
        assertEquals(xml.toByteArray().size.toLong(), bytes.last())
    }

    @Test
    fun asksForAFreshGuideWithThePlaylistsUserAgent() = runTest { // #76
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        val p = db.providerDao().get(src.providerId)!!
        db.providerDao().update(p.copy(url = server.url("/").toString(), userAgent = "Agent/1"))
        importer().import(src, daysToKeep = 7, pastDays = 1)
        val r = server.takeRequest()
        assertEquals("Agent/1", r.getHeader("User-Agent"))
        assertEquals("no-cache", r.getHeader("Cache-Control"))
    }

    @Test
    fun gzipDetected() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(gzip(fixture()))))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(3, db.programmeDao().count())
    }

    @Test
    fun batchesInserts() = runTest {
        server.enqueue(MockResponse().setBody(generated(4500, now)))
        val src = source("/big.xml")
        val batches = mutableListOf<Int>()
        val dao = db.programmeDao()
        importer { batch -> batches += batch.size; dao.insertAllBlocking(batch) }.import(src, daysToKeep = 7, pastDays = 1, batchSize = 2000)
        assertEquals(4500, dao.count())
        assertEquals(listOf(2000, 2000, 500), batches)
    }

    @Test
    fun retentionWindow() = runTest {
        val day = 86_400_000L
        val old = generated(2, now - 10 * day).removeSuffix("</tv>").removePrefix("<tv>")
        val current = generated(2, now).removeSuffix("</tv>").removePrefix("<tv>").substringAfter("</channel>")
        val farFuture = generated(2, now + 9 * day).removeSuffix("</tv>").removePrefix("<tv>").substringAfter("</channel>")
        server.enqueue(MockResponse().setBody("<tv>$old$current$farFuture</tv>"))
        val src = source("/g.xml")
        val n = importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(2, n)
        assertEquals(2, db.programmeDao().count())
    }

    @Test
    fun replacesPreviousImport() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(3, db.programmeDao().count())
        assertEquals(3, db.epgDao().channels(src.id).size)
        assertEquals(now, db.epgDao().source(src.id)!!.lastFetched)
    }

    @Test
    fun channelWithoutDisplayNameKeepsItsId() = runTest {
        server.enqueue(MockResponse().setBody("<tv><channel id=\"bare.id\"/><channel id=\"empty.id\"><display-name> </display-name></channel></tv>"))
        val src = source("/g.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(setOf("bare.id", "empty.id"), db.epgDao().channels(src.id).map { it.xmltvId }.toSet())
    }

    @Test
    fun failedDownloadKeepsPreviousData() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody("<tv><programme start=\"20261108180000\" stop=\"20261108183000\" channel=\"x\"><title>T</title>"))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        runCatching { importer().import(src, daysToKeep = 7, pastDays = 1) }
        assertEquals(3, db.programmeDao().count())
    }

    @Test
    fun emptyGuideCannotEraseUpcomingProgrammes() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody("<tv></tv>"))
        val src = source("/guide.xml")
        importer().import(src, 7, 1)
        val before = db.epgDao().source(src.id)
        val result = runCatching { importer().import(src, 7, 1) }
        org.junit.Assert.assertTrue(result.isFailure)
        assertEquals(before, db.epgDao().source(src.id))
        assertEquals(3, db.programmeDao().count())
    }

    @Test
    fun transientGatewayErrorIsRetried() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        assertEquals(3, importer().import(src, 7, 1))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun guideKeepsTheOldImportUntilTheNewOneIsComplete() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        fun shown() = db.openHelper.readableDatabase.query(
            "SELECT count(*) FROM programme p WHERE gen = (SELECT gen FROM epg_source WHERE id = p.sourceId)",
        ).use { it.moveToFirst(); it.getInt(0) }
        val seenDuringImport = mutableListOf<Int>()
        importer { batch -> db.programmeDao().insertAllBlocking(batch); seenDuringImport += shown() }
            .import(src, daysToKeep = 7, pastDays = 1, batchSize = 1)
        assertEquals(listOf(3, 3, 3), seenDuringImport) // the old 3 throughout, never a mix
        assertEquals(3, shown())
        assertEquals(3, db.programmeDao().count()) // the old generation is gone afterwards
    }

    @Test
    fun logUrlDropsCredentials() {
        assertEquals("http://h:8080/xmltv.php", EpgImporter.logUrl("http://h:8080/xmltv.php?username=alice&password=s3cret"))
        assertEquals("http://e/guide.xml.gz", EpgImporter.logUrl("http://e/guide.xml.gz"))
    }

    /** 26 Nov: "Unable to resolve host epgshare01.online" now and then, while it resolved fine a moment later: one DNS miss is retried. */
    @Test
    fun dnsMissIsRetried() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        var misses = 1
        val flakyDns = object : okhttp3.Dns {
            override fun lookup(hostname: String) = if (misses-- > 0) throw java.net.UnknownHostException(hostname) else okhttp3.Dns.SYSTEM.lookup(hostname)
        }
        val n = EpgImporter(db, OkHttpClient.Builder().dns(flakyDns).build(), XmltvParser(), now = { now }).import(src, daysToKeep = 7, pastDays = 1)
        org.junit.Assert.assertTrue(n > 0)
    }

    @Test
    fun keepsACatchUpChannelsArchive() = runTest { // #75
        server.enqueue(MockResponse().setBody(generated(2, now - 3 * 86_400_000L)))
        server.enqueue(MockResponse().setBody(generated(2, now - 3 * 86_400_000L)))
        val src = source("/g.xml")
        db.channelDao().upsert(listOf(org.imdtv.iptvtv.data.db.ChannelEntity(providerId = src.providerId, categoryId = null, remoteId = "c", name = "C", logo = null,
            number = null, tvgId = null, streamUrl = "http://s/c", archiveDays = 5)))
        val ch = db.channelDao().byProvider(src.providerId).single()
        db.epgDao().upsertLinks(listOf(org.imdtv.iptvtv.data.db.EpgLinkEntity(ch.id, src.id, "c", false)))
        assertEquals(0, importer().import(src, daysToKeep = 7, pastDays = 1))
        assertEquals(2, importer().import(src, daysToKeep = 7, pastDays = 1, catchUp = true))
    }

    @Test
    fun aChannelsGenreComesFromItsProgrammes() = runTest {
        server.enqueue(MockResponse().setBody(generated(10, now).replace("</title>", "</title><category lang=\"en\">Sports</category><category>Football</category>")))
        val s = source("/g.xml"); importer().import(s, 2, 0)
        assertEquals(listOf("SPORTS"), db.epgDao().channels(s.id).map { it.genre })
    }
}
