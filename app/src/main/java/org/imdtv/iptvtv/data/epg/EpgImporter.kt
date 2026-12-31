package org.imdtv.iptvtv.data.epg

import org.imdtv.iptvtv.data.security.withLogin
import org.imdtv.iptvtv.data.db.login

import android.util.Log
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import okio.Buffer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.EpgChannelEntity
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.ProgrammeEntity
import okio.buffer
import okio.sink
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Runs [block], twice more after a momentary network failure (a DNS miss, "Unable to resolve host epgshare01.online" and fine
 * seconds later; a refused or timed-out connection). Temporary gateway failures are also retried.
 */
private class EpgTransientHttpError(code: Int) : IOException("EPG request failed: HTTP $code")

suspend fun <T> retryNetwork(what: String, waits: List<Long> = listOf(2_000L, 5_000L), block: suspend () -> T): T {
    for (wait in waits) {
        try { return block() } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (e !is EpgTransientHttpError && e !is java.net.UnknownHostException && e !is java.net.SocketException && e !is java.net.SocketTimeoutException && e !is javax.net.ssl.SSLException) throw e
            Log.w(EpgImporter.TAG, "$what: ${e.javaClass.simpleName}, retrying in ${wait / 1000} s")
            kotlinx.coroutines.delay(wait)
        }
    }
    return block()
}

/**
 * Downloads one XMLTV source and replaces its channels and programmes in a single transaction,
 * so a failed or truncated download leaves the previous guide intact. Streams end to end.
 */
class EpgImporter(
    private val db: AppDatabase,
    private val http: OkHttpClient,
    private val parser: XmltvParser,
    private val now: () -> Long = System::currentTimeMillis,
    /** Test seam: receives each programme batch. Defaults to inserting it. */
    programmeSink: ((List<ProgrammeEntity>) -> Unit)? = null,
    /** Given a source's playlist, which of the guide's channels (id → name) may be shown ([EpgMatcher.wanted]); null = all. */
    private val wanted: (suspend (Long) -> (List<Pair<String, String>>) -> Set<String>)? = null,
) {
    private val sink: (List<ProgrammeEntity>) -> Unit = programmeSink ?: { db.programmeDao().insertAllBlocking(it) }

    // Some Xtream panels build a very large guide on demand before sending even the first byte.
    // Keep the normal timeout for community EPGs and other sources; cap the entire Xtream transfer.
    private val xtreamHttp by lazy {
        http.newBuilder().readTimeout(180, TimeUnit.SECONDS).callTimeout(15, TimeUnit.MINUTES).build()
    }

    // Downloads may overlap, but only one directory, parser and programme batch may occupy RAM.
    private val saveGate = kotlinx.coroutines.sync.Mutex()

    private class Pending(
        val source: EpgSourceEntity,
        val provider: org.imdtv.iptvtv.data.db.ProviderEntity,
        val file: File,
        val result: kotlinx.coroutines.Deferred<Boolean>,
    ) {
        fun discard() {
            result.cancel()
            result.invokeOnCompletion { file.delete() }
        }
    }

    private var pending: Pending? = null

    /** First setup only. Overlap the server's XMLTV preparation with VOD transfer.
     * Parsing and writes still run under the normal worker's memory and database gates.
     */
    suspend fun prefetch(source: EpgSourceEntity, scope: kotlinx.coroutines.CoroutineScope) {
        val provider = db.providerDao().get(source.providerId) ?: return
        val file = File.createTempFile("epg-warm-", ".xml")
        val task = scope.async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                download(source, file, {})
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                file.delete()
                false
            }
        }
        val slot = Pending(source, provider.copy(lastSync = null, setupPhase = 0), file, task)
        synchronized(this) {
            pending?.discard()
            pending = slot
        }
        task.start()
        scope.launch {
            try {
                task.join()
                kotlinx.coroutines.delay(600_000L)
            } finally {
                synchronized(this@EpgImporter) {
                    if (pending === slot) {
                        pending = null
                        slot.discard()
                    }
                }
            }
        }
    }

    private suspend fun download(source: EpgSourceEntity, file: File, onDownloading: suspend (Long) -> Unit) {
        val context = currentCoroutineContext()
        val provider = db.providerDao().get(source.providerId)
        val url = withLogin(source.url, provider?.login())
        // The playlist's own user agent on its own server only; no-cache: a cache in between may hold an old guide (#76, not proven).
        val agent = provider?.userAgent?.takeIf { hostOf(source.url) == hostOf(provider.url) }
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").apply { agent?.let { header("User-Agent", it) } }.build()
        val xtream = isXtreamXmltvUrl(source.url)
        val client = if (xtream) xtreamHttp else http
        // Avoid three long attempts at a panel that is already struggling to build its guide.
        val waits = if (xtream) listOf(2_000L) else listOf(2_000L, 5_000L)
        // A panel waiting for headers must never occupy the single guide-processing thread.
        withContext(Dispatchers.IO) {
            retryNetwork(logUrl(source.url), waits) {
                context.ensureActive()
                onDownloading(0L)
                client.newCall(request).withCancellableResponse { resp ->
                    if (resp.code in listOf(408, 500, 502, 503, 504)) throw EpgTransientHttpError(resp.code)
                    if (!resp.isSuccessful) throw IOException("EPG request failed: HTTP ${resp.code} ${resp.message}")
                    // For Send logs (#76): an old guide, from the provider or a cache on the way?
                    Log.i(TAG, "Guide answer ${logUrl(source.url)}: agent ${if (agent == null) "default" else "playlist's"}, " +
                        listOf("Date", "Last-Modified", "Age", "Cache-Control", "CF-Cache-Status", "Server").mapNotNull { h -> resp.header(h)?.let { "$h: $it" } }.joinToString("; "))
                    val input = resp.body?.source() ?: throw IOException("EPG returned no response body")
                    file.sink().buffer().use { output ->
                        val buffer = Buffer()
                        var bytes = 0L
                        var lastReport = System.nanoTime()
                        while (true) {
                            context.ensureActive()
                            val count = input.read(buffer, 64 * 1024L)
                            if (count < 0) break
                            output.write(buffer, count)
                            bytes += count
                            val clock = System.nanoTime()
                            if (clock - lastReport >= 2_000_000_000L) {
                                onDownloading(bytes)
                                lastReport = clock
                            }
                        }
                        onDownloading(bytes)
                    }
                }
            }
        }
    }

    /** Returns the number of programmes stored. */
    suspend fun import(source: EpgSourceEntity, daysToKeep: Int, pastDays: Int, batchSize: Int = 2000, /** Keep catch-up channels' programmes as far back as their archive goes (#75). */ catchUp: Boolean = false,
               /** Reuse one visible-channel snapshot during a provider's multi-source refresh. */ wantedForRun: ((List<Pair<String, String>>) -> Set<String>)? = null,
               /** Throttled byte count during the transfer, for useful progress on large guides. */ onDownloading: suspend (Long) -> Unit = {},
               /** Called once the file is downloaded, before it is read and saved (#162's progress). */ onSaving: suspend () -> Unit = {}): Int =
        withContext(GuideWork) {
            val context = currentCoroutineContext()
            val t = now()
            val from = t - pastDays * DAY
            val to = t + daysToKeep * DAY
            // Spool to a temp file first so the DB write lock is never held during network I/O.
            val file = File.createTempFile("epg-${source.id}-", ".xml")
            try {
                val cached = synchronized(this@EpgImporter) {
                    pending?.takeIf { it.source.id == source.id }?.also { pending = null }
                }
                val usable = cached != null && cached.source.url == source.url &&
                    cached.provider == db.providerDao().get(source.providerId)?.let { it.copy(lastSync = null, setupPhase = 0) }
                if (cached != null && !usable) cached.discard()
                val reused = if (cached == null || !usable) false else try {
                    cached.result.await() && cached.file.renameTo(file)
                } finally {
                    cached.discard()
                }
                if (reused) onDownloading(file.length()) else download(source, file, onDownloading)
                Log.i(TAG, "Downloaded ${logUrl(source.url)}: ${file.length() / 1024} KB in ${now() - t} ms")
                saveGate.withLock {
                    onSaving()
                    // The generation from the database: a caller's copy of the source may be older than the last import.
                    val shown = db.epgDao().source(source.id)?.gen ?: return@withLock 0
                    val archive = if (!catchUp) emptyMap() else db.epgDao().archiveDays(source.id).associate { it.id to t - minOf(it.days, MAX_ARCHIVE_DAYS) * DAY }
                    val choose = wantedForRun ?: wanted?.invoke(source.providerId)
                    // Most XMLTV feeds declare all channels first. Avoid scanning every programme twice.
                    // Retry locally for irregular feeds; the unpublished generation is cleared by importFile.
                    if (wantedForRun != null && isXtreamXmltvUrl(source.url)) {
                        try {
                            return@withLock importFile(source, shown, file, from, to, t, batchSize, archive, choose) { context.ensureActive() }
                        } catch (_: NeedsDirectory) {
                            Log.i(TAG, "Non-standard XMLTV order, indexing the downloaded file")
                        }
                    }
                    // Read the complete directory first, so a massive feed never falls back to storing all channels.
                    val directory = if (choose != null) channelDirectory(source.id, file) { context.ensureActive() } else null
                    importFile(source, shown, file, from, to, t, batchSize, archive, choose, directory) { context.ensureActive() }
                }
            } finally {
                file.delete()
            }
        }

    /** A lightweight first pass: collect every channel ID/name, without decoding programme bodies.
     * Add ID-only entries when a panel omits the corresponding channel declaration. */
    private fun channelDirectory(sourceId: Long, file: File, checkActive: () -> Unit): List<EpgChannelEntity> {
        val channels = LinkedHashMap<Pair<String, String>, EpgChannelEntity>()
        val programmeIds = LinkedHashSet<String>()
        maybeGunzip(file.inputStream()).use { body ->
            parser.scanDirectory(body, onChannel = { c ->
                checkActive()
                c.displayNames.distinct().ifEmpty { listOf(c.id) }.forEach { n ->
                    channels[c.id to n] = EpgChannelEntity(sourceId, c.id, n, simpleNormalise(n), c.icon)
                }
            }, onProgrammeId = { channel ->
                checkActive()
                programmeIds += channel
            })
        }
        val declared = channels.values.mapTo(HashSet()) { it.xmltvId }
        for (id in programmeIds) if (id !in declared) {
            channels[id to id] = EpgChannelEntity(sourceId, id, id, simpleNormalise(id), null)
        }
        return channels.values.toList()
    }

    /**
     * Writes the next programme generation in [batchSize] batches, each its own short transaction, then switches the
     * source to it in one tiny transaction and drops the old one in small deletes: user writes (favourites, hides…)
     * never wait behind a whole import, and the guide never shows a half-imported source.
     */
    private class NeedsDirectory : Exception()

    private fun importFile(source: EpgSourceEntity, shown: Int, file: File, from: Long, to: Long, t: Long, batchSize: Int, archiveFrom: Map<String, Long>,
                           wanted: ((List<Pair<String, String>>) -> Set<String>)? = null,
                           directory: List<EpgChannelEntity>? = null, checkActive: () -> Unit): Int =
        maybeGunzip(file.inputStream()).use { body ->
            val started = System.currentTimeMillis()
            val gen = shown + 1
            dropOtherGens(source.id, shown, checkActive) // leftovers of an import that failed half-way
            var stored = 0
            var latest = 0L
            val batch = ArrayList<ProgrammeEntity>(batchSize)
            val channels = ArrayList<EpgChannelEntity>() // a few thousand at most: written with the switch
            if (directory != null) channels.addAll(directory)
            var keep: Set<String>? = directory?.let { rows -> wanted?.invoke(rows.map { it.xmltvId to it.displayName }) }
            if (directory != null) Log.i(TAG, "${logUrl(source.url)}: keeping programmes for ${keep?.size ?: directory.size} of ${directory.distinctBy { it.xmltvId }.size} channels")
            val genres = HashMap<String, IntArray>() // per channel, its programmes by Genre
            val known = HashMap<List<String>, org.imdtv.iptvtv.data.repo.Genre?>() // a guide repeats a few hundred sets of categories
            val declared = HashSet<String>()
            val skipped = parser.parseSelected(
                body,
                onChannel = channel@{ c ->
                    checkActive()
                    if (directory != null) return@channel
                    if (keep != null) throw NeedsDirectory()
                    if (wanted != null) declared += c.id
                    // A channel with no display-name is still matchable by id.
                    c.displayNames.distinct().ifEmpty { listOf(c.id) }.forEach { n ->
                        channels += EpgChannelEntity(source.id, c.id, n, simpleNormalise(n), c.icon)
                    }
                },
                acceptChannel = { channel ->
                    checkActive()
                    if (directory == null && wanted != null) {
                        if (channel !in declared) throw NeedsDirectory()
                        if (keep == null) keep = wanted(channels.map { it.xmltvId to it.displayName })
                    }
                    keep?.contains(channel) != false
                },
                acceptProgramme = { channel, start, stop ->
                    checkActive()
                    if (stop > latest) latest = stop
                    stop >= minOf(from, archiveFrom[channel] ?: from) && start <= to
                },
                onProgramme = { p ->
                    if (p.categories.isNotEmpty()) known.getOrPut(p.categories) { org.imdtv.iptvtv.data.repo.programmeGenre(p.categories) }
                        ?.let { genres.getOrPut(p.channelId) { IntArray(org.imdtv.iptvtv.data.repo.Genre.entries.size) }[it.ordinal]++ }
                    batch += ProgrammeEntity(
                        sourceId = source.id, epgChannelKey = ProgrammeEntity.key(source.id, p.channelId),
                        start = p.start, stop = p.stop, title = p.title, desc = p.desc,
                        episodeNum = p.episodeNum, icon = p.icon, gen = gen, ageRating = p.ageRating,
                    )
                    if (batch.size >= batchSize) { sink(ArrayList(batch)); stored += batch.size; batch.clear() }
                },
            )
            checkActive()
            if (batch.isNotEmpty()) { sink(ArrayList(batch)); stored += batch.size }
            // Never replace a still-useful guide with a valid-looking but empty/outdated provider response.
            if (stored == 0 && db.programmeDao().hasUpcomingForGeneration(source.id, shown, t)) {
                throw IOException("EPG contains no programmes in the selected period; previous guide kept")
            }
            db.runInTransaction {
                db.epgDao().deleteChannelsBlocking(source.id)
                channels.map { c -> genres[c.xmltvId]?.let { c.copy(genre = org.imdtv.iptvtv.data.repo.mainGenre(it)?.name) } ?: c }.chunked(batchSize).forEach { db.epgDao().insertChannelsBlocking(it) }
                db.epgDao().setGenBlocking(source.id, gen, t)
            }
            dropOtherGens(source.id, gen, checkActive)
            Log.i(TAG, "Imported ${logUrl(source.url)}: $stored programmes, $skipped skipped in ${System.currentTimeMillis() - started} ms, " +
                "selected guide runs to ${if (latest == 0L) "-" else java.time.Instant.ofEpochMilli(latest)}")
            stored
        }

    private fun dropOtherGens(sourceId: Long, keep: Int, checkActive: () -> Unit) {
        do { checkActive() } while (db.programmeDao().deleteOtherGensBlocking(sourceId, keep, 5_000) > 0)
    }

    companion object {
        const val TAG = "IptvEpg"
        /** Xtream EPG URLs carry the username and password in the query. */
        fun logUrl(url: String) = url.substringBefore('?')
        private fun hostOf(url: String) = runCatching { java.net.URI(url).host }.getOrNull()
        private const val MAX_ARCHIVE_DAYS = 7
        private const val DAY = 86_400_000L

        /** Gzip is detected by magic bytes, not by URL or headers. */
        internal fun maybeGunzip(input: InputStream): InputStream {
            val buffered = BufferedInputStream(input, 64 * 1024)
            buffered.mark(2)
            val b1 = buffered.read()
            val b2 = buffered.read()
            buffered.reset()
            return if (b1 == 0x1F && b2 == 0x8B) BufferedInputStream(GZIPInputStream(buffered, 64 * 1024)) else buffered
        }

        /** Rule-free normalisation stored on `epg_channel`; EpgMatcher applies the provider's rules itself. */
        internal fun simpleNormalise(name: String) = name.lowercase().replace(WHITESPACE, " ").trim()
        private val WHITESPACE = Regex("""[\s\p{Z}]+""")
    }
}

/** Xtream's provider XMLTV endpoint, regardless of host, port, HTTP(S), or encoded login parameters. */
internal fun isXtreamXmltvUrl(url: String): Boolean =
    url.toHttpUrlOrNull()?.pathSegments?.lastOrNull()?.equals("xmltv.php", ignoreCase = true) == true
