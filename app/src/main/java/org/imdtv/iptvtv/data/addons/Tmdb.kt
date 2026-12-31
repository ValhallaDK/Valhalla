package org.imdtv.iptvtv.data.addons

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Add-ons › TMDB: a movie's or series' own TMDB score, looked up with the user's own key. */
@Entity(tableName = "tmdb_score")
data class TmdbScoreEntity(
    /** "MOVIE|title|year" (year may be empty). */
    @PrimaryKey val key: String,
    /** null = TMDB has no match or too few votes. */
    val score: Double?,
    val tmdbId: Long?,
    val fetchedAt: Long,
)

@Dao
interface TmdbDao {
    @Query("SELECT * FROM tmdb_score WHERE `key` = :key") suspend fun get(key: String): TmdbScoreEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: TmdbScoreEntity)
}

/** Automatic library: a title's TMDB genres and popularity, by the same key as [TmdbScoreEntity]. Kept for good. */
@Entity(tableName = "tmdb_title")
data class TmdbTitleEntity(
    @PrimaryKey val key: String,
    /** Comma-separated TMDB genre ids; "" = looked up, none (or no match). */
    val genres: String,
    val popularity: Double,
    val fetchedAt: Long,
)

@Dao
interface TmdbTitleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<TmdbTitleEntity>)
    @Query("SELECT * FROM tmdb_title") suspend fun all(): List<TmdbTitleEntity>
    @Query("SELECT `key` FROM tmdb_title") suspend fun keys(): List<String>
}

data class TmdbTitle(val key: String, val genres: List<Int>, val popularity: Double) {
    fun entity(now: Long) = TmdbTitleEntity(key, genres.joinToString(","), popularity, now)
}

private val YEAR_IN_NAME = Regex("[(\\[]((?:19|20)\\d{2})[)\\]]")

/** "MOVIE|title|year" for a playlist [name] (its tags and year cleaned off; the year in the name first, else [year]); null = no title. */
fun tmdbKey(series: Boolean, name: String, year: Int?): String? {
    val title = org.imdtv.iptvtv.data.source.subtitleQuery(name).ifBlank { return null }
    val y = YEAR_IN_NAME.find(name)?.groupValues?.get(1)?.toInt() ?: year
    return "${if (series) "SERIES" else "MOVIE"}|${title.lowercase()}|${y ?: ""}"
}

/** What the key check or a lookup says about the key, for the settings status row. */
enum class TmdbStatus { OK, REFUSED, BUSY, OFFLINE }

/** TMDB said no (401 bad key, 429 too many asks): not cached, so the next page open asks again. */
class TmdbRefused(val status: TmdbStatus) : Exception(status.name)

data class TmdbMatch(val score: Double?, val id: Long?, val genres: List<Int> = emptyList(), val popularity: Double = 0.0)

/** Localized display fields only. Title/episode names and playback IDs always remain the playlist's originals. */
@Serializable
data class DanishVodMetadata(val overview: String?, val genres: String?, val tmdbId: Long? = null, val originalLanguage: String? = null)

class TmdbClient(private val http: OkHttpClient, private val base: HttpUrl = "https://api.themoviedb.org/".toHttpUrl()) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The first result's score (one decimal) when it has at least [MIN_VOTES] votes; throws [TmdbRefused] or an IO error. */
    suspend fun search(key: String, series: Boolean, title: String, year: Int?): TmdbMatch {
        val url = base.newBuilder().addPathSegments(if (series) "3/search/tv" else "3/search/movie")
            .addQueryParameter("query", title)
            .apply { if (year != null) addQueryParameter(if (series) "first_air_date_year" else "year", "$year") }.build()
        val first = json.parseToJsonElement(get(key, url)).jsonObject["results"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return TmdbMatch(null, null)
        val votes = first["vote_count"]?.jsonPrimitive?.longOrNull ?: 0
        val avg = first["vote_average"]?.jsonPrimitive?.doubleOrNull
        return TmdbMatch(avg?.takeIf { votes >= MIN_VOTES }?.let { Math.round(it * 10) / 10.0 }, first["id"]?.jsonPrimitive?.longOrNull,
            genreIds(first), first["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
    }

    /** Fetches Danish details on demand, never changing the item's identity or playback information.
     * Require an unambiguous title/year match instead of blindly using the first result.
     * Prefer explicit Danish translations, then explicit English translations or the original English overview.
     * If neither exists, the UI keeps the provider's metadata.
     */
    suspend fun danishMetadata(key: String, series: Boolean, name: String, year: Int?): DanishVodMetadata? {
        if (key.isBlank()) return null
        val title = org.imdtv.iptvtv.data.source.subtitleQuery(name).ifBlank { return null }
        val wantedYear = tmdbKey(series, name, year)?.substringAfterLast('|')?.toIntOrNull()
        val titleField = if (series) "name" else "title"
        val originalField = if (series) "original_name" else "original_title"
        val dateField = if (series) "first_air_date" else "release_date"
        fun norm(s: String) = org.imdtv.iptvtv.data.search.foldForSearch(s).trim()
        val wanted = norm(title)
        if (wanted.isBlank()) return null
        suspend fun matches(language: String): List<kotlinx.serialization.json.JsonObject> {
            val searchUrl = base.newBuilder().addPathSegments(if (series) "3/search/tv" else "3/search/movie")
                .addQueryParameter("query", title).addQueryParameter("language", language)
                .apply { if (wantedYear != null) addQueryParameter(if (series) "first_air_date_year" else "year", "$wantedYear") }.build()
            return json.parseToJsonElement(get(key, searchUrl)).jsonObject["results"]?.jsonArray.orEmpty().map { it.jsonObject }
                .filter { row ->
                    listOfNotNull(row.text(titleField), row.text(originalField)).any { norm(it) == wanted } &&
                        (wantedYear == null || row.text(dateField)?.take(4)?.toIntOrNull() == wantedYear)
                }.distinctBy { it["id"]?.jsonPrimitive?.longOrNull }
        }
        // Some non-English originals are listed by the provider under their international English title.
        // Look that up only when the Danish search has no exact match; don't guess between ambiguous results.
        val danishMatches = matches("da-DK")
        val matching = if (danishMatches.isEmpty()) matches("en-US") else danishMatches
        val id = matching.singleOrNull()?.get("id")?.jsonPrimitive?.longOrNull ?: return null
        val detailUrl = base.newBuilder().addPathSegments(if (series) "3/tv/$id" else "3/movie/$id")
            .addQueryParameter("language", "da-DK").addQueryParameter("append_to_response", "translations").build()
        val detail = json.parseToJsonElement(get(key, detailUrl)).jsonObject
        val language = detail.text("original_language")
        val genres = detail["genres"]?.jsonArray.orEmpty().mapNotNull { element ->
            val g = element.jsonObject
            DANISH_GENRES[g["id"]?.jsonPrimitive?.longOrNull?.toInt()] ?: g.text("name")
        }
            .joinToString(", ").ifBlank { null }
        return DanishVodMetadata(preferredOverview(detail, language), genres, id, language)
    }

    /** Fetch just a visible episode's overview. Do not replace its title, thumbnail, season/episode numbers or stream URL. */
    suspend fun danishEpisodeOverview(key: String, seriesId: Long, season: Int, episode: Int, originalLanguage: String?): String? {
        if (key.isBlank() || season < 0 || episode <= 0) return null
        val url = base.newBuilder().addPathSegments("3/tv/$seriesId/season/$season/episode/$episode")
            .addQueryParameter("language", "da-DK").addQueryParameter("append_to_response", "translations").build()
        return preferredOverview(json.parseToJsonElement(get(key, url)).jsonObject, originalLanguage)
    }

    private fun preferredOverview(detail: kotlinx.serialization.json.JsonObject, originalLanguage: String?): String? {
        val translations = detail["translations"]?.jsonObject?.get("translations")?.jsonArray.orEmpty().map { it.jsonObject }
        fun translation(language: String, country: String): String? =
            translations.filter { it.text("iso_639_1") == language }
                .sortedByDescending { it.text("iso_3166_1") == country }
                .firstNotNullOfOrNull { it["data"]?.jsonObject?.text("overview") }
        return translation("da", "DK") ?: detail.text("overview").takeIf { originalLanguage == "da" }
            ?: translation("en", "US") ?: detail.text("overview").takeIf { originalLanguage == "en" }
    }

    private fun kotlinx.serialization.json.JsonObject.text(field: String): String? =
        this[field]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }

    /** Genre id → name in [language] (ISO 639-1). */
    suspend fun genres(key: String, series: Boolean, language: String): Map<Int, String> {
        val url = base.newBuilder().addPathSegments(if (series) "3/genre/tv/list" else "3/genre/movie/list").addQueryParameter("language", language).build()
        return json.parseToJsonElement(get(key, url)).jsonObject["genres"]?.jsonArray.orEmpty().mapNotNull { g ->
            val o = g.jsonObject
            val id = o["id"]?.jsonPrimitive?.longOrNull?.toInt() ?: return@mapNotNull null
            id to (o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null)
        }.toMap()
    }

    /** One page of [genre]'s titles, most popular first. */
    suspend fun discover(key: String, series: Boolean, genre: Int, page: Int): List<TmdbTitle> = titles(series, get(key,
        base.newBuilder().addPathSegments(if (series) "3/discover/tv" else "3/discover/movie").addQueryParameter("with_genres", "$genre")
            .addQueryParameter("sort_by", "popularity.desc").addQueryParameter("page", "$page").build()))

    /** One page of this week's trending titles, in TMDB's order. */
    suspend fun trending(key: String, series: Boolean, page: Int): List<TmdbTitle> = titles(series, get(key,
        base.newBuilder().addPathSegments(if (series) "3/trending/tv/week" else "3/trending/movie/week").addQueryParameter("page", "$page").build()))

    /** The first search result's genres, under the playlist title's own key; null = TMDB has no match. */
    suspend fun lookup(key: String, series: Boolean, name: String, year: Int?): TmdbTitle? {
        val k = tmdbKey(series, name, year) ?: return null
        val title = org.imdtv.iptvtv.data.source.subtitleQuery(name)
        val y = k.substringAfterLast('|').toIntOrNull()
        val url = base.newBuilder().addPathSegments(if (series) "3/search/tv" else "3/search/movie").addQueryParameter("query", title)
            .apply { if (y != null) addQueryParameter(if (series) "first_air_date_year" else "year", "$y") }.build()
        val first = json.parseToJsonElement(get(key, url)).jsonObject["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        return TmdbTitle(k, genreIds(first), first["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
    }

    private fun genreIds(o: kotlinx.serialization.json.JsonObject) =
        o["genre_ids"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.longOrNull?.toInt() }

    private fun titles(series: Boolean, body: String): List<TmdbTitle> =
        json.parseToJsonElement(body).jsonObject["results"]?.jsonArray.orEmpty().mapNotNull { r ->
            val o = r.jsonObject
            val name = o[if (series) "name" else "title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val year = o[if (series) "first_air_date" else "release_date"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
            val k = tmdbKey(series, name, year) ?: return@mapNotNull null
            TmdbTitle(k, genreIds(o), o["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
        }

    /** Whether TMDB takes the key (the settings status row). */
    suspend fun check(key: String): TmdbStatus =
        runCatching { get(key, base.newBuilder().addPathSegments("3/configuration").build()); TmdbStatus.OK }
            .getOrElse { (it as? TmdbRefused)?.status ?: TmdbStatus.OFFLINE }

    private suspend fun get(key: String, url: HttpUrl): String = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        val k = key.trim()
        // A v4 read token is a JWT ("eyJ…"); anything else is a v3 key.
        val req = if (k.startsWith("eyJ")) Request.Builder().url(url).header("Authorization", "Bearer $k")
                  else Request.Builder().url(url.newBuilder().addQueryParameter("api_key", k).build())
        val call = http.newCall(req.header("Accept", "application/json").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                continuation.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val result = runCatching { response.use { r ->
                    when {
                        r.code == 401 -> throw TmdbRefused(TmdbStatus.REFUSED)
                        r.code == 429 -> throw TmdbRefused(TmdbStatus.BUSY)
                        // The message only: the URL holds the key.
                        !r.isSuccessful -> throw java.io.IOException("TMDB HTTP ${r.code}")
                    }
                    r.body?.string().orEmpty()
                } }
                continuation.resumeWith(result)
            }
        })
    }

    companion object {
        const val MIN_VOTES = 10L
        private val DANISH_GENRES = mapOf(
            28 to "Action", 12 to "Eventyr", 16 to "Animation", 35 to "Komedie", 80 to "Krimi",
            99 to "Dokumentar", 18 to "Drama", 10751 to "Familie", 14 to "Fantasy", 36 to "Historie",
            27 to "Gyser", 10402 to "Musik", 9648 to "Mysterium", 10749 to "Romantik",
            878 to "Science fiction", 10770 to "TV-film", 53 to "Thriller", 10752 to "Krig", 37 to "Western",
            10759 to "Action og eventyr", 10762 to "Børn", 10763 to "Nyheder", 10764 to "Reality",
            10765 to "Science fiction og fantasy", 10766 to "Sæbeopera", 10767 to "Talkshow", 10768 to "Krig og politik"
        )
    }
}

/** Scores with a cache: a score is kept 7 days, a miss 1 day. Never throws; [status] keeps the last answer about the key. */
class TmdbRatings(private val client: TmdbClient, private val dao: TmdbDao,
                  /** Automatic library: each answer's genres kept too (null in tests that don't need it). */ private val titles: TmdbTitleDao? = null,
                  private val now: () -> Long = System::currentTimeMillis) {
    val status = kotlinx.coroutines.flow.MutableStateFlow<TmdbStatus?>(null)
    // A screen of posters asks at once: a few lookups at a time, and none more with a key TMDB has refused.
    private val gate = kotlinx.coroutines.sync.Semaphore(4)
    @Volatile private var refused: String? = null

    suspend fun score(key: String, series: Boolean, name: String, year: Int?): Double? {
        if (key.isBlank()) return null
        val k = tmdbKey(series, name, year) ?: return null
        val title = org.imdtv.iptvtv.data.source.subtitleQuery(name)
        val y = k.substringAfterLast('|').toIntOrNull()
        suspend fun cached() = dao.get(k)?.takeIf { now() - it.fetchedAt < (if (it.score != null) HIT_MS else MISS_MS) }
        cached()?.let { return it.score }
        if (key == refused) return null
        return gate.withPermit {
            cached()?.let { return@withPermit it.score } // the same title on another row, fetched meanwhile
            runCatching { client.search(key, series, title, y) }
                .onSuccess { m -> status.value = TmdbStatus.OK; dao.put(TmdbScoreEntity(k, m.score, m.id, now()))
                    titles?.put(listOf(TmdbTitleEntity(k, m.genres.joinToString(","), m.popularity, now()))) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; status.value = (it as? TmdbRefused)?.status ?: TmdbStatus.OFFLINE; if (status.value == TmdbStatus.REFUSED) refused = key
                    android.util.Log.i("IptvTmdb", "No TMDB score: ${it.javaClass.simpleName}") }
                .getOrNull()?.score
        }
    }

    companion object {
        const val HIT_MS = 7 * 86_400_000L
        const val MISS_MS = 86_400_000L
    }
}
