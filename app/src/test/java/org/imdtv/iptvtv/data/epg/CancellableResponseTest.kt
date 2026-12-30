package org.imdtv.iptvtv.data.epg

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class CancellableResponseTest {
    @Test fun cancelsWaitingForHeaders() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.start()
            val call = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(server.url("/guide")).build())
            val job = launch(Dispatchers.IO) { call.withCancellableResponse { it.body?.string() } }
            try {
                assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
                withTimeout(5_000) { job.cancelAndJoin() }
                assertTrue(call.isCanceled())
            } finally { job.cancel(); call.cancel() }
        }
    }

    @Test fun cancelsWaitingForBody() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("guide").setBodyDelay(3, TimeUnit.SECONDS))
            server.start()
            val headers = CompletableDeferred<Unit>()
            val call = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(server.url("/guide")).build())
            val job = launch(Dispatchers.IO) {
                call.withCancellableResponse { headers.complete(Unit); it.body?.string() }
            }
            try {
                withTimeout(5_000) { headers.await() }
                withTimeout(1_500) { job.cancelAndJoin() }
                assertTrue(call.isCanceled())
            } finally { job.cancel(); call.cancel() }
        }
    }
}
