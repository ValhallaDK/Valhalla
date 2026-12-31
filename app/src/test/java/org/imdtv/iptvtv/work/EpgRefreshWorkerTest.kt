package org.imdtv.iptvtv.work

import androidx.work.ExistingWorkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import androidx.work.WorkInfo
import org.junit.Test

class EpgRefreshWorkerTest {
    @Test fun providerXmltvDownloadsFirstWithoutChangingSourcePriority() {
        val open = org.imdtv.iptvtv.data.db.EpgSourceEntity(id = 1, providerId = 1, url = "https://e/guide.xml.gz", priority = 0)
        val panel = org.imdtv.iptvtv.data.db.EpgSourceEntity(id = 2, providerId = 1, url = "http://panel:8080/xmltv.php", priority = 1)
        assertEquals(listOf(panel, open), EpgRefreshWorker.prioritizeDownloads(listOf(open, panel)))
        assertTrue(EpgRefreshWorker.recentlyImported(1_000L, 2_000L))
        assertFalse(EpgRefreshWorker.recentlyImported(1_000L, 400_000L))
        assertFalse(EpgRefreshWorker.recentlyImported(null, 2_000L))
    }

    @Test
    fun partialFailuresRetryButSuccessfulSourcesAreSkipped() {
        assertTrue(EpgRefreshWorker.retryOverdue(failed = 1, attempt = 0))
        assertTrue(EpgRefreshWorker.importedThisRun(lastFetched = 2L, firstStart = 1L))
        assertFalse(EpgRefreshWorker.importedThisRun(lastFetched = null, firstStart = 1L))
        assertFalse(EpgRefreshWorker.retryOverdue(failed = 1, attempt = 4))
    }

    @Test
    fun queuesAtMostOneRunBehindTheRunningOne() {
        val (R, B, E, D) = listOf(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED, WorkInfo.State.ENQUEUED, WorkInfo.State.SUCCEEDED)
        val p = EpgRefreshWorker::policy
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, p(emptyList(), false, false))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, p(listOf(R, D), false, false)) // the running one may have read old settings
        assertNull(p(listOf(R, B), false, false))                                         // the waiting one picks up the change
        assertEquals(ExistingWorkPolicy.KEEP, p(listOf(R), true, false))
        assertNull(p(listOf(R), true, true))
        assertEquals(ExistingWorkPolicy.REPLACE, p(listOf(R, B, B, B), false, false))     // an old backlog becomes one run
        assertEquals(ExistingWorkPolicy.REPLACE, p(listOf(E, B), true, true))
    }

    @Test
    fun restartedRunSkipsGuidesTheStoppedRunImported() {
        val start = 10 * 3_600_000L
        assertFalse(EpgRefreshWorker.importedThisRun(start + 60_000, null))   // a fresh run imports everything
        assertTrue(EpgRefreshWorker.importedThisRun(start + 60_000, start))   // the stopped run got this one
        assertFalse(EpgRefreshWorker.importedThisRun(start - 60_000, start))  // an earlier run did: the stopped one never got here
        assertFalse(EpgRefreshWorker.importedThisRun(null, start))            // never imported
    }

    @Test
    fun onlyAGuideOlderThanItsIntervalIsOverdue() {
        val now = 100 * 3_600_000L
        fun hoursAgo(h: Int) = now - h * 3_600_000L
        assertTrue(EpgRefreshWorker.overdue(hoursAgo(14), now, 12))
        assertFalse(EpgRefreshWorker.overdue(hoursAgo(12), now, 12)) // the periodic run is about to: not twice
        assertFalse(EpgRefreshWorker.overdue(hoursAgo(1), now, 12))  // back from a short standby, or another guide is the dead one
        assertTrue(EpgRefreshWorker.overdue(null, now, 12))
    }

    @Test
    fun anOverdueRunGivesUpOnADeadFeed() {
        assertTrue(EpgRefreshWorker.retryOverdue(failed = 1, attempt = 0)) // one of several is enough: the others aren't overdue any more
        assertFalse(EpgRefreshWorker.retryOverdue(failed = 0, attempt = 0))
        assertFalse(EpgRefreshWorker.retryOverdue(failed = 1, attempt = 4))
    }

    @Test
    fun anOverdueRunInItsBackoffStartsAgainButARunningOneIsLeft() {
        assertEquals(ExistingWorkPolicy.KEEP, EpgRefreshWorker.overduePolicy(listOf(WorkInfo.State.RUNNING)))
        assertEquals(ExistingWorkPolicy.REPLACE, EpgRefreshWorker.overduePolicy(listOf(WorkInfo.State.ENQUEUED)))
        assertEquals(ExistingWorkPolicy.REPLACE, EpgRefreshWorker.overduePolicy(emptyList()))
    }
    @Test fun scopeFingerprintTracksSelectionRatherThanOrder() {
        val sig = EpgRefreshWorker::scopeFingerprint
        val a = sig(listOf(1L, 3L), setOf("DK", "US"), emptyList())
        assertEquals(a, sig(listOf(3L, 1L), setOf("US", "DK"), emptyList()))
        assertFalse(a == sig(listOf(1L), setOf("DK", "US"), emptyList()))
        assertFalse(a == sig(listOf(1L, 3L), setOf("DK"), emptyList()))
        assertFalse(a == sig(listOf(1L, 3L), setOf("DK", "US"), listOf("1:2:manual")))
    }


    @Test fun selectionFingerprintTracksIdentityAndRetention() {
        val a = org.imdtv.iptvtv.data.db.GuideChannelIdentity(1L, "DR1", "dr1.dk")
        val b = org.imdtv.iptvtv.data.db.GuideChannelIdentity(2L, "TV2", "tv2.dk")
        fun fp(rows: List<org.imdtv.iptvtv.data.db.GuideChannelIdentity>, days: String = "7") =
            EpgRefreshWorker.selectionFingerprint(rows, setOf("DK"), emptyList(), listOf(days))
        val original = fp(listOf(a, b))
        assertEquals(original, fp(listOf(b, a)))
        assertFalse(original == fp(listOf(a.copy(tvgId = "new.dk"), b)))
        assertFalse(original == fp(listOf(a.copy(name = "DR 1 HD"), b)))
        assertFalse(original == fp(listOf(a,b), "3"))
    }
}
