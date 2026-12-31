package org.imdtv.iptvtv.data.addons

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbDanishMetadataTest {
    private val server = MockWebServer()
    private val client = TmdbClient(OkHttpClient(), server.url("/"))
    @After fun stop() = server.shutdown()
    private fun reply(body: String) { server.enqueue(MockResponse().setBody(body)) }

    @Test fun filmUsesDanishTranslationAndGenres() = runTest {
        reply("""{"results":[{"id":11,"title":"Eksempel","original_title":"Example","release_date":"2020-01-01"}]}""")
        reply("""{"original_language":"en","title":"Example","overview":"English fallback","genres":[{"name":"Drama"}],"translations":{"translations":[{"iso_639_1":"da","iso_3166_1":"DK","data":{"title":"Eksempel","overview":"En dansk beskrivelse."}}]}}""")
        assertEquals(DanishVodMetadata("En dansk beskrivelse.", "Drama", 11, "en"), client.danishMetadata("key", false, "EN - Example (2020)", null))
        val search = server.takeRequest().requestUrl!!
        assertEquals("/3/search/movie", search.encodedPath)
        assertEquals("da-DK", search.queryParameter("language"))
        assertEquals("2020", search.queryParameter("year"))
        val detail = server.takeRequest().requestUrl!!
        assertEquals("/3/movie/11", detail.encodedPath)
        assertEquals("translations", detail.queryParameter("append_to_response"))
    }

    @Test fun seriesWithMissingTranslationUsesEnglishFallback() = runTest {
        reply("""{"results":[{"id":22,"name":"Example","original_name":"Example","first_air_date":"2021-01-01"}]}""")
        reply("""{"original_language":"en","name":"Example","overview":"English fallback","genres":[{"name":"Krimi"}],"translations":{"translations":[{"iso_639_1":"da","iso_3166_1":"DK","data":{"name":"","overview":""}}]}}""")
        assertEquals(DanishVodMetadata("English fallback", "Krimi", 22, "en"), client.danishMetadata("key", true, "Example", 2021))
        assertEquals("/3/search/tv", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals("/3/tv/22", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun episodeUsesDanishFirstThenEnglishWithoutChangingEpisodeTitle() = runTest {
        reply("""{"name":"Original episode","overview":"English overview","translations":{"translations":[{"iso_639_1":"en","iso_3166_1":"US","data":{"overview":"English overview"}},{"iso_639_1":"da","iso_3166_1":"DK","data":{"overview":"Dansk afsnitsbeskrivelse"}}]}}""")
        assertEquals("Dansk afsnitsbeskrivelse", client.danishEpisodeOverview("key", 22, 1, 2, "en"))
        assertEquals("/3/tv/22/season/1/episode/2", server.takeRequest().requestUrl!!.encodedPath)
        reply("""{"name":"Original episode","overview":"English overview","translations":{"translations":[]}}""")
        assertEquals("English overview", client.danishEpisodeOverview("key", 22, 1, 3, "en"))
        assertEquals("/3/tv/22/season/1/episode/3", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun englishTranslationUsedForNonEnglishOriginalWhenDanishMissing() = runTest {
        reply("""{"results":[{"id":43,"name":"Example","original_name":"Example","first_air_date":"2022-01-01"}]}""")
        reply("""{"original_language":"fr","overview":"Français","translations":{"translations":[{"iso_639_1":"en","iso_3166_1":"US","data":{"overview":"English description"}},{"iso_639_1":"da","iso_3166_1":"DK","data":{"overview":""}}]}}""")
        assertEquals(DanishVodMetadata("English description", null, 43, "fr"), client.danishMetadata("key", true, "Example", 2022))
    }

    @Test fun wrongOrAmbiguousTitleDoesNotReplaceProviderMetadata() = runTest {
        reply("""{"results":[{"id":11,"title":"Other","release_date":"2020-01-01"}]}""")
        reply("""{"results":[]}""")
        assertNull(client.danishMetadata("key", false, "Example", 2020))
        reply("""{"results":[{"id":1,"title":"Example"},{"id":2,"title":"Example"}]}""")
        assertNull(client.danishMetadata("key", false, "Example", null))
        assertEquals(3, server.requestCount)
    }

    @Test fun englishProviderTitleCanMatchNonEnglishOriginalAndFetchDanishGenre() = runTest {
        reply("""{"results":[{"id":42,"title":"Dansk titel","original_title":"Titre original","release_date":"2020-01-01"}]}""")
        reply("""{"results":[{"id":42,"title":"International title","original_title":"Titre original","release_date":"2020-01-01"}]}""")
        reply("""{"original_language":"fr","genres":[{"id":80,"name":"Crime"}],"translations":{"translations":[{"iso_639_1":"da","iso_3166_1":"DK","data":{"overview":"Dansk tekst"}}]}}""")
        assertEquals(DanishVodMetadata("Dansk tekst", "Krimi", 42, "fr"), client.danishMetadata("key", false, "International title", 2020))
        assertEquals("da-DK", server.takeRequest().requestUrl!!.queryParameter("language"))
        assertEquals("en-US", server.takeRequest().requestUrl!!.queryParameter("language"))
        assertEquals("/3/movie/42", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun absentKeyMakesNoRequest() = runTest {
        assertNull(client.danishMetadata("", false, "Example", 2020))
        assertEquals(0, server.requestCount)
    }
}
