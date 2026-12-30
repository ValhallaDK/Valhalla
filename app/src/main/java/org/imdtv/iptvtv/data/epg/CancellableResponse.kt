package org.imdtv.iptvtv.data.epg

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Response

/**
 * Keep a blocking OkHttp call tied to the caller's lifetime, including reads of its response body.
 * The cancellation watcher runs independently of the thread blocked in execute/read. The response
 * is always closed, and a cancelled call never becomes a network failure that WorkManager retries.
 * Call from an IO/background dispatcher.
 */
internal suspend fun <T> Call.withCancellableResponse(block: suspend (Response) -> T): T = coroutineScope {
    val call = this@withCancellableResponse
    val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try {
        call.execute().use { block(it) }
    } catch (e: java.io.IOException) {
        currentCoroutineContext().ensureActive()
        throw e
    } finally {
        watcher.cancel()
    }
}
