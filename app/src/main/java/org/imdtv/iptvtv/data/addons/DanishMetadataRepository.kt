package org.imdtv.iptvtv.data.addons

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One small, disposable, title-keyed cache for all VOD screens. UI does not wait on I/O or metadata requests. */
class DanishMetadataRepository(
    private val cacheDir: File,
    private val fetchTitle: suspend (String, Boolean, String, Int?) -> DanishVodMetadata?,
    private val fetchEpisode: suspend (String, Long, Int, Int, String?) -> String?,
    private val now: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = 160,
    private val maxBytes: Long = 1_048_576,
) {
    @Serializable private data class Entry(val saved: Long, val metadata: DanishVodMetadata?)
    private val json = Json { ignoreUnknownKeys = true }
    private val gate = Mutex()
    private var rejectedKey: String? = null
    private var retryAt = 0L

    suspend fun title(apiKey: String, series: Boolean, name: String, year: Int?, settleMs: Long = 300): DanishVodMetadata? {
        val key = tmdbKey(series, name, year) ?: return null
        return lookup(apiKey, "title|$key", settleMs) { fetchTitle(apiKey, series, name, year) }
    }

    suspend fun episode(apiKey: String, seriesId: Long, season: Int, episode: Int, language: String?, settleMs: Long = 300): String? =
        lookup(apiKey, "episode|$seriesId|$season|$episode", settleMs) {
            fetchEpisode(apiKey, seriesId, season, episode, language)?.let { DanishVodMetadata(it, null) }
        }?.overview

    private suspend fun lookup(apiKey: String, key: String, settleMs: Long, fetch: suspend () -> DanishVodMetadata?): DanishVodMetadata? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext null
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(cacheDir, "$digest.json")
        // A cache hit needs no focus debounce or network gate. Even cache I/O stays off Main.
        read(file)?.let { return@withContext it.metadata }
        if (settleMs > 0) delay(settleMs) // a fast scroll does not queue a request per poster
        gate.withLock {
            read(file)?.let { return@withLock it.metadata }
            if (apiKey == rejectedKey || now() < retryAt) return@withLock null
            val result = try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is TmdbRefused && e.status == TmdbStatus.REFUSED) rejectedKey = apiKey
                else retryAt = now() + if (e is TmdbRefused && e.status == TmdbStatus.BUSY) 30_000L else 4_000L
                return@withLock null // temporary errors are never cached
            }
            write(file, Entry(now(), result))
            result
        }
    }

    private fun read(file: File): Entry? = runCatching {
        if (!file.isFile || file.length() > MAX_ENTRY_BYTES) return null
        val entry = json.decodeFromString(Entry.serializer(), file.readText())
        val age = now() - entry.saved
        if (age !in 0L until (if (entry.metadata != null) HIT_MS else MISS_MS)) return null
        file.setLastModified(now())
        entry
    }.getOrNull()

    private fun write(file: File, entry: Entry) {
        // Cache storage is optional; a full disk or OS eviction must never break VOD browsing.
        runCatching {
            val encoded = json.encodeToString(Entry.serializer(), entry).toByteArray()
            if (encoded.size > MAX_ENTRY_BYTES || encoded.size > maxBytes || maxEntries <= 0) return
            cacheDir.mkdirs()
            val tmp = File(cacheDir, file.name + ".tmp")
            try {
                tmp.writeBytes(encoded)
                if (!tmp.renameTo(file)) return
                file.setLastModified(entry.saved)
            } finally { tmp.delete() }
            val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
                .sortedByDescending { it.lastModified() }
            var bytes = 0L
            files.forEachIndexed { index, f ->
                bytes += f.length()
                if (index >= maxEntries || bytes > maxBytes) f.delete()
            }
        }
    }

    companion object {
        private const val MAX_ENTRY_BYTES = 16_384L
        private const val HIT_MS = 30 * 86_400_000L
        private const val MISS_MS = 24 * 3_600_000L
    }
}
