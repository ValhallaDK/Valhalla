package org.imdtv.iptvtv.data.source

import kotlinx.coroutines.test.runTest
import org.imdtv.iptvtv.data.db.insertTestProvider
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.imdtv.iptvtv.data.model.Channel
import org.imdtv.iptvtv.data.model.StreamFormat

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // android.util.Log
class XtreamSourceTest {
    private val server = MockWebServer()
    private var authFixture = "auth_ok.json"
    private var authCode = 200
    private var vodResponse: String? = null

    private fun fixture(name: String) = javaClass.getResource("/xtream/$name")!!.readText()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.encodedPath != "/player_api.php") return MockResponse().setResponseCode(404)
                return when (url.queryParameter("action")) {
                    null -> MockResponse().setResponseCode(authCode).setBody(fixture(authFixture))
                    "get_live_categories" -> MockResponse().setBody(fixture("live_categories.json"))
                    "get_live_streams" -> MockResponse().setBody(when (url.queryParameter("category_id")) {
                        null -> fixture("live_streams.json")
                        "6" -> """[{"name":"Only per category","stream_id":601},{"name":"BBC One HD","stream_id":101,"category_id":"6"}]"""
                        else -> "[]"
                    })
                    "get_vod_streams" -> MockResponse().setBody(vodResponse ?: fixture("vod_streams.json"))
                    "get_series_info" -> MockResponse().setBody(fixture("series_info.json"))
                    else -> MockResponse().setBody("[]")
                }
            }
        }
        server.start()
    }

    @Test fun selectedCatalogueFiltersFullVodResponsesAndKeepsHiddenGroups() = runTest {
        val db = org.imdtv.iptvtv.data.db.inMemoryDb()
        try {
            val p = db.insertTestProvider()
            val sync = org.imdtv.iptvtv.data.repo.CatalogueSync(db)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val action = url.queryParameter("action") ?: return MockResponse().setBody(fixture(authFixture))
                    if (action.endsWith("_categories")) return MockResponse().setBody(
                        """[{"category_id":"1","category_name":"DK|Sport"},{"category_id":"2","category_name":"UK|Sport"}]""")
                    val field = if (action == "get_series") "series_id" else "stream_id"
                    return MockResponse().setBody("""[{"$field":11,"category_id":"1","name":"Chosen"},{"$field":22,"category_id":"2","name":"Hidden"}]""")
                }
            }
            assertTrue(sync.discoverSetupCategories(p, source()) { true })
            val draft = db.categoryDao().allKinds(p).map { it.copy(hidden = it.remoteId != "1") }
            org.imdtv.iptvtv.data.repo.CategoryRepository(db).saveSetup(p, draft, org.imdtv.iptvtv.data.db.SETUP_IMPORT)
            val stages = mutableListOf<org.imdtv.iptvtv.data.repo.SyncStage>()
            val first = sync.sync(p, source(), onStage = { stages += it })
            assertEquals(listOf(1, 1, 1), listOf(first.channels, first.movies, first.series))
            assertTrue(stages.filterIsInstance<org.imdtv.iptvtv.data.repo.SyncStage.Loading>().all { it.total == null || it.total == 1 })
            assertEquals("11", db.channelDao().byProvider(p).single().remoteId)
            assertEquals("11", db.movieDao().byProvider(p).single().remoteId)
            assertEquals("11", db.seriesDao().byProvider(p).single().remoteId)
            assertEquals(3, db.categoryDao().allKinds(p).count { it.remoteId == "2" && it.hidden })
            db.providerDao().setSetupPhase(p, org.imdtv.iptvtv.data.db.SETUP_CONFIGURED)
            db.categoryDao().setHiddenForKind(p, org.imdtv.iptvtv.data.model.Kind.MOVIE, true)
            val next = sync.sync(p, source())
            assertEquals(0, next.movies)
            assertEquals(1, db.movieDao().byProvider(p).size)
            val requests = List(server.requestCount) { server.takeRequest().requestUrl!! }
                .filter { it.queryParameter("action") in setOf("get_live_streams", "get_vod_streams", "get_series") }
            assertEquals(1, requests.count { it.queryParameter("action") == "get_vod_streams" })
            assertEquals(5, requests.size)
            assertTrue(requests.all {
                if (it.queryParameter("action") == "get_live_streams") it.queryParameter("category_id") == "1"
                else it.queryParameter("category_id") == null
            })
        } finally { db.close() }
    }

    @Test fun broadLiveSelectionStreamsOnceAndAsksOnlyForMissingGroups() = runTest {
        val requested = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.queryParameter("action") == null) return MockResponse().setBody(fixture(authFixture))
                val group = url.queryParameter("category_id")
                requested.add(group ?: "all")
                if (group != null) return MockResponse().setBody("""[{"stream_id":66}]""")
                return MockResponse().setBody((1..6).joinToString(prefix = "[", postfix = "]") {
                    """{"stream_id":$it,"category_id":$it}"""
                })
            }
        }
        val src = source()
        val selected = linkedSetOf("1","2","3","4","5")
        assertEquals(selected.toList(), src.selectedChannels(selected).map { it.remoteId })
        assertEquals(listOf("all"), requested.toList())
        requested.clear()
        val result = src.selectedChannels(selected + "7")
        assertEquals(selected.toList() + "66", result.map { it.remoteId })
        assertEquals("7", result.last().categoryRemoteId)
        assertEquals(listOf("all","7"), requested.toList())
    }

    @Test fun selectedLiveOverlapsTwoCallsAfterProbeAndKeepsOrder() = runTest {
        val both = java.util.concurrent.CountDownLatch(2)
        val overlapped = java.util.concurrent.atomic.AtomicBoolean()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.queryParameter("action") == null) return MockResponse().setBody(fixture(authFixture))
                val id = url.queryParameter("category_id") ?: return MockResponse().setResponseCode(400)
                if (id == "2" || id == "3") {
                    both.countDown()
                    if (both.await(4, java.util.concurrent.TimeUnit.SECONDS)) overlapped.set(true)
                }
                return MockResponse().setBody("""[{"stream_id":$id,"ignored":{"large":[1,2]},"name":"TV $id"}]""")
            }
        }
        val ids = linkedSetOf("1", "2", "3", "4")
        assertEquals(ids.toList(), source().selectedChannels(ids).map { it.remoteId })
        assertTrue(overlapped.get())
        assertEquals(5, server.requestCount)
    }

    @Test fun mixedPanelReusesFirstResponseWithoutFetchingHiddenGroups() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.requestUrl!!.queryParameter("action") == null) return MockResponse().setBody(fixture(authFixture))
                return MockResponse().setBody((1..4).joinToString(prefix = "[", postfix = "]") {
                    """{"stream_id":$it,"category_id":$it}"""
                })
            }
        }
        assertEquals(listOf("1", "3", "4"), source().selectedChannels(linkedSetOf("1","3","4")).map { it.remoteId })
        assertEquals(2, server.requestCount)
    }

    @Test fun refusedConcurrentRequestRetriesOnlyFailedGroupThenRunsAlone() = runTest {
        val retried = java.util.concurrent.atomic.AtomicBoolean()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.queryParameter("action") == null) return MockResponse().setBody(fixture(authFixture))
                val id = url.queryParameter("category_id") ?: return MockResponse().setResponseCode(400)
                if (id == "2" && !retried.getAndSet(true)) return MockResponse().setResponseCode(403)
                return MockResponse().setBody("""[{"stream_id":$id,"name":"TV $id"}]""")
            }
        }
        val ids = linkedSetOf("1","2","3","4")
        assertEquals(ids.toList(), source().selectedChannels(ids).map { it.remoteId })
        assertEquals(6, server.requestCount)
    }

    @Test fun fullLibrariesKeepEverySelectedTitleAndRecoverMissingCategories() = runTest {
        val src = source()
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val action = url.queryParameter("action") ?: return MockResponse().setBody(fixture(authFixture))
                val field = if (action == "get_series") "series_id" else "stream_id"
                val category = url.queryParameter("category_id")
                calls.add("$action/$category")
                if (category != null) return MockResponse().setBody("""[{"$field":999,"category_id":"$category"}]""")
                return MockResponse().setBody((1..752).joinToString(prefix = "[", postfix = "]") {
                    val group = if (it <= 750) 7 else 8
                    """{"$field":$it,"name":"Title $it","category_id":$group}"""
                })
            }
        }
        val visible = linkedSetOf("7", "9")
        val expected = (1..750).map { it.toString() } + "999"
        assertEquals(expected, src.selectedMovies(visible).map { it.remoteId })
        assertEquals(expected, src.selectedSeries(visible).map { it.remoteId })
        assertEquals(listOf("get_vod_streams/null","get_vod_streams/9","get_series/null","get_series/9"), calls.toList())
    }

    @Test fun selectedMoviesFallBackToChosenGroupsWhenBulkIsRejected() = runTest {
        val src = source()
        val requested = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.queryParameter("action") == null) return MockResponse().setBody(fixture(authFixture))
                val id = url.queryParameter("category_id") ?: return MockResponse().setResponseCode(400)
                requested.add(id)
                return MockResponse().setBody("""[{"stream_id":"$id","name":"Movie $id"}]""")
            }
        }
        assertTrue(src.selectedMovies(emptySet()).isEmpty())
        assertEquals(0, server.requestCount)
        val rows = src.selectedMovies(linkedSetOf("7", "19"))
        assertEquals(listOf("7", "19"), requested.toList())
        assertEquals(listOf("7", "19"), rows.map { it.categoryRemoteId })
    }

    @Test fun noSelectedMoviesOnFirstImportSkipsFilmCatalogue() = runTest {
        val db = org.imdtv.iptvtv.data.db.inMemoryDb()
        try {
            val p = db.insertTestProvider()
            val sync = org.imdtv.iptvtv.data.repo.CatalogueSync(db)
            val movies = org.imdtv.iptvtv.data.model.Kind.MOVIE
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.requestUrl!!.queryParameter("action")
                    return when (action) {
                        null -> MockResponse().setBody(fixture(authFixture))
                        "get_vod_categories" -> MockResponse().setBody("""[{"category_id":"9","category_name":"US|Movies"}]""")
                        else -> MockResponse().setResponseCode(400)
                    }
                }
            }
            assertTrue(sync.discoverSetupCategories(p, source()) { it == movies })
            val draft = db.categoryDao().allKinds(p).map { it.copy(hidden = true) }
            org.imdtv.iptvtv.data.repo.CategoryRepository(db).saveSetup(p, draft, org.imdtv.iptvtv.data.db.SETUP_IMPORT)
            assertEquals(0, sync.sync(p, source(), loads = { it == movies }).movies)
            assertTrue(db.movieDao().byProvider(p).isEmpty())
            assertTrue(List(server.requestCount) { server.takeRequest().requestUrl!!.queryParameter("action") }
                .none { it == "get_vod_streams" })
        } finally { db.close() }
    }

    @After fun tearDown() = server.shutdown()

    private val base get() = server.url("/").toString().trimEnd('/')

    private fun source(format: StreamFormat = StreamFormat.TS) =
        XtreamSource(base, "u", "p", format, OkHttpClient(), xtreamJson(), userAgent = null)

    private suspend fun channel(id: String, format: StreamFormat = StreamFormat.TS): Channel =
        source(format).liveChannels().single { it.remoteId == id }

    /** Email 11 Dec: a panel that leaves a category out of the full list gives it when asked for that category. */
    @Test
    fun emptyCategoryAskedOnItsOwn() = runTest {
        val all = source().liveChannels()
        assertEquals("6", all.single { it.remoteId == "601" }.categoryRemoteId)
        assertEquals("5", all.single { it.remoteId == "101" }.categoryRemoteId) // already listed: not duplicated or moved
        assertEquals(5, all.size)
    }

    @Test
    fun liveCatalogueDoesNotFetchCategoriesTwice() = runTest {
        val src = source()
        src.liveCategories()
        assertEquals(5, src.liveChannels().size)
        val actions = List(server.requestCount) { server.takeRequest().requestUrl!!.queryParameter("action") }
        assertEquals(1, actions.count { it == "get_live_categories" })
        assertEquals(2, actions.count { it == "get_live_streams" }) // whole list plus the missing category
    }

    /** #75: an archive with no length is still catch-up. */
    @Test
    fun catchUpDays() = runTest {
        assertEquals(null, channel("101").archiveDays)
        assertEquals(3, channel("103").archiveDays)
        assertEquals(7, channel("104").archiveDays)
    }

    @Test
    fun mapsLiveStreams() = runTest {
        val c = channel("101")
        assertEquals("5", c.categoryRemoteId)
        assertEquals(1, c.number)
        assertEquals("bbc1.uk", c.tvgId)
        assertEquals("BBC One HD", c.name)
        assertEquals("http://l/101.png", c.logo)
        assertTrue(c.streamUrl, c.streamUrl.endsWith("/live/~iptvu~/~iptvp~/101.ts"))
    }

    @Test
    fun lenientFields() = runTest {
        val c = channel("102")
        assertNull(c.logo)
        assertNull(c.number)
        assertNull(c.tvgId)
        val noExt = source().movies().single { it.remoteId == "502" }
        assertNull(noExt.rating)
        assertNull(noExt.poster)
        assertNull(noExt.categoryRemoteId)
    }

    @Test
    fun categoryIdsAsNumbersOrStrings() = runTest {
        assertEquals(listOf("5", "6"), source().liveCategories().map { it.remoteId })
    }

    @Test
    fun mapsMovies() = runTest {
        val m = source().movies().single { it.remoteId == "501" }
        assertEquals(7.4, m.rating!!, 0.001)
        assertEquals(2021, m.year)
        assertTrue(m.streamUrl!!.endsWith("/movie/~iptvu~/~iptvp~/501.mkv"))
    }

    @Test
    fun hlsFormat() = runTest {
        assertTrue(channel("101", StreamFormat.HLS).streamUrl.endsWith("/live/~iptvu~/~iptvp~/101.m3u8"))
    }

    @Test
    fun seriesInfo() = runTest {
        val d = source().seriesDetail("77")
        assertEquals(5, d.episodes.size) // fixture repeats 8001: duplicates dropped
        val s2e1 = d.episodes.single { it.season == 2 && it.number == 1 }
        assertTrue(s2e1.streamUrl, s2e1.streamUrl.endsWith("/series/~iptvu~/~iptvp~/9001.mkv"))
        assertEquals(2800, s2e1.durationSecs)
        assertEquals("http://b/1.jpg", d.backdrop)
        assertEquals("Harbour Lights", d.series.name)
        assertEquals(2019, d.series.year)
        assertEquals(2, d.episodes.single { it.remoteId == "8002" }.number)
    }

    @Test
    fun epgUrl() {
        assertEquals(listOf("$base/xmltv.php?username=%7Eiptvu%7E&password=%7Eiptvp%7E"), source().epgUrls())
    }

    @Test
    fun credentialsAreUrlEncoded() = runTest {
        val src = XtreamSource(base, "u ser", "p&s/1#", StreamFormat.TS, OkHttpClient(), xtreamJson(), userAgent = null)
        val c = src.liveChannels().single { it.remoteId == "101" }
        // Saved links hold placeholders; the login is filled in (encoded) at play time.
        val played = org.imdtv.iptvtv.data.security.withLogin(c.streamUrl, org.imdtv.iptvtv.data.security.Login("u ser", "p&s/1#"))
        assertTrue(played, played.endsWith("/live/u%20ser/p&s%2F1%23/101.ts"))
        assertEquals("p&s/1#", okhttp3.HttpUrl.Companion.run { played.toHttpUrl() }.pathSegments[2])
        val login = org.imdtv.iptvtv.data.security.Login("u ser", "p&s/1#")
        val epg = okhttp3.HttpUrl.Companion.run { org.imdtv.iptvtv.data.security.withLogin(src.epgUrls().single(), login).toHttpUrl() }
        assertEquals("p&s/1#", epg.queryParameter("password"))
        assertEquals("u ser", epg.queryParameter("username"))
        val ep = src.seriesDetail("77").episodes.first()
        assertEquals("p&s/1#", okhttp3.HttpUrl.Companion.run { org.imdtv.iptvtv.data.security.withLogin(ep.streamUrl, login).toHttpUrl() }.pathSegments[2])
    }

    @Test
    fun authFailure() = runTest {
        authFixture = "auth_fail.json"
        try {
            source().liveCategories()
            fail("expected XtreamAuthException")
        } catch (e: XtreamAuthException) {
            // expected
        }
    }

    @Test
    fun http401IsAuthFailure() = runTest {
        authCode = 401
        try {
            source().liveChannels()
            fail("expected XtreamAuthException")
        } catch (e: XtreamAuthException) {
            // expected
        }
    }

    @Test fun maxConnectionsReadsUserInfo() = runTest {
        authFixture = "auth_limit2.json"
        assertEquals(2, source().maxConnections())
    }

    @Test fun maxConnectionsNullOnErrorOrZero() = runTest {
        authFixture = "auth_limit0.json"
        assertNull(source().maxConnections())
        authCode = 500
        assertNull(source().maxConnections())
        authFixture = "auth_ok.json"; authCode = 200
        assertNull(source().maxConnections()) // field missing
    }

    @Test fun streamsLargeVodCatalogueAndOmitsRowsWithoutId() = runTest {
        vodResponse = (1..4500).joinToString(prefix = "[", postfix = ",{\"name\":\"missing id\"}]") {
            """{"stream_id":$it,"name":"Film $it","category_id":"9","container_extension":"mkv"}"""
        }
        val movies = source().movies()
        assertEquals(4500, movies.size)
        assertEquals("1", movies.first().remoteId)
        assertEquals("4500", movies.last().remoteId)
        assertEquals("9", movies.last().categoryRemoteId)
    }

    @Test fun legitimateEmptyResponsesRemainCompatible() = runTest {
        val src = source()
        for (body in listOf("[]", "{}", "null")) {
            vodResponse = body
            assertTrue(src.movies().isEmpty())
        }
    }

    @Test fun refusesErrorAndTruncatedCataloguesInsteadOfReturningEmpty() = runTest {
        val src = source()
        for (body in listOf("""{"error":"unavailable"}""", """[{"stream_id":1,"name":"Film"},""", "")) {
            vodResponse = body
            try {
                src.movies()
                fail("Incomplete or error response must not be published")
            } catch (e: java.io.IOException) { /* expected */ }
              catch (e: kotlinx.serialization.SerializationException) { /* expected */ }
        }
    }
}
