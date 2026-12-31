package org.imdtv.iptvtv.data.repo

import androidx.room.withTransaction
import org.imdtv.iptvtv.data.db.ChannelFromProvider
import org.imdtv.iptvtv.data.db.MovieFromProvider
import org.imdtv.iptvtv.data.db.SeriesFromProvider
import org.imdtv.iptvtv.data.catalogue.detectCountry
import org.imdtv.iptvtv.data.catalogue.matchesLanguage
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.MovieEntity
import org.imdtv.iptvtv.data.db.SeriesEntity
import org.imdtv.iptvtv.data.model.Category
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.source.LibraryPage
import org.imdtv.iptvtv.data.source.PlaylistSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class SyncResult(
    val categories: Int,
    val channels: Int,
    val movies: Int,
    val series: Int,
    val newlyHidden: Int,
    /** Malformed source entries skipped (spec §7). */
    val skipped: Int = 0,
) {
    fun summary() = "$categories categories, $channels channels, $movies movies, $series series, $newlyHidden hidden, $skipped skipped."
}

/** Where a sync is, for the loading screen; only what the importer knows ([total] null = not known yet). */
sealed interface SyncStage {
    data object Connecting : SyncStage
    data class Loading(val kind: Kind, val done: Int? = null, val total: Int? = null) : SyncStage
    /** [items] null: this playlist doesn't load that kind. */
    data class Loaded(val kind: Kind, val items: Int?) : SyncStage
}

/**
 * Writes a source's catalogue into Room (spec §4.2/§4.3): upsert by (providerId, remoteId), keep user
 * fields, delete what disappeared (with its favourites/progress), hide new categories matching a hide rule.
 * Everything is fetched before any write, so a network failure leaves the cached catalogue untouched.
 */
class CatalogueSync(
    private val db: AppDatabase,
    private val now: () -> Long = System::currentTimeMillis,
    /** "Match TV language": the language new categories must have to start shown, or null when off. */
    private val keepLanguage: suspend () -> String? = { null },
    private val onSetupLiveReady: suspend (Long) -> Unit = {},
    /** Settings › Channels › Merge channels and Merge across, read at the end of each live sync. */
    private val mergeOptions: suspend () -> MergeOptions = { MergeOptions(on = false, across = false) },
) {
    companion object {
        /** remoteId of the synthetic per-kind category for items with no (known) category. */
        const val UNCATEGORISED = ""
    }


    /**
     * Kinds are fetched and written one after another to bound peak memory on low-RAM TV boxes.
     * Each kind is fully fetched before its transaction, so a failure keeps that kind's cached data.
     */
    /**
     * A kind [loads] says no to isn't fetched; it syncs as empty, which removes what was there. [loads] is asked again
     * at the end, so a kind switched off while this sync runs (before, during or after its turn) is removed too.
     */
    /** [since] (epoch ms): media servers fetch only what changed since then, per library, when nothing was removed there. */
    suspend fun sync(providerId: Long, source: PlaylistSource, loads: suspend (Kind) -> Boolean = { true }, onProgress: (String) -> Unit = {},
                     onKind: (Kind) -> Unit = {}, since: Long? = null, onStage: (SyncStage) -> Unit = {}): SyncResult {
        // The first answer from the provider (its categories; an M3U's whole file) is the connection.
        var connected = false
        val cleared = HashSet<Kind>()
        onStage(SyncStage.Connecting)
        suspend fun kind(k: Kind, categories: suspend () -> List<Category>, fetch: suspend (List<Category>) -> KindResult): KindResult {
            onKind(k)
            if (!loads(k)) { clear(providerId, k); cleared += k; onStage(SyncStage.Loaded(k, null)); return KindResult(0, 0, 0) }
            if (connected) onStage(SyncStage.Loading(k))
            val started = System.nanoTime()
            val incoming = categories()
            val cats = if (source is org.imdtv.iptvtv.data.source.XtreamSource &&
                db.categoryDao().byRemoteIds(providerId, k).any { it.remoteId == UNCATEGORISED && it.hidden } &&
                incoming.none { it.remoteId == UNCATEGORISED })
                incoming + Category(UNCATEGORISED, "Uncategorised", k) else incoming
            if (!connected) { connected = true; onStage(SyncStage.Loading(k)) }
            return fetch(cats).also {
                onStage(SyncStage.Loaded(k, it.items))
                android.util.Log.i("ValhallaCatalogue", "$k: ${it.items} items in ${(System.nanoTime() - started) / 1_000_000} ms")
            }
        }
        // English like the rest of the sync steps; counts tick per page / write chunk so a long sync visibly moves.
        fun n(i: Int) = "%,d".format(i)
        fun step(k: Kind, what: String, done: Int, total: Int?, savedSoFar: String) {
            onStage(SyncStage.Loading(k, done, total))
            onProgress("$what… ${n(done)}" + (total?.let { " of ${n(it)}" } ?: "") + (if (savedSoFar.isEmpty()) "" else " · $savedSoFar saved"))
        }
        val xtream = source as? org.imdtv.iptvtv.data.source.XtreamSource
        val phase = if (xtream != null) db.providerDao().get(providerId)?.setupPhase else null
        // Null means a complete catalogue. An empty set means no item request at all.
        suspend fun selection(k: Kind, cats: List<Category>): Set<String>? {
            if (phase != org.imdtv.iptvtv.data.db.SETUP_IMPORT && phase != org.imdtv.iptvtv.data.db.SETUP_CONFIGURED) return null
            val stored = db.categoryDao().byRemoteIds(providerId, k)
            if (stored.isEmpty()) return null
            val known = stored.associateBy { it.remoteId }
            val real = cats.mapTo(linkedSetOf()) { it.remoteId }.apply { remove(UNCATEGORISED) }
            if (real.isEmpty()) {
                if (known.keys.any { it.isNotEmpty() }) throw java.io.IOException("Missing Xtream category list")
                return if (stored.all { it.hidden }) emptySet() else null
            }
            val visibleCountries = stored.filterNot { it.hidden }.mapTo(HashSet()) { it.country }
            val restricted = stored.any { it.hidden }
            val chosen = cats.filter { cat ->
                known[cat.remoteId]?.let { !it.hidden } ?: (phase == org.imdtv.iptvtv.data.db.SETUP_CONFIGURED &&
                    (!restricted || detectCountry(cat.name) in visibleCountries))
            }.mapTo(linkedSetOf()) { it.remoteId }.apply { remove(UNCATEGORISED) }
            return if (chosen == real && known[UNCATEGORISED]?.hidden != true) null else chosen
        }
        fun skipped(cats: List<Category>, ids: Set<String>?) =
            if (ids == null) emptySet() else cats.mapTo(HashSet()) { it.remoteId } - ids
        onProgress("Downloading channels…")
        val live = kind(Kind.LIVE, source::liveCategories) { cats ->
            val ids = selection(Kind.LIVE, cats)
            syncLive(providerId, cats, ids?.let { xtream!!.selectedChannels(it) } ?: source.liveChannels(), skipped(cats, ids)) { d, t -> step(Kind.LIVE, "Saving channels", d, t, "") } }
        if (phase == org.imdtv.iptvtv.data.db.SETUP_IMPORT && live.items > 0) {
            try { onSetupLiveReady(providerId) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("Xtream", "Guide prefetch skipped: ${e.javaClass.simpleName}") }
        }
        val liveSaved = if (live.items > 0) "${n(live.items)} channels" else ""
        onProgress("Downloading movies…" + if (liveSaved.isEmpty()) "" else " · $liveSaved saved")
        val vod = kind(Kind.MOVIE, source::vodCategories) { cats ->
            val lib = if (bulkIptv(source)) null else byLibrary(cats, { db.movieDao().byCategory(providerId) }, since, { it.remoteId }, { d, t -> step(Kind.MOVIE, "Downloading movies", d, t, liveSaved) }) { c, s, f -> source.moviesIn(c, s, f) }
            val ids = selection(Kind.MOVIE, cats)
            syncMovies(providerId, cats, ids?.let { xtream!!.selectedMovies(it) } ?: lib?.items ?: source.movies(), lib?.keep.orEmpty() + skipped(cats, ids), ids != null) { d, t -> step(Kind.MOVIE, "Saving movies", d, t, liveSaved) }
        }
        val vodSaved = listOf(liveSaved, if (vod.items > 0) "${n(vod.items)} movies" else "").filter { it.isNotEmpty() }.joinToString(", ")
        onProgress("Downloading series…" + if (vodSaved.isEmpty()) "" else " · $vodSaved saved")
        val ser = kind(Kind.SERIES, source::seriesCategories) { cats ->
            val lib = if (bulkIptv(source)) null else byLibrary(cats, { db.seriesDao().byCategory(providerId) }, since, { it.remoteId }, { d, t -> step(Kind.SERIES, "Downloading series", d, t, vodSaved) }) { c, s, f -> source.seriesIn(c, s, f) }
            val ids = selection(Kind.SERIES, cats)
            syncSeries(providerId, cats, ids?.let { xtream!!.selectedSeries(it) } ?: lib?.items ?: source.series(), lib?.keep.orEmpty() + skipped(cats, ids), ids != null) { d, t -> step(Kind.SERIES, "Saving series", d, t, vodSaved) }
        }
        Kind.entries.forEach { if (it !in cleared && !loads(it)) clear(providerId, it) } // switched off mid-sync; cheap when already empty
        return SyncResult(
            categories = live.categories + vod.categories + ser.categories,
            channels = live.items, movies = vod.items, series = ser.items,
            newlyHidden = live.newlyHidden + vod.newlyHidden + ser.newlyHidden,
            skipped = if (connected) source.skipped() else 0,
        )
    }

    /** Xtream exposes category endpoints separately from the very large item catalogues.
     * Fetch all three lightweight lists before writing any; the ordinary import still handles unusual servers. */
    suspend fun discoverSetupCategories(providerId: Long, source: PlaylistSource, loads: (Kind) -> Boolean): Boolean {
        val categories = buildMap {
            if (loads(Kind.LIVE)) put(Kind.LIVE, source.liveCategories())
            if (loads(Kind.MOVIE)) put(Kind.MOVIE, source.vodCategories())
            if (loads(Kind.SERIES)) put(Kind.SERIES, source.seriesCategories())
        }
        // Empty endpoints may mean an incompatible server; use the normal importer in that case.
        if (categories.values.none { it.isNotEmpty() }) return false
        db.withTransaction {
            for ((kind, list) in categories) {
                val choices = (list + Category(UNCATEGORISED, "Uncategorised", kind)).distinctBy { it.remoteId }
                syncCategories(providerId, kind, choices)
            }
        }
        return true
    }

    /** Removes one kind of [providerId]'s catalogue (with its favourites/progress) without fetching anything. */
    suspend fun clear(providerId: Long, kind: Kind) {
        when (kind) {
            Kind.LIVE -> syncLive(providerId, emptyList(), emptyList())
            Kind.MOVIE -> syncMovies(providerId, emptyList(), emptyList())
            Kind.SERIES -> syncSeries(providerId, emptyList(), emptyList())
        }
    }

    /** Items with no category, or one the provider didn't list, go to a synthetic "Uncategorised" category. */
    private fun withUncategorised(cats: List<Category>, kind: Kind, itemCats: Sequence<String?>): Pair<List<Category>, (String?) -> String> {
        val known = cats.mapTo(HashSet()) { it.remoteId }
        val resolve = { r: String? -> if (r != null && r in known) r else UNCATEGORISED }
        val needed = itemCats.any { it == null || it !in known }
        return (if (needed) cats + Category(UNCATEGORISED, "Uncategorised", kind) else cats) to resolve
    }

    // These sources have bulk endpoints, not per-library pages. Do not start a coroutine for every category
    // just to receive null from the default moviesIn/seriesIn methods.
    private fun bulkIptv(source: PlaylistSource) = source is org.imdtv.iptvtv.data.source.XtreamSource ||
        source is org.imdtv.iptvtv.data.source.M3uSource || source is org.imdtv.iptvtv.data.source.StalkerSource

    private data class KindResult(val categories: Int, val items: Int, val newlyHidden: Int)
    private class Library<T>(val items: List<T>, val keep: Set<String>)

    /**
     * A media server's titles library by library (null when [cats] is empty or the source can't). With [since], a library
     * whose new titles plus the ones stored add up to its total had nothing removed: only its changes come back and its stored
     * titles stay ([Library.keep]); otherwise it's fetched whole. [progress] gets (titles so far, total when every library told).
     */
    private suspend fun <T> byLibrary(cats: List<Category>, stored: suspend () -> List<org.imdtv.iptvtv.data.db.CategoryItem>, since: Long?,
        id: (T) -> String, progress: (Int, Int?) -> Unit, fetch: suspend (String, Long?, (Int, Int?) -> Unit) -> LibraryPage<T>?): Library<T>? = coroutineScope {
        if (cats.isEmpty()) return@coroutineScope null
        val have = if (since == null) emptyMap() else stored().groupBy({ it.cat }, { it.remoteId }).mapValues { it.value.toHashSet() }
        val counts = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Int?>>()
        fun report(c: String): (Int, Int?) -> Unit = { done, total ->
            counts[c] = done to total
            val v = counts.values.toList()
            progress(v.sumOf { it.first }, if (v.size == cats.size && v.all { it.second != null }) v.sumOf { it.second!! } else null)
        }
        val libs = cats.map { c -> async {
            val p = fetch(c.remoteId, since, report(c.remoteId)) ?: return@async null
            val mine = have[c.remoteId].orEmpty()
            when {
                !p.changesOnly -> Library(p.items, emptySet())
                mine.size + p.items.count { id(it) !in mine } == p.total -> Library(p.items, setOf(c.remoteId))
                else -> Library(fetch(c.remoteId, null, report(c.remoteId))!!.items, emptySet()) // something was removed: the whole library
            }
        } }.awaitAll()
        if (libs.any { it == null }) null else Library(libs.flatMap { it!!.items }, libs.flatMapTo(HashSet()) { it!!.keep })
    }
    private data class CatResult(val idByRemote: Map<String, Long>, val newlyHidden: Int)

    private suspend fun syncCategories(providerId: Long, kind: Kind, incoming: List<Category>): CatResult {
        val dao = db.categoryDao()
        val hideRules = db.ruleDao().hideRules(providerId, kind).mapNotNull {
            runCatching { Regex(it.regex, RegexOption.IGNORE_CASE) }.getOrNull()
        }
        val existing = dao.byRemoteIds(providerId, kind).associateBy { it.remoteId }
        val language = keepLanguage()
        val phase = db.providerDao().get(providerId)?.setupPhase
        val setupImport = phase == org.imdtv.iptvtv.data.db.SETUP_IMPORT
        val restricted = phase == org.imdtv.iptvtv.data.db.SETUP_CONFIGURED && existing.values.any { it.hidden }
        val visibleCountries = if (restricted) existing.values.filter { !it.hidden }.mapTo(HashSet()) { it.country } else emptySet()
        var nextOrder = (existing.values.maxOfOrNull { it.sortOrder } ?: -1) + 1
        var newlyHidden = 0
        val unique = incoming.distinctBy { it.remoteId }
        val rows = unique.map { c ->
            existing[c.remoteId]?.let { e ->
                val country = detectCountry(c.name)
                // Newly detected as another language (a country added to the list, a renamed category): hide it like a new one.
                // A category whose detection didn't change keeps the user's own Shown/Hidden choice.
                val nowForeign = language != null && country != e.country && !e.hidden && matchesLanguage(e.country, language) && !matchesLanguage(country, language)
                if (nowForeign) newlyHidden++
                e.copy(name = c.name, country = country, hidden = e.hidden || nowForeign)
            } ?: run {
                val country = detectCountry(c.name)
                val hidden = (setupImport && existing.isNotEmpty()) || (restricted && country !in visibleCountries) || hideRules.any { it.containsMatchIn(c.name) } || (language != null && !matchesLanguage(country, language))
                if (hidden) newlyHidden++
                CategoryEntity(providerId = providerId, kind = kind, remoteId = c.remoteId, name = c.name,
                    sortOrder = nextOrder++, hidden = hidden, country = country)
            }
        }
        val changed = rows.filter { existing[it.remoteId] != it }
        if (changed.isNotEmpty()) dao.upsert(changed)
        val keys = unique.mapTo(HashSet()) { it.remoteId }
        val removed = existing.keys.any { it !in keys }
        if (removed) dao.deleteMissing(providerId, kind, keys.toList())
        val ids = if (changed.isEmpty() && !removed) existing else dao.byRemoteIds(providerId, kind).associateBy { it.remoteId }
        return CatResult(ids.mapValues { it.value.id }, newlyHidden)
    }

    // No transaction around a whole kind (46k channels, 185k movies): new rows go in chunks, rows the provider changed
    // get a provider-columns-only update, unchanged rows aren't written at all, so user writes never wait long.
    /** New provider rows only, inside the caller's Room transaction. Reuse a statement shape
     * per full page and stay below the 999 bind limit on older Android TV devices.
     * Existing rows continue through Room's provider-only updates to preserve user edits.
     */
    private fun <T> insertFresh(table: String, columns: String, rows: List<T>, values: (T) -> Array<Any?>) {
        if (rows.isEmpty()) return
        val width = columns.count { it == ',' } + 1
        val page = 900 / width
        val tuple = List(width) { "?" }.joinToString(",", "(", ")")
        val sql = "INSERT INTO $table ($columns) VALUES "
        val full = sql + List(page) { tuple }.joinToString(",")
        val connection = db.openHelper.writableDatabase
        for (start in rows.indices step page) {
            val size = minOf(page, rows.size - start)
            val args = arrayOfNulls<Any>(size * width)
            repeat(size) { i -> values(rows[start + i]).copyInto(args, i * width) }
            connection.execSQL(if (size == page) full else sql + List(size) { tuple }.joinToString(","), args)
        }
    }

    private suspend fun syncLive(providerId: Long, cats: List<Category>, channels: List<org.imdtv.iptvtv.data.model.Channel>, keepCats: Set<String> = emptySet(), saved: (Int, Int) -> Unit = { _, _ -> }): KindResult {
        val unique = channels.distinctBy { it.remoteId }
        val (allCats, resolve) = withUncategorised(cats, Kind.LIVE, unique.asSequence().map { it.categoryRemoteId })
        val c = db.withTransaction { syncCategories(providerId, Kind.LIVE, allCats) }
        val dao = db.channelDao()
        val existing = dao.syncRows(providerId).associateBy { it.remoteId }
        // Keep only one batch of new/changed entities alive, rather than a second full catalogue.
        for (from in unique.indices step WRITE_CHUNK) {
            currentCoroutineContext().ensureActive()
            val to = minOf(from + WRITE_CHUNK, unique.size)
            val fresh = ArrayList<ChannelEntity>()
            val changed = ArrayList<ChannelFromProvider>()
            unique.subList(from, to).forEach { ch ->
                val catId = c.idByRemote[resolve(ch.categoryRemoteId)]
                val old = existing[ch.remoteId]?.row
                if (old == null) fresh += ChannelEntity(providerId = providerId, categoryId = catId, remoteId = ch.remoteId, name = ch.name,
                    logo = ch.logo, number = ch.number, tvgId = ch.tvgId, streamUrl = ch.streamUrl, drmType = ch.drm?.type, drmKey = ch.drm?.key, archiveDays = ch.archiveDays, catchupSource = ch.catchupSource)
                else ChannelFromProvider(old.id, ch.name, ch.logo, ch.number, ch.tvgId, ch.streamUrl, catId, ch.drm?.type, ch.drm?.key, ch.archiveDays, ch.catchupSource).let { n ->
                    if (n != old) changed += n
                }
            }
            if (fresh.isNotEmpty() || changed.isNotEmpty()) db.withTransaction {
                insertFresh("channel", "providerId,categoryId,remoteId,name,logo,number,tvgId,streamUrl,drmType,drmKey,archiveDays,catchupSource,hidden", fresh) {
                    arrayOf(it.providerId, it.categoryId, it.remoteId, it.name, it.logo, it.number, it.tvgId,
                        it.streamUrl, it.drmType, it.drmKey, it.archiveDays, it.catchupSource, 0)
                }
                if (changed.isNotEmpty()) dao.updateFromProvider(changed)
            }
            saved(to, unique.size)
        }
        val keep = unique.mapTo(HashSet()) { it.remoteId }
        val keepIds = keepCats.mapNotNullTo(HashSet()) { c.idByRemote[it] }
        existing.values.filter { it.remoteId !in keep && it.row.categoryId !in keepIds }.map { it.row.id }.chunked(SQL_DELETE_CHUNK).forEach { ids ->
            db.withTransaction { dao.unmergeFrom(ids); dao.deleteIds(ids); db.favouriteDao().deleteForItems(providerId, Kind.LIVE, ids) }
        }
        ChannelMerge.applyAuto(db, providerId, mergeOptions()) // new duplicates join, gone ones leave
        return KindResult(c.idByRemote.size, unique.size, c.newlyHidden)
    }

    /** [keepCats]: categories whose stored titles not in [movies] stay (only their changes were fetched). */
    private suspend fun syncMovies(providerId: Long, cats: List<Category>, movies: List<org.imdtv.iptvtv.data.model.Movie>, keepCats: Set<String> = emptySet(), scoped: Boolean = false,
                                   saved: (Int, Int) -> Unit = { _, _ -> }): KindResult {
        val unique = movies.distinctBy { it.remoteId }
        val (allCats, resolve) = withUncategorised(cats, Kind.MOVIE, unique.asSequence().map { it.categoryRemoteId })
        val c = db.withTransaction { syncCategories(providerId, Kind.MOVIE, allCats) }
        val dao = db.movieDao()
        val existing = dao.syncRows(providerId).associateBy { it.remoteId }
        val t = now()
        // Keep only one batch of new/changed entities alive, rather than a second full catalogue.
        for (from in unique.indices step WRITE_CHUNK) {
            currentCoroutineContext().ensureActive()
            val to = minOf(from + WRITE_CHUNK, unique.size)
            val fresh = ArrayList<MovieEntity>()
            val changed = ArrayList<MovieFromProvider>()
            unique.subList(from, to).forEach { m ->
                val catId = c.idByRemote[resolve(m.categoryRemoteId)]
                val old = existing[m.remoteId]?.row
                if (old == null) fresh += MovieEntity(providerId = providerId, categoryId = catId, remoteId = m.remoteId, name = m.name,
                    poster = m.poster, year = m.year, rating = m.rating, streamUrl = m.streamUrl, addedAt = m.added ?: t)
                // The provider's date replaces when the app first saw it (all items of a fresh install share that).
                else MovieFromProvider(old.id, m.name, m.poster, m.year, m.rating, m.streamUrl, catId, m.added ?: old.addedAt).let { n ->
                    if (n != old) changed += n
                }
            }
            if (fresh.isNotEmpty() || changed.isNotEmpty()) db.withTransaction {
                insertFresh("movie", "providerId,categoryId,remoteId,name,poster,year,rating,streamUrl,addedAt", fresh) {
                    arrayOf(it.providerId, it.categoryId, it.remoteId, it.name, it.poster, it.year, it.rating, it.streamUrl, it.addedAt)
                }
                if (changed.isNotEmpty()) dao.updateFromProvider(changed)
            }
            saved(to, unique.size)
        }
        val keep = unique.mapTo(HashSet()) { it.remoteId }
        val keepIds = keepCats.mapNotNullTo(HashSet()) { c.idByRemote[it] }
        val kept = existing.values.count { it.remoteId !in keep && it.row.categoryId in keepIds }
        existing.values.filter { it.remoteId !in keep && it.row.categoryId !in keepIds }.map { it.row.id }.chunked(SQL_DELETE_CHUNK).forEach { ids ->
            db.withTransaction {
                dao.deleteIds(ids)
                db.favouriteDao().deleteForItems(providerId, Kind.MOVIE, ids)
                db.progressDao().deleteForItems(providerId, Kind.MOVIE, ids)
            }
        }
        return KindResult(c.idByRemote.size, unique.size + (if (scoped) 0 else kept), c.newlyHidden)
    }

    private suspend fun syncSeries(providerId: Long, cats: List<Category>, series: List<org.imdtv.iptvtv.data.model.Series>, keepCats: Set<String> = emptySet(), scoped: Boolean = false,
                                   saved: (Int, Int) -> Unit = { _, _ -> }): KindResult {
        val unique = series.distinctBy { it.remoteId }
        val (allCats, resolve) = withUncategorised(cats, Kind.SERIES, unique.asSequence().map { it.categoryRemoteId })
        val c = db.withTransaction { syncCategories(providerId, Kind.SERIES, allCats) }
        val dao = db.seriesDao()
        val existing = dao.syncRows(providerId).associateBy { it.remoteId }
        val t = now()
        // Keep only one batch of new/changed entities alive, rather than a second full catalogue.
        for (from in unique.indices step WRITE_CHUNK) {
            currentCoroutineContext().ensureActive()
            val to = minOf(from + WRITE_CHUNK, unique.size)
            val fresh = ArrayList<SeriesEntity>()
            val changed = ArrayList<SeriesFromProvider>()
            unique.subList(from, to).forEach { s ->
                val catId = c.idByRemote[resolve(s.categoryRemoteId)]
                val old = existing[s.remoteId]?.row
                if (old == null) fresh += SeriesEntity(providerId = providerId, categoryId = catId, remoteId = s.remoteId, name = s.name,
                    poster = s.poster, year = s.year, rating = s.rating, addedAt = s.added ?: t)
                else SeriesFromProvider(old.id, s.name, s.poster, s.year, s.rating, catId, s.added ?: old.addedAt).let { n ->
                    if (n != old) changed += n
                }
            }
            if (fresh.isNotEmpty() || changed.isNotEmpty()) db.withTransaction {
                insertFresh("series", "providerId,categoryId,remoteId,name,poster,year,rating,addedAt", fresh) {
                    arrayOf(it.providerId, it.categoryId, it.remoteId, it.name, it.poster, it.year, it.rating, it.addedAt)
                }
                if (changed.isNotEmpty()) dao.updateFromProvider(changed)
            }
            saved(to, unique.size)
        }
        val keep = unique.mapTo(HashSet()) { it.remoteId }
        val keepIds = keepCats.mapNotNullTo(HashSet()) { c.idByRemote[it] }
        val kept = existing.values.count { it.remoteId !in keep && it.row.categoryId in keepIds }
        existing.values.filter { it.remoteId !in keep && it.row.categoryId !in keepIds }.map { it.row.id }.chunked(SQL_DELETE_CHUNK).forEach { ids ->
            db.withTransaction {
                dao.deleteIds(ids)
                db.favouriteDao().deleteForItems(providerId, Kind.SERIES, ids)
                db.progressDao().deleteForItems(providerId, Kind.SERIES, ids) // series progress rows are keyed by the series id
            }
        }
        return KindResult(c.idByRemote.size, unique.size + (if (scoped) 0 else kept), c.newlyHidden)
    }
}

private const val WRITE_CHUNK = 2_000
private const val SQL_DELETE_CHUNK = 900 // SQLite's bound-variable limit
