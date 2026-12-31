package org.imdtv.iptvtv.work

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EpgImmediateRequestTest {
    @Test
    fun foregroundGuideRefreshDoesNotDependOnAndroidNetworkClassification() {
        assertEquals(NetworkType.NOT_REQUIRED, EpgRefreshWorker.immediateRequest().workSpec.constraints.requiredNetworkType)
    }

    @Test fun scopedAndFullRequestsHaveDistinctTags() {
        val scope = EpgRefreshWorker.immediateRequest(scopeOnly = true)
        val full = EpgRefreshWorker.immediateRequest()
        org.junit.Assert.assertTrue("epg-refresh-scope" in scope.tags)
        org.junit.Assert.assertFalse("epg-refresh-now" in scope.tags)
        org.junit.Assert.assertTrue("epg-refresh-now" in full.tags)
    }
}
