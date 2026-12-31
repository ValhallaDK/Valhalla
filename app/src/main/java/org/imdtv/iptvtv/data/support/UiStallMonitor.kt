package org.imdtv.iptvtv.data.support

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Foreground-only watchdog. At most one heartbeat is outstanding; only a stalled UI produces data.
 * Two samples per continuous stall capture the blocking code without adding per-frame allocation or log spam.
 * No URLs, account data or content titles are collected.
 */
internal class UiStallMonitor(context: Context) {
    private val app = context.applicationContext
    private val main = Looper.getMainLooper()
    private val handler = Handler(main)
    @Volatile private var worker: Thread? = null

    @Synchronized fun start() {
        if (worker != null) return
        val thread = Thread({ monitor() }, "Valhalla-ui-watchdog").apply { isDaemon = true }
        worker = thread
        thread.start()
    }

    @Synchronized fun stop() {
        worker?.interrupt()
        worker = null
    }

    private fun monitor() {
        val self = Thread.currentThread()
        try {
            while (worker === self) {
                val tick = CountDownLatch(1)
                val sent = SystemClock.uptimeMillis()
                val beat = Runnable { tick.countDown() }
                if (!handler.post(beat)) return
                try {
                    if (!tick.await(1500, TimeUnit.MILLISECONDS) && worker === self) {
                        report(SystemClock.uptimeMillis() - sent)
                        if (!tick.await(3500, TimeUnit.MILLISECONDS) && worker === self) report(SystemClock.uptimeMillis() - sent)
                        tick.await()
                    }
                } finally {
                    handler.removeCallbacks(beat)
                }
                Thread.sleep(1000)
            }
        } catch (_: InterruptedException) {
            // Activity left the foreground; don't count sleep or background work as stalls.
        } catch (e: Exception) {
            Log.w(TAG, "Watchdog stopped", e)
        } finally {
            synchronized(this) { if (worker === self) worker = null }
        }
    }

    private fun report(ms: Long) {
        if (Debug.isDebuggerConnected()) return
        val rt = Runtime.getRuntime()
        val message = buildString {
            append("\n").append(java.util.Date()).append(" UI stall >= ").append(ms).append(" ms")
            append(", heap=").append((rt.totalMemory() - rt.freeMemory()) / 1024 / 1024)
            append(" MiB, API=").append(Build.VERSION.SDK_INT).append("\n")
            main.thread.stackTrace.take(45).forEach { append("    at ").append(it).append("\n") }
        }
        Log.w(TAG, message)
        runCatching {
            val file = File(app.filesDir, "logs/ui-stalls.log")
            file.parentFile?.mkdirs()
            val old = if (file.isFile) file.readText().takeLast(48 * 1024) else ""
            file.writeText((old + message).takeLast(48 * 1024))
        }
    }

    private companion object { const val TAG = "ValhallaUiStall" }
}
