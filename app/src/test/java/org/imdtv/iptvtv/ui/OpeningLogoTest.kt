package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Assert.assertFalse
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

    @Test fun staticLogoIsVisibleImmediatelyAndStaysWhileLoading() {
        val opening = Opening(play = true)
        val ready = mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.activity.setContentAfterLogo(opening, ready = { ready.value }) { BasicText("guide") }
        repeat(3) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.onNodeWithContentDescription("ValhallaTV").assertExists()
        rule.onNodeWithText("guide").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        assertTrue(opening.showing)
        rule.onNodeWithContentDescription("ValhallaTV").assertExists()
        rule.onNodeWithText("guide").assertDoesNotExist()

        rule.runOnUiThread { ready.value = true; Snapshot.sendApplyNotifications() }
        repeat(5) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.onNodeWithText("guide").assertExists()
        rule.onNodeWithContentDescription("ValhallaTV").assertDoesNotExist()
        assertFalse(opening.showing)
    }

    @Test fun readyAtLaunchDoesNotWaitForAnIntro() {
        val opening = Opening(play = true)
        rule.mainClock.autoAdvance = false
        rule.activity.setContentAfterLogo(opening, ready = { true }) { BasicText("guide") }
        repeat(5) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        rule.onNodeWithText("guide").assertExists()
        assertFalse(opening.showing)
    }

    @Test fun noLogoWhenReturningToAnExistingScreen() {
        rule.activity.setContentAfterLogo(Opening(play = false), ready = { true }) { BasicText("guide") }
        rule.onNodeWithText("guide").assertExists()
        rule.onNodeWithContentDescription("ValhallaTV").assertDoesNotExist()
    }
}
