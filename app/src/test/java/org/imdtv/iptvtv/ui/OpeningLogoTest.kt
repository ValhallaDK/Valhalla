package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningLogoTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun startsHiddenAndEndsAtFullSize() {
        assertEquals(OpeningFrame(0f, .92f), openingFrame(0f))
        val end = openingFrame(OPENING_MS.toFloat())
        assertEquals(1f, end.opacity, .0001f)
        assertEquals(1f, end.scale, .0001f)
        assertEquals(end, openingFrame(9_999f))
    }

    @Test fun revealsWithoutOvershooting() {
        var before = 0f
        for (ms in 0..OPENING_MS step 20) {
            val f = openingFrame(ms.toFloat())
            assertTrue(f.opacity >= before)
            assertTrue(f.opacity in 0f..1f)
            assertTrue(f.scale in .92f..1.0001f)
            before = f.opacity
        }
    }

    @Test fun theScreensWaitForTheLogoAndASkipBringsThem() {
        val opening = Opening(play = true)
        rule.mainClock.autoAdvance = false
        rule.activity.setContentAfterLogo(opening) { BasicText("guide") }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        rule.onNodeWithText("guide").assertDoesNotExist()
        rule.runOnUiThread { opening.end(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        repeat(60) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.onNodeWithText("guide").assertExists()
        assertEquals(Opening.Phase.GONE, opening.phase)
    }

    @Test fun noLogoWhenNotCold() {
        rule.activity.setContentAfterLogo(Opening(play = false)) { BasicText("guide") }
        rule.onNodeWithText("guide").assertExists()
    }
}
