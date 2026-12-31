package org.imdtv.iptvtv.work

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.imdtv.iptvtv.IptvApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import org.imdtv.iptvtv.data.epg.EpgImporter
import org.imdtv.iptvtv.data.epg.epgErrorStatus
import org.imdtv.iptvtv.data.epg.epgOkStatus
import org.imdtv.iptvtv.data.epg.selectSources
import org.imdtv.iptvtv.data.epg.isXtreamXmltvUrl
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.settings.GuideKind
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.data.epg.epgShareFileCountry
import org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE

/** Imports every EPG source of every provider, then rematches channels to guide entries. */
class EpgRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    // The periodic job and "Update now" are separate jobs that Android may start together: both imported the same guide into
    // the same generation, doubling every programme and the time (#76).
    override suspend fun doWork(): Result = System.currentTimeMillis().let { queued ->
        org.imdtv.iptvtv.data.repo.HeavyDataWork.withLock {
            val c = (applicationContext as IptvApp).container
            if (c.db.providerDao().all().none { !it.setupPending && it.loads(org.imdtv.iptvtv.data.model.Kind.LIVE) })
                return@withLock Result.success()
            // Like the catalogue sync, a big EPG must be allowed to finish instead of restarting every 10 minutes.
            // Android may refuse a background foreground-service start; preserve the normal worker as a fallback.
            runCatching { setForeground(getForegroundInfo()) }.onFailure {
                if (it is CancellationException) throw it
                Log.i(EpgImporter.TAG, "EPG foreground service unavailable: ${it.javaClass.simpleName}")
            }
            refresh(queued)
        }
    }

    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo {
        val context = applicationContext
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        val title = context.getString(org.imdtv.iptvtv.R.string.set_a_updating_guide)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(android.app.NotificationChannel("epg-update", title, android.app.NotificationManager.IMPORTANCE_MIN))
        }
        @Suppress("DEPRECATION")
        val n = (if (android.os.Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, "epg-update") else android.app.Notification.Builder(context))
            .setSmallIcon(org.imdtv.iptvtv.R.drawable.ic_tab_recordings).setContentTitle(title).setOngoing(true).setOnlyAlertOnce(true).build()
        return if (android.os.Build.VERSION.SDK_INT >= 29) androidx.work.ForegroundInfo(3, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else androidx.work.ForegroundInfo(3, n)
    }

    /** [queued]: when this run was asked for; a source another run has imported since (keeping the same days) isn't imported again. */
    private suspend fun refresh(queued: Long): Result {
        val c = (applicationContext as IptvApp).container
        val settings = c.settings.settings.first()
        val days = settings.epgDaysToKeep to settings.epgPastDays
        val sameDays = lastDays == days
        lastDays = days
        val mode = settings.guideOrder
        val active = c.providerRepository.activeProviderId.first()
        var failed = 0
        val started = System.currentTimeMillis()
        val overdueOnly = inputData.getBoolean(OVERDUE, false)
        // Android stops a job after 10 minutes and WorkManager restarts it; big guides on two playlists can take longer.
        // A restart skips what the stopped run already imported, so it carries on instead of starting over (#66). The run's
        // first start is kept on disk: Android may have killed the app too.
        val starts = applicationContext.getSharedPreferences("epg_runs", Context.MODE_PRIVATE)
        val scopes = applicationContext.getSharedPreferences("epg_visible_scopes", Context.MODE_PRIVATE)
        val scopeOnly = inputData.getBoolean(SCOPE_ONLY, false)
        val firstStart = if (runAttemptCount == 0) null else starts.getLong(id.toString(), 0L).takeIf { it > 0 }
        // Also a restart whose start isn't known (a finished run Android stopped in its last moment keeps its attempt count): without
        // one, every restart imported everything again and never got done in 10 minutes (email 19 Dec: attempt 118, a day of updating).
        if (firstStart == null) starts.edit().putLong(id.toString(), started).apply()
        Log.i(EpgImporter.TAG, "Guide refresh started (attempt ${runAttemptCount + 1}${if (overdueOnly) ", overdue guides" else ""})")
        // The active playlist first: it's the guide on screen.
        for (p in c.db.providerDao().all().filter { !it.setupPending && (it.enabled || it.id == active) }.sortedBy { it.id != active }) { // #182: switched off, no update
            if (p.type.mediaServer) {
                // No live channels. 0.7.0 could make Plex active, which gave it open-source guide files to import: drop them.
                c.db.epgDao().sources(p.id).forEach { s ->
                    c.db.programmeDao().deleteForSource(s.id); c.db.epgDao().deleteLinksForSource(s.id); c.db.epgDao().deleteSource(s.id)
                }
                continue
            }
            // The scope persists across app restarts. A recent guide for yesterday's selected countries
            // must not prevent a refresh when the user enables another category.
            val visible = c.db.channelDao().shownIdentitiesForGuide(p.id)
            val manualLinks = c.db.epgDao().manualLinks(p.id)
            val picked = manualLinks.flatMap { listOfNotNull(it.sourceId, it.fillSourceId) }.toHashSet()
            val codes = if (GuideKind.OPEN_SOURCE in mode) c.epgShare.selectedCodes(p.id) else emptySet()
            val scope = selectionFingerprint(visible, codes, manualLinks,
                listOf(days.first.toString(), days.second.toString(), settings.catchUpOn.toString(),
                    mode.joinToString(","), settings.guidesOff.sorted().joinToString("\u001f")))
            val scopeKey = p.id.toString()
            val changed = scopes.getString(scopeKey, null) != scope
            if (scopeOnly && !changed) continue
            if (visible.isEmpty() && picked.isEmpty()) {
                // Initial import or everything hidden: no full-provider download and no matching.
                // Keep the old cache until another scope is requested.
                if (changed) c.db.epgDao().deleteAutoLinks(p.id)
                scopes.edit().putString(scopeKey, scope).apply()
                continue
            }
            // Scope-aware retry: skip a completed source only if it was imported for this very scope.
            val runKey = "${id}:${p.id}"
            val sameRunScope = starts.getString(runKey, null) == scope
            val scopeFirstStart = if (sameRunScope) firstStart else null
            val scopeStart = if (sameRunScope) starts.getLong("$runKey:start", started) else started
            starts.edit().putString(runKey, scope).putLong("$runKey:start", scopeStart).apply()
            // On a changed scope, sync open-source files even if the guide was refreshed minutes ago.
            var scopeSynced = true
            if (GuideKind.OPEN_SOURCE in mode &&
                (changed || p.id == active && (!overdueOnly || c.db.epgDao().sources(p.id).none { it.origin == org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE }))) {
                runCatching { c.epgShare.sync(p.id, codes) }.onFailure { e ->
                    if (e is CancellationException) throw e
                    scopeSynced = false
                    failed++
                    Log.w(EpgImporter.TAG, "epgshare01 list failed", e)
                }
            }
            val all = c.db.epgDao().sources(p.id)
            // Do not download old country files outside the selected scope, even when the index is offline.
            val eligible = all.filter { s -> s.origin != org.imdtv.iptvtv.data.db.ORIGIN_EPGSHARE ||
                org.imdtv.iptvtv.data.epg.epgShareFileCountry(s.url)?.let { it in codes } == true }
            // A guide picked by hand stays fed even when its kind isn't in the order.
            val sources = (selectSources(eligible, mode, c.providerRepository.playlistGuideUrls(p.id), settings.guidesOff) + all.filter { it.id in picked }).distinctBy { it.id }
            val due = if (overdueOnly && !changed) sources.filter { overdue(it.lastFetched, started, settings.epgUpdateIntervalHours) } else sources
            val failedBefore = failed
            // Transfer order is independent of the user's matching priority.
            val automatic = inputData.getBoolean(AUTOMATIC, false)
            val todo = prioritizeDownloads(due.filterNot { s ->
                importedThisRun(s.lastFetched, if (scopeFirstStart == null) null else scopeStart) ||
                    !changed && (sameDays && (s.lastFetched ?: 0) >= queued ||
                    sameDays && automatic && recentlyImported(s.lastFetched, started))
            })
            val wantedForRun = if (todo.isEmpty()) null else kotlinx.coroutines.withContext(org.imdtv.iptvtv.data.epg.GuideWork) {
                c.epgMatcher.wanted(p.id, visible, manualLinks)
            }
            val progressLock = kotlinx.coroutines.sync.Mutex()
            val activeTransfers = linkedMapOf<Long, GuideProgress>()
            var completed = 0
            val publication = kotlinx.coroutines.sync.Mutex()
            val published = mutableSetOf<Boolean>()
            suspend fun report(s: EpgSourceEntity, phase: GuideStage?, bytes: Long = 0) = progressLock.withLock {
                if (phase == null) {
                    activeTransfers.remove(s.id)
                    completed++
                } else {
                    val name = if (isXtreamXmltvUrl(s.url)) "Xtream" else s.name ?: android.net.Uri.parse(s.url).host.orEmpty()
                    activeTransfers[s.id] = GuideProgress(phase, name, 0, todo.size, started, bytes)
                }
                val current = activeTransfers.values.firstOrNull { it.stage == GuideStage.SAVING }
                    ?: activeTransfers.values.maxByOrNull { it.downloadedBytes } ?: return@withLock
                stage(current.stage, current.source, completed + 1, todo.size, started, current.downloadedBytes)
            }
            runGuideLanes(todo) { s ->
                report(s, GuideStage.DOWNLOADING)
                val result = runCatching {
                    c.epgImporter.import(s, settings.epgDaysToKeep, settings.epgPastDays, catchUp = settings.catchUpOn,
                        wantedForRun = wantedForRun,
                        onDownloading = { bytes -> report(s, GuideStage.DOWNLOADING, bytes) },
                        onSaving = { report(s, GuideStage.SAVING) })
                }
                publication.withLock {
                    result.onSuccess { count ->
                        val status = if (count == 0) applicationContext.getString(org.imdtv.iptvtv.R.string.epg_no_programmes)
                        else epgOkStatus(applicationContext, System.currentTimeMillis(), count, ZoneId.systemDefault())
                        c.db.epgDao().setStatus(s.id, status)
                        // Publish the first useful country guide and provider guide independently.
                        if (count > 0 && p.id == active && completed + 1 < todo.size && published.add(s.origin == ORIGIN_EPGSHARE)) {
                            stage(GuideStage.MATCHING, "", 0, 0, started)
                            runCatching { c.epgMatcher.rematch(p.id, mode) }.onFailure { error ->
                                if (error is CancellationException) throw error
                                Log.w(EpgImporter.TAG, "Early guide match failed; will retry after remaining sources", error)
                            }
                        }
                    }.onFailure {
                        if (it is CancellationException) throw it
                        failed++
                        Log.w(EpgImporter.TAG, "EPG import failed for ${EpgImporter.logUrl(s.url)}", it)
                        c.db.epgDao().setStatus(s.id, epgErrorStatus(it))
                    }
                    report(s, null)
                }
            }
            if (!changed && (overdueOnly || automatic) && failed - failedBefore == todo.size) continue // nothing new to match
            val t = System.currentTimeMillis()
            stage(GuideStage.MATCHING, "", 0, 0, started)
            val m = c.epgMatcher.rematch(p.id, mode)
            Log.i(EpgImporter.TAG, "Provider ${p.id}: ${m.matched} matched (${m.borrowed} borrowed), ${m.unmatched} unmatched in ${System.currentTimeMillis() - t} ms")
            if (scopeSynced && failed == failedBefore) scopes.edit().putString(scopeKey, scope).apply()
        }
        runCatching { c.recordRules.apply() }.onFailure { if (it is CancellationException) throw it; Log.w(EpgImporter.TAG, "recording rules failed", it) }
        val again = retryOverdue(failed, runAttemptCount)
        if (again) return Result.retry()
        starts.edit().also { edit ->
            starts.all.keys.filter { it == id.toString() || it.startsWith("$id:") }.forEach { edit.remove(it) }
        }.apply()
        return Result.success()
    }

    /** #162: what the run is doing, read by [progress]. Best effort: a progress write that fails doesn't stop the run. */
    private suspend fun stage(stage: GuideStage, source: String, i: Int, n: Int, started: Long, bytes: Long = 0L) {
        runCatching { setProgress(workDataOf(P_STAGE to stage.name, P_SOURCE to source, P_I to i, P_N to n, P_STARTED to started, P_BYTES to bytes)) }
            .onFailure { if (it is CancellationException) throw it }
    }

    companion object {
        private const val P_STAGE = "stage"; private const val P_SOURCE = "source"; private const val P_I = "i"; private const val P_N = "n"; private const val P_STARTED = "started"; private const val P_BYTES = "bytes"

        /** The running refresh's stage (#162); null when none runs or it hasn't said yet. */
        fun progress(context: Context): kotlinx.coroutines.flow.Flow<GuideProgress?> =
            WorkManager.getInstance(context).getWorkInfosFlow(androidx.work.WorkQuery.fromUniqueWorkNames(listOf(NOW, SCOPE_NOW, "epg-refresh", NAME_OVERDUE)))
                .map { infos -> infos.firstOrNull { it.state == WorkInfo.State.RUNNING }?.progress?.let(::progressOf) }
                .distinctUntilChanged()

        internal fun progressOf(d: androidx.work.Data): GuideProgress? {
            val stage = GuideStage.entries.find { it.name == d.getString(P_STAGE) } ?: return null
            return GuideProgress(stage, d.getString(P_SOURCE).orEmpty(), d.getInt(P_I, 0), d.getInt(P_N, 0), d.getLong(P_STARTED, 0L), d.getLong(P_BYTES, 0L))
        }

        internal fun prioritizeDownloads(sources: List<EpgSourceEntity>): List<EpgSourceEntity> =
            sources.sortedBy {
                when {
                    it.origin == ORIGIN_EPGSHARE && epgShareFileCountry(it.url) == "DK" -> 0
                    isXtreamXmltvUrl(it.url) -> 1
                    else -> 2
                }
            }

        /** At most one request per lane. Never parallelise several calls to a single IPTV panel. */
        internal suspend fun runGuideLanes(sources: List<EpgSourceEntity>, consume: suspend (EpgSourceEntity) -> Unit) =
            kotlinx.coroutines.coroutineScope {
                sources.groupBy { it.origin == ORIGIN_EPGSHARE }.values.forEach { lane ->
                    launch { for (source in lane) consume(source) }
                }
            }

        private var lastDays: Pair<Int, Int>? = null // under HeavyDataWork

        /** A restarted run skips a source imported since its [firstStart]; null = this is its first attempt (or that isn't known). */
        fun importedThisRun(lastFetched: Long?, firstStart: Long?) = lastFetched != null && firstStart != null && lastFetched >= firstStart

        /** Past its interval. The hour's grace leaves a guide that is just due to the periodic run. */
        fun overdue(lastFetched: Long?, now: Long, intervalHours: Int) = lastFetched == null || now - lastFetched > TimeUnit.HOURS.toMillis(intervalHours + 1L)

        /** Bounded backoff, even if just one feed failed (a restarted run skips successful imports). */
        fun retryOverdue(failed: Int, attempt: Int) = failed > 0 && attempt < 4

        /** One waiting for its next try has nothing to lose: the box may have network now. */
        fun overduePolicy(states: List<WorkInfo.State>) = if (WorkInfo.State.RUNNING in states) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE

        private const val OVERDUE = "overdue"
        private const val AUTOMATIC = "automatic"
        private const val SCOPE_ONLY = "scope_only"

        /** Stable, compact signature; no channel names, URLs or guide data in preferences. */
        internal fun scopeFingerprint(ids: List<Long>, codes: Set<String>, manual: List<String>): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(
                (ids.sorted().joinToString(",") + "|" + codes.sorted().joinToString(",") + "|" + manual.sorted().joinToString("") { "${it.length}:$it" }).toByteArray()
            ).joinToString("") { "%02x".format(it) }

        /** Include identity and guide configuration, not just row IDs: providers can rename/reassign a channel in place.
         * Only the digest is stored; the exact snapshot is also passed to the importer.
         */
        internal fun selectionFingerprint(
            shown: List<org.imdtv.iptvtv.data.db.GuideChannelIdentity>, codes: Set<String>,
            manual: List<org.imdtv.iptvtv.data.db.EpgLinkEntity>, config: List<String>,
        ): String {
            fun encoded(parts: List<String?>) = parts.joinToString("") { it?.let { v -> "${v.length}:$v" } ?: "-:" }
            return scopeFingerprint(shown.map { it.id }, codes,
                shown.map { "c" + encoded(listOf(it.id.toString(), it.name, it.tvgId)) } +
                    manual.map { "m" + encoded(listOf(it.channelId.toString(), it.sourceId.toString(), it.xmltvId, it.fillSourceId?.toString(), it.fillXmltvId)) } +
                    listOf("s" + encoded(config)))
        }

        // Country/group toggles often come in bursts. Refresh once when selection settles;
        // never interrupt an active guide download. Only changed scopes will download.
        private val scopeHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
        private var pendingScope: Runnable? = null
        fun visibilityChanged(context: Context) {
            val app = context.applicationContext
            scopeHandler.post {
                pendingScope?.let { scopeHandler.removeCallbacks(it) }
                val request = Runnable { pendingScope = null; runNow(app, scopeOnly = true) }
                pendingScope = request
                scopeHandler.postDelayed(request, 4000)
            }
        }

        internal fun recentlyImported(lastFetched: Long?, now: Long) =
            lastFetched != null && now - lastFetched in 0..TimeUnit.MINUTES.toMillis(5)

        /**
         * The app is back on screen: guides that are overdue are fetched now. In standby the periodic run fails (no network, or no
         * DNS yet) and its next try can be 5 hours off, or a whole interval if another guide worked (#84). A job of its own, so
         * one of the others in that wait doesn't hold it up; the delay gives Wi-Fi and DNS time after a wake.
         */
        fun runOverdue(context: Context) {
            val wm = WorkManager.getInstance(context)
            val infos = wm.getWorkInfos(androidx.work.WorkQuery.fromUniqueWorkNames(listOf(NOW, SCOPE_NOW, NAME_OVERDUE, "epg-refresh")))
            infos.addListener({
                val all = runCatching { infos.get() }.getOrDefault(emptyList())
                // A fresh update already running/queued will fetch those guides. A failed retry waiting hours must not block overdue work.
                if (all.any { ((NOW in it.tags || SCOPE_NOW in it.tags) && it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0) || it.state == WorkInfo.State.RUNNING }) return@addListener
                val states = all.filter { it.periodicityInfo == null && NOW !in it.tags && SCOPE_NOW !in it.tags }.map { it.state }
                wm.enqueueUniqueWork(NAME_OVERDUE, overduePolicy(states), OneTimeWorkRequestBuilder<EpgRefreshWorker>()
                    .setInitialDelay(15, TimeUnit.SECONDS).setInputData(workDataOf(OVERDUE to true)).build())
            }, Runnable::run)
        }

        private const val NAME_OVERDUE = "epg-refresh-overdue"
        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        // The IPTV endpoint itself decides whether it is reachable. Some TV boxes have a working local/provider
        // network but Android does not report usable internet. Foreground-triggered work must still attempt the feed.
        internal fun immediateRequest(automatic: Boolean = false, scopeOnly: Boolean = false) = OneTimeWorkRequestBuilder<EpgRefreshWorker>()
            .addTag(if (scopeOnly) SCOPE_NOW else NOW).setInputData(workDataOf(AUTOMATIC to automatic, SCOPE_ONLY to scopeOnly))
            .apply { if (automatic) setInitialDelay(10, TimeUnit.SECONDS) }.build()

        /** UPDATE keeps the period's timing but applies a changed interval. */
        fun schedule(context: Context, intervalHours: Int) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "epg-refresh", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<EpgRefreshWorker>(intervalHours.toLong(), TimeUnit.HOURS)
                    .setInitialDelay(intervalHours.toLong(), TimeUnit.HOURS).setConstraints(network).build(),
            )
        }

        /** True while a refresh runs (or waits for the network after Update now). */
        fun updating(context: Context): kotlinx.coroutines.flow.Flow<Boolean> =
            WorkManager.getInstance(context).getWorkInfosFlow(androidx.work.WorkQuery.fromUniqueWorkNames(listOf(NOW, SCOPE_NOW, "epg-refresh", NAME_OVERDUE)))
                // The periodic job is ENQUEUED between runs, so only a one-off counts while it waits; a failed one waiting for its
                // retry (up to hours away) isn't updating: see [waiting].
                .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING ||
                    (it.state == WorkInfo.State.ENQUEUED && it.periodicityInfo == null && it.runAttemptCount == 0 && (NOW in it.tags || SCOPE_NOW in it.tags)) } }

        /**
         * Why a one-off refresh isn't running: null = it is, or there's none; [WAITING_FOR_NETWORK] = its first try has waited
         * 10 s (Android has not yet started the one-off job); else the time of its next
         * try after a failed one. Either way "Updating guide…" would have spun for hours.
         */
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        fun waiting(context: Context): kotlinx.coroutines.flow.Flow<Long?> =
            WorkManager.getInstance(context).getWorkInfosFlow(androidx.work.WorkQuery.fromUniqueWorkNames(listOf(NOW, SCOPE_NOW, "epg-refresh")))
                .map { infos ->
                    if (infos.any { it.state == WorkInfo.State.RUNNING }) null
                    else infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED && it.periodicityInfo == null }
                        ?.let { if (it.runAttemptCount == 0) WAITING_FOR_NETWORK else it.nextScheduleTimeMillis }
                }
                .distinctUntilChanged()
                .transformLatest { if (it == WAITING_FOR_NETWORK) kotlinx.coroutines.delay(10_000); emit(it) }

        const val WAITING_FOR_NETWORK = 0L // Historical name: now also covers Android scheduling delays.

        /**
         * Runs a refresh now. Never cancels one already running: [automatic] triggers (app start, daily playlist sync)
         * leave a running or queued one alone; user changes queue one more run after it, so their change is included.
         * [backlogOnly]: only collapse a backlog (app start with "Update on start" off).
         */
        fun runNow(context: Context, automatic: Boolean = false, backlogOnly: Boolean = false, scopeOnly: Boolean = false) {
            val wm = WorkManager.getInstance(context)
            // A queued scope-only job must never swallow the user's explicit full refresh.
            // Both names use HeavyDataWork, so downloads still cannot run concurrently.
            val name = if (scopeOnly) SCOPE_NOW else NOW
            val infos = wm.getWorkInfosForUniqueWork(name)
            infos.addListener({
                val all = runCatching { infos.get() }.getOrDefault(emptyList())
                val states = all.map { it.state }
                // Update now on one waiting hours for its retry: start again now.
                val retrying = all.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }
                // Replace a legacy queued request that still waits on Android's network classification; leave active work alone.
                val legacyQueued = all.any { it.state == WorkInfo.State.ENQUEUED && it.constraints.requiredNetworkType != NetworkType.NOT_REQUIRED } && WorkInfo.State.RUNNING !in states
                (if (legacyQueued || !automatic && retrying && WorkInfo.State.RUNNING !in states) ExistingWorkPolicy.REPLACE else policy(states, automatic, backlogOnly))?.let {
                    wm.enqueueUniqueWork(name, it, immediateRequest(automatic, scopeOnly))
                }
            }, Runnable::run)
        }

        private const val NOW = "epg-refresh-now"
        private const val SCOPE_NOW = "epg-refresh-scope"

        /**
         * A run still waiting reads the settings when it starts, so it already includes the latest change: appending one
         * per change (0.5.1 and older) queued runs that re-imported every guide back to back (stutter on slower boxes).
         * Such a backlog is replaced by a single run; null = nothing to enqueue.
         */
        fun policy(states: List<WorkInfo.State>, automatic: Boolean, backlogOnly: Boolean = false): ExistingWorkPolicy? {
            val waiting = states.count { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED }
            return when {
                waiting > 1 -> ExistingWorkPolicy.REPLACE
                backlogOnly -> null
                automatic -> ExistingWorkPolicy.KEEP
                waiting == 1 -> null
                else -> ExistingWorkPolicy.APPEND_OR_REPLACE
            }
        }
    }
}

enum class GuideStage { DOWNLOADING, SAVING, MATCHING }
/** [i] of [n] guides; [started]: when the run began (the stopwatch). */
data class GuideProgress(val stage: GuideStage, val source: String, val i: Int, val n: Int, val started: Long, val downloadedBytes: Long = 0L)
