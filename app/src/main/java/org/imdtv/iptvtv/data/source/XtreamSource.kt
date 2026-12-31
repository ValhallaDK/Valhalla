package org.imdtv.iptvtv.data.source

import org.imdtv.iptvtv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.serialization.json.JsonNull
import org.imdtv.iptvtv.data.epg.withCancellableResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import okio.BufferedSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.imdtv.iptvtv.data.security.PASS_TOKEN
import org.imdtv.iptvtv.data.security.USER_TOKEN
import okhttp3.OkHttpClient
import okhttp3.Request
import org.imdtv.iptvtv.data.model.Category
import org.imdtv.iptvtv.data.model.Channel
import org.imdtv.iptvtv.data.model.Episode
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.Movie
import org.imdtv.iptvtv.data.model.MovieDetail
import org.imdtv.iptvtv.data.model.Series
import org.imdtv.iptvtv.data.model.SeriesDetail
import org.imdtv.iptvtv.data.model.StreamFormat
import java.io.IOException

class XtreamAuthException(message: String, @androidx.annotation.StringRes override val resId: Int? = null, override val args: List<Any> = emptyList()) : Exception(message), UiMessage

/** Xtream Codes `player_api.php` source (spec §4.1). Credentials are checked once, on first use. */
class XtreamSource(
    baseUrl: String,
    private val username: String,
    private val password: String,
    private val streamFormat: StreamFormat,
    private val http: OkHttpClient,
    private val json: Json,
    private val userAgent: String?,
) : PlaylistSource {

    private val base = baseUrl.trim().trimEnd('/')
    private val baseHttpUrl by lazy { base.toHttpUrl() }

    /** `$base/<kind>/<user>/<pass>/<file>` with every segment percent-encoded. */
    private fun streamUrl(kind: String, file: String): String =
        // Saved without the login (placeholders); the player fills it in, so the database never holds it.
        baseHttpUrl.newBuilder().addPathSegment(kind).addPathSegment(USER_TOKEN).addPathSegment(PASS_TOKEN)
            .addPathSegment(file).build().toString()
    private val authMutex = Mutex()
    private var authenticated = false

    private suspend fun get(action: String?, vararg params: Pair<String, String>): String =
        withBody(action, *params) { it.readUtf8() }

    /** Runs [read] on the response body stream, so large lists are decoded without a full String copy. */
    private suspend fun <T> withBody(action: String?, vararg params: Pair<String, String>, read: suspend (BufferedSource) -> T): T =
        withContext(Dispatchers.IO) {
            val url = "$base/player_api.php".toHttpUrl().newBuilder()
                .addQueryParameter("username", username)
                .addQueryParameter("password", password)
                .apply {
                    action?.let { addQueryParameter("action", it) }
                    params.forEach { (k, v) -> addQueryParameter(k, v) }
                }.build()
            val req = Request.Builder().url(url).apply { userAgent?.let { header("User-Agent", it) } }.build()
            http.newCall(req).withCancellableResponse { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw XtreamAuthException("Login rejected by server (HTTP ${resp.code})", R.string.set_b_xt_rejected, listOf(resp.code))
                }
                if (!resp.isSuccessful) { logRefusal(url, req, resp); throw UiIOException("Xtream request failed: HTTP ${resp.code} ${resp.message}", R.string.set_b_xt_request_failed, listOf(resp.code, resp.message)) }
                // A web page (wrong address, or a network/provider block page) instead of JSON: say so, not "unexpected JSON token".
                if (firstNonBlankByte(resp.body!!.source()) == '<'.code.toByte()) { logRefusal(url, req, resp); throw webPage() }
                read(resp.body!!.source())
            }
        }

    /**
     * For Send logs: what the panel answered and how it could be reached. A playlist refused on one network but not another
     * (issue: HTTP 512 on a 5G router) points at IPv6 or the user agent. No login: the URL isn't logged.
     */
    private fun logRefusal(url: okhttp3.HttpUrl, req: Request, resp: okhttp3.Response) {
        val body = runCatching { resp.peekBody(300).string() }.getOrDefault("").replace(Regex("\\s+"), " ")
            .let { if (username.isNotEmpty()) it.replace(username, "<user>") else it }.let { if (password.isNotEmpty()) it.replace(password, "<pass>") else it }
        val server = runCatching { java.net.InetAddress.getAllByName(url.host).joinToString { it.hostAddress.orEmpty() } }.getOrDefault("?")
        val boxV6 = runCatching { java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .any { it is java.net.Inet6Address && !it.isLinkLocalAddress && !it.isLoopbackAddress } }.getOrDefault(false)
        android.util.Log.w("Xtream", "HTTP ${resp.code} '${resp.message}' from ${url.host}:${url.port} [$server], box IPv6 ${if (boxV6) "yes" else "no"}, " +
            "${resp.protocol}, server '${resp.header("Server")}', agent '${req.header("User-Agent") ?: "default"}', body: $body")
    }

    private suspend fun ensureAuth() = authMutex.withLock {
        if (authenticated) return@withLock
        val info = json.decodeFromString(XAuthResponse.serializer(), get(null)).userInfo
        if (info?.auth != 1) {
            throw info?.message?.let { XtreamAuthException(it) }
                ?: info?.status?.let { XtreamAuthException("Account $it", R.string.set_b_xt_account, listOf(it)) }
                ?: XtreamAuthException("Invalid username or password", R.string.set_b_xt_invalid)
        }
        authenticated = true
    }

    /** The login's user_info (status, expiry, connections); null when the call fails. */
    suspend fun account(): XUserInfo? = try { json.decodeFromString(XAuthResponse.serializer(), get(null)).userInfo
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    /** The login's stream limit (user_info.max_connections); null when unknown, 0 or the call fails. */
    suspend fun maxConnections(): Int? = account()?.maxConnections?.takeIf { it > 0 }

    /** The server's time zone (server_info.timezone), which catch-up start times are in; null when unknown or the call fails. */
    suspend fun serverTimeZone(): java.util.TimeZone? = try {
        json.decodeFromString(XAuthResponse.serializer(), get(null)).serverInfo?.let { i ->
            serverZone(i.timezone, i.timeNow, i.timestampNow?.toLongOrNull()).also {
                android.util.Log.i("Xtream", "server time zone ${i.timezone}, clock ${i.timeNow} at ${i.timestampNow}: using ${it?.id} (${it?.rawOffset?.div(60_000)} min)")
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    private suspend fun <T> call(action: String, strategy: DeserializationStrategy<T>, vararg params: Pair<String, String>): T {
        ensureAuth()
        return json.decodeFromString(strategy, get(action, *params))
    }

    /** Convert each JSON item as it arrives; never retain a second full catalogue of wire objects. */
    private class RowFormat<T>(vararg fields: String, val decode: (Array<String?>) -> T) {
        val positions = fields.withIndex().associate { it.value to it.index }
    }

    private fun String?.number() = this?.toIntOrNull() ?: this?.toDoubleOrNull()?.toInt()
    private val categoryFormat = RowFormat("category_id", "category_name") { XCategory(it[0], it[1]) }
    private val liveFormat = RowFormat("num", "name", "stream_id", "stream_icon", "epg_channel_id",
        "category_id", "tv_archive", "tv_archive_duration") {
        XLiveStream(it[0].number(), it[1], it[2], it[3], it[4], it[5], it[6].number(), it[7].number())
    }
    private val movieFormat = RowFormat("name", "stream_id", "stream_icon", "rating", "year",
        "category_id", "container_extension", "added") {
        XVodStream(it[0], it[1], it[2], it[3]?.toDoubleOrNull(), it[4].number(), it[5], it[6], it[7])
    }
    private val seriesFormat = RowFormat("series_id", "name", "cover", "rating", "releaseDate", "category_id", "last_modified") {
        XSeries(it[0], it[1], it[2], it[3]?.toDoubleOrNull(), it[4], it[5], it[6])
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T, R : Any> mappedList(action: String, item: RowFormat<T>,
        vararg params: Pair<String, String>, convert: (T) -> R?): List<R> {
        ensureAuth()
        return withBody(action, *params) { body ->
            val first = firstNonBlankByte(body)
            if (first != '['.code.toByte()) {
                // Older panels legitimately send {} or null for an unavailable kind. Do not treat
                // an error object, an empty/truncated response, or arbitrary data as a successful empty catalogue.
                val value = json.decodeFromStream(JsonElement.serializer(), body.inputStream())
                if (value == JsonNull || value is JsonObject && value.isEmpty()) return@withBody emptyList()
                throw IOException("Xtream catalogue response was not a list")
            }
            val context = currentCoroutineContext()
            val out = ArrayList<R>()
            val values = arrayOfNulls<String>(item.positions.size)
            val reader = JsonReader(body.inputStream().bufferedReader()).apply { isLenient = true }
            var read = 0
            reader.beginArray()
            while (reader.hasNext()) {
                if (read++ % 256 == 0) context.ensureActive()
                if (reader.peek() != JsonToken.BEGIN_OBJECT) throw IOException("Invalid Xtream catalogue row")
                values.fill(null)
                reader.beginObject()
                while (reader.hasNext()) {
                    val pos = item.positions[reader.nextName()]
                    if (pos == null) reader.skipValue() else values[pos] = when (reader.peek()) {
                        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString().trim().takeUnless { it.isEmpty() || it == "null" }
                        JsonToken.BOOLEAN -> reader.nextBoolean().toString()
                        else -> { reader.skipValue(); null }
                    }
                }
                reader.endObject()
                convert(item.decode(values))?.let(out::add)
            }
            reader.endArray()
            if (reader.peek() != JsonToken.END_DOCUMENT) throw IOException("Unexpected data after Xtream catalogue")
            context.ensureActive()
            out
        }
    }

    private suspend fun <T : Any> list(action: String, item: RowFormat<T>, vararg params: Pair<String, String>): List<T> =
        mappedList(action, item, *params) { it }

    /** Peeks past leading whitespace without consuming the body. */
    private fun firstNonBlankByte(body: BufferedSource): Byte? {
        val peek = body.peek()
        while (!peek.exhausted()) {
            val b = peek.readByte()
            if (!b.toInt().toChar().isWhitespace()) return b
        }
        return null
    }

    private suspend fun categories(action: String, kind: Kind) =
        list(action, categoryFormat).mapNotNull { c ->
            c.categoryId?.let { Category(it, c.categoryName ?: it, kind) }
        }

    // A source instance is scoped to a catalogue sync. Reuse the categories already fetched by that sync.
    private var fetchedLiveCategories: List<Category>? = null
    override suspend fun liveCategories() = categories("get_live_categories", Kind.LIVE).also { fetchedLiveCategories = it }
    override suspend fun vodCategories() = categories("get_vod_categories", Kind.MOVIE)
    override suspend fun seriesCategories() = categories("get_series_categories", Kind.SERIES)

    private val liveExt get() = if (streamFormat == StreamFormat.HLS) "m3u8" else "ts"

    private fun XLiveStream.toChannel(category: String? = null): Channel? {
        val id = streamId ?: return null
        return Channel(
            remoteId = id,
            categoryRemoteId = categoryId ?: category,
            name = name ?: id,
            logo = streamIcon,
            number = num,
            tvgId = epgChannelId,
            streamUrl = streamUrl("live", "$id.$liveExt"),
            archiveDays = if (tvArchive == 1) tvArchiveDuration?.takeIf { it > 0 } ?: 7 else null,
        )
    }

    /** A panel may ignore category_id and return the entire catalogue. In that case filter
     * during decoding and reuse this response instead of downloading it once per category. */
    private suspend fun <T, R : Any> selected(
        ids: Set<String>, action: String, serializer: RowFormat<T>,
        category: (T) -> String?, convert: (T, String) -> R?,
    ): List<R> {
        if (ids.isEmpty()) return emptyList()
        val started = System.nanoTime()
        var calls = 0
        suspend fun fetch(id: String): Pair<List<R>, Set<String>> {
            val seen = HashSet<String>()
            val rows = mappedList(action, serializer, "category_id" to id) { row ->
                val actual = category(row)?.takeIf { it.isNotBlank() } ?: id
                seen.add(actual)
                if (actual in ids) convert(row, actual) else null
            }
            return rows to seen
        }

        // Probe once before overlapping requests. Some panels send all groups even for a single ID.
        val result = ArrayList<R>()
        val pending = LinkedHashSet(ids)
        var width = 1
        var sequential = false
        while (pending.isNotEmpty()) {
            val batch = pending.take(width)
            calls += batch.size
            val replies = coroutineScope {
                batch.map { id -> async {
                    try { fetch(id) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: IOException) { if (batch.size == 1) throw e else null }
                    catch (e: XtreamAuthException) { if (batch.size == 1) throw e else null }
                } }.awaitAll()
            }
            for ((i, id) in batch.withIndex()) {
                if (id !in pending) continue
                val (rows, seen) = replies[i] ?: run {
                    // Retry a rejected concurrent call once, alone. Never publish a partial failed catalogue.
                    sequential = true
                    calls++
                    fetch(id)
                }
                result.addAll(rows)
                if (seen.isNotEmpty() && id !in seen && !seen.containsAll(pending)) {
                    throw IOException("Xtream returned unrelated categories")
                }
                pending.remove(id)
                pending.removeAll(seen)
                if (seen.any { it != id }) sequential = true
            }
            width = if (sequential) 1 else 2
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        android.util.Log.i("Xtream", "$action: ${ids.size} groups, $calls calls, ${result.size} rows, $ms ms")
        return result
    }

    /** Above two pairs of requests, try the panel's single live listing first.
     * Drop excluded rows immediately. Some panels require explicit requests for missing groups.
     * Movies and series use their own library policy below.
     */
    internal suspend fun selectedChannels(ids: Set<String>): List<Channel> {
        if (ids.size <= 4) return channelsByGroup(ids)
        val start = System.nanoTime()
        val rows = try {
            mappedList("get_live_streams", liveFormat) { row ->
                if (row.categoryId in ids) row.toChannel() else null
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is IOException && e !is XtreamAuthException && e !is kotlinx.serialization.SerializationException) throw e
            currentCoroutineContext().ensureActive()
            android.util.Log.i("Xtream", "Live listing unavailable; using selected categories")
            return channelsByGroup(ids)
        }
        val present = rows.mapNotNullTo(HashSet()) { it.categoryRemoteId }
        val missing = ids - present
        val ms = (System.nanoTime() - start) / 1_000_000
        android.util.Log.i("Xtream", "Live listing: ${rows.size} kept, ${present.size}/${ids.size} groups in $ms ms")
        if (missing.isEmpty()) return rows
        val extra = channelsByGroup(missing)
        return if (extra.isEmpty()) rows else rows + extra
    }

    private suspend fun channelsByGroup(ids: Set<String>) =
        selected(ids, "get_live_streams", liveFormat, { it.categoryId }) { row, id ->
            row.toChannel(id)?.copy(categoryRemoteId = id)
        }

    /** Prefer the same full VOD listings as an unfiltered playlist. Some panels truncate
     * per-category results. Exclude hidden rows before constructing local catalogue items.
     * Panels with category-only content still get a request for each absent selected group.
     */
    private suspend fun <T, R : Any> library(
        ids: Set<String>, action: String, format: RowFormat<T>,
        category: (T) -> String?, convert: (T, String) -> R?,
    ): List<R> {
        if (ids.isEmpty()) return emptyList()
        val missing = LinkedHashSet(ids)
        val rows = try {
            mappedList(action, format) { row ->
                val id = category(row)
                if (id == null || id !in ids) null
                else convert(row, id)?.also { missing.remove(id) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is IOException && e !is XtreamAuthException && e !is kotlinx.serialization.SerializationException) throw e
            currentCoroutineContext().ensureActive()
            return selected(ids, action, format, category, convert)
        }
        if (missing.isEmpty()) return rows
        val extra = selected(missing, action, format, category, convert)
        return if (extra.isEmpty()) rows else rows + extra
    }

    internal suspend fun selectedMovies(ids: Set<String>) =
        library(ids, "get_vod_streams", movieFormat, { it.categoryId }) { row, id ->
            row.toMovie()?.copy(categoryRemoteId = id)
        }

    internal suspend fun selectedSeries(ids: Set<String>) =
        library(ids, "get_series", seriesFormat, { it.categoryId }) { row, id ->
            row.seriesId?.let { Series(it, id, row.name ?: it, row.cover, yearOf(row.releaseDate), row.rating, unixMs(row.lastModified)) }
        }

    override suspend fun liveChannels(): List<Channel> {
        val all = mappedList("get_live_streams", liveFormat) { it.toChannel() }
        val extra = leftOut(all)
        val result = if (extra.isEmpty()) all else all + extra
        android.util.Log.i("Xtream", "${result.size} live channels, ${result.count { it.archiveDays != null }} with catch-up")
        return result
    }

    /**
     * Some panels leave a category's channels (often adult ones) out of the full list and only give them when asked for
     * that category (email 11 Dec: "For Adults", 0 channels here, full in other players). Each empty category is asked once.
     */
    private suspend fun leftOut(all: List<Channel>): List<Channel> {
        val have = all.mapNotNullTo(HashSet()) { it.categoryRemoteId }
        val seen = all.mapTo(HashSet()) { it.remoteId }
        // shortcut: at most 40 empty categories asked, so a panel full of empty ones isn't hit hundreds of times; raise if one needs more.
        val categories = fetchedLiveCategories ?: try { liveCategories() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        val empty = categories.map { it.remoteId }.filter { it !in have }.take(40)
        suspend fun fetch(id: String) = mappedList("get_live_streams", liveFormat, "category_id" to id) { it.toChannel(id) }
        suspend fun tryFetch(id: String): List<Channel>? =
            try { fetch(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        // Keep concurrency small (two metadata requests, not video streams). Some panels reject concurrent
        // requests, so retry failed requests sequentially rather than silently dropping their channels.
        return empty.chunked(2).flatMap { ids ->
            val rows = coroutineScope { ids.map { id -> async { tryFetch(id) } }.awaitAll() }
            ids.zip(rows).flatMap { (id, result) -> result ?: tryFetch(id).orEmpty() }
        }.filter { seen.add(it.remoteId) }
            .also { if (it.isNotEmpty()) android.util.Log.i("Xtream", "${it.size} live channels only given per category (${empty.size} asked)") }
    }

    /** Xtream dates are unix seconds as text; 0 or junk = none. */
    private fun unixMs(s: String?): Long? = s?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)

    private fun XVodStream.toMovie(): Movie? {
        val id = streamId ?: return null
        return Movie(
            remoteId = id,
            categoryRemoteId = categoryId,
            name = name ?: id,
            poster = streamIcon,
            year = year,
            rating = rating,
            streamUrl = streamUrl("movie", "$id.${containerExtension ?: "mp4"}"),
            added = unixMs(added),
        )
    }

    override suspend fun movies() = mappedList("get_vod_streams", movieFormat) { it.toMovie() }

    override suspend fun movieDetail(id: String): MovieDetail {
        val r = call("get_vod_info", XVodInfo.serializer(), "vod_id" to id)
        val info = r.info.asObjectOrNull()?.let { json.decodeFromJsonElement(XVodInfoInfo.serializer(), it) }
        val movie = (r.movieData ?: XVodStream(streamId = id)).let { it.copy(streamId = it.streamId ?: id) }.toMovie()!!
            .let { m ->
                m.copy(
                    name = if (m.name == id) info?.name ?: m.name else m.name,
                    poster = m.poster ?: info?.movieImage,
                    year = m.year ?: yearOf(info?.releasedate),
                    rating = m.rating ?: info?.rating,
                )
            }
        return MovieDetail(
            movie = movie,
            backdrop = firstUrl(info?.backdropPath),
            plot = info?.plot,
            genre = info?.genre,
            director = info?.director,
            cast = info?.cast ?: info?.actors,
            durationSecs = info?.durationSecs,
            height = videoHeight(info?.video),
        )
    }

    override suspend fun series() =
        mappedList("get_series", seriesFormat) { s ->
            val id = s.seriesId ?: return@mappedList null
            Series(id, s.categoryId, s.name ?: id, s.cover, yearOf(s.releaseDate), s.rating, unixMs(s.lastModified))
        }

    override suspend fun seriesDetail(id: String): SeriesDetail {
        val r = call("get_series_info", XSeriesInfo.serializer(), "series_id" to id)
        val info = r.info.asObjectOrNull()?.let { json.decodeFromJsonElement(XSeriesInfoInfo.serializer(), it) }
        // `episodes` is normally {"1":[…],"2":[…]} but may be a flat array or [] when empty.
        val groups: List<Pair<Int?, JsonElement>> = when (val e = r.episodes) {
            is JsonObject -> e.entries.map { (season, eps) -> season.toIntOrNull() to eps }
            is JsonArray -> listOf(null to e)
            else -> emptyList()
        }
        val episodes = groups.flatMap { (seasonKey, eps) ->
            (eps as? JsonArray).orEmpty().mapNotNull { el ->
                val ep = (el as? JsonObject)?.let { json.decodeFromJsonElement(XEpisode.serializer(), it) } ?: return@mapNotNull null
                val epId = ep.id ?: return@mapNotNull null
                val epInfo = ep.info.asObjectOrNull()?.let { json.decodeFromJsonElement(XEpisodeInfo.serializer(), it) }
                Episode(
                    remoteId = epId,
                    season = ep.season ?: seasonKey ?: 1,
                    number = ep.episodeNum ?: 0,
                    title = ep.title ?: "Episode ${ep.episodeNum ?: ""}".trim(),
                    plot = epInfo?.plot,
                    thumb = epInfo?.movieImage,
                    durationSecs = epInfo?.durationSecs,
                    streamUrl = streamUrl("series", "$epId.${ep.containerExtension ?: "mp4"}"),
                )
            }
        }.sortedWith(compareBy({ it.season }, { it.number }))
        val series = Series(
            remoteId = id,
            categoryRemoteId = info?.categoryId,
            name = info?.name ?: id,
            poster = info?.cover,
            year = yearOf(info?.releaseDate),
            rating = info?.rating,
        )
        // Providers sometimes repeat an episode id; duplicate list keys crash the detail screen.
        return SeriesDetail(series, firstUrl(info?.backdropPath), info?.plot, info?.genre, episodes.distinctBy { it.remoteId })
    }

    override fun epgUrls() = listOf(
        baseHttpUrl.newBuilder().addPathSegment("xmltv.php")
            .addQueryParameter("username", USER_TOKEN).addQueryParameter("password", PASS_TOKEN).build().toString()
    )
}
