package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.imdtv.iptvtv.data.db.CountryCount
import org.imdtv.iptvtv.data.repo.SyncStage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The remote's way through the add-playlist screens: focus is always on something, Back never loses picks. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-mdpi")
@OptIn(ExperimentalComposeUiApi::class, ExperimentalTestApi::class)
class PlaylistFlowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var mode: InputModeManager

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { mode = LocalInputModeManager.current; Box(androidx.compose.ui.Modifier.fillMaxSize()) { content() } }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        rule.waitForIdle()
    }
    private fun press(k: Key, times: Int = 1) = repeat(times) { rule.onNode(isFocused()).performKeyInput { pressKey(k) }; rule.waitForIdle() }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }
    private fun focusedOn(text: String) = rule.onNode(isFocused()).assert(hasAnyDescendant(hasText(text)).let { d -> androidx.compose.ui.test.SemanticsMatcher("shows $text") { d.matches(it) || hasText(text).matches(it) } })

    private fun loading(s: FormState, left: () -> Unit) {
        rule.mainClock.autoAdvance = false // the spinner and timer never idle
        show { LoadingScreen(s, left) }
        rule.mainClock.advanceTimeBy(200)
    }
    private val adding = FormState(busy = true, load = LoadState.of().after(SyncStage.Connecting, 0))
    /** Only asked: the answers are in their own window. */
    private fun answer(text: String) { rule.mainClock.advanceTimeBy(300); rule.onNodeWithText(text).assertIsDisplayed(); rule.onNodeWithText(text).performClick(); rule.mainClock.advanceTimeBy(300) }

    @Test fun cancelAsksFirst() {
        var left = 0
        loading(adding) { left++ }
        focusedOn("Cancel"); press(Key.DirectionCenter)
        answer("Keep Loading"); assertEquals(0, left); rule.onNodeWithText("Yes, Cancel").assertDoesNotExist()
        back(); answer("Yes, Cancel"); assertEquals(1, left)
    }

    @Test fun anEditGoesOnWithoutAsking() {
        var left = 0
        loading(adding.copy(job = FormJob.EDIT)) { left++ }
        focusedOn("Continue in the Background"); back(); assertEquals(1, left)
    }

    @Test fun welcomeStartsOnEnterWithTheRemote() {
        val pressed = mutableListOf<String>()
        show { WelcomeScreen({}, { pressed += "remote" }, { pressed += "restore" }, { pressed += "follow" }) }
        focusedOn("Enter with the Remote"); press(Key.DirectionCenter)
        press(Key.DirectionDown); focusedOn("Restore Backup"); press(Key.DirectionCenter)
        press(Key.DirectionDown); focusedOn("Sync as Follower"); press(Key.DirectionCenter)
        assertEquals(listOf("remote", "restore", "follow"), pressed)
    }

    private val countries = FormState(countries = listOf(CountryCount("GB", 900, false), CountryCount("US", 700, false), CountryCount("DE", 500, false), CountryCount("FR", 100, true), CountryCount(null, 20, false)))

    @Test fun languagesSwitchTheirCountries() {
        var done: Set<String?>? = null
        show { CountriesScreen(countries) { s, m -> done = s; assertEquals(false, m) } }
        press(Key.DirectionDown); focusedOn("English  1,600"); press(Key.DirectionCenter); focusedOn("English  1,600")
        rule.onNodeWithText("Selected: 2").assertIsDisplayed() // Germany and Other; France was hidden
        back(); focusedOn("Continue"); assertEquals(null, done)
        press(Key.DirectionCenter); assertEquals(setOf("DE", null), done)
    }

    @Test fun nothingSelectedDoesNotContinue() {
        var done: Set<String?>? = null; var calls = 0
        show { CountriesScreen(countries) { s, _ -> done = s; calls++ } }
        back(); press(Key.DirectionRight, 2); focusedOn("Select None"); press(Key.DirectionCenter)
        rule.onNodeWithText("Choose at least one").assertIsDisplayed()
        press(Key.DirectionLeft, 2); focusedOn("Continue"); press(Key.DirectionCenter); assertEquals(0, calls)
        back(); assertEquals(0, calls); assertEquals(null, done) // Back cannot skip an empty selection
    }

    @Test fun upFromTheChipsReachesContinue() {
        show { CountriesScreen(countries) { _, _ -> } }
        press(Key.DirectionDown, 2); press(Key.DirectionUp, 2); focusedOn("Continue")
    }

    /** OK twice: only the TV's language (and what has none), and the setting. */
    @Test fun matchTvLanguageThenContinue() {
        var done: Pair<Set<String?>?, Boolean>? = null
        show { CountriesScreen(countries) { s, m -> done = s to m } }
        focusedOn("Match TV Language (English)"); press(Key.DirectionCenter); focusedOn("Continue"); assertEquals(null, done)
        press(Key.DirectionCenter); assertEquals(setOf("GB", "US", null) to true, done)
    }

    @Test fun chipsChangedAfterMatchingAreNotTheSetting() {
        var done: Pair<Set<String?>?, Boolean>? = null
        show { CountriesScreen(countries) { s, m -> done = s to m } }
        press(Key.DirectionCenter); rule.onNodeWithText("Germany  500").performClick(); back(); press(Key.DirectionCenter)
        assertEquals(setOf("GB", "US", "DE", null) to false, done)
    }

    /** A playlist with nothing in the TV's language. */
    @Test fun nothingToMatchStartsOnContinue() {
        show { CountriesScreen(FormState(countries = listOf(CountryCount("DE", 5, false), CountryCount("FR", 5, false)))) { _, _ -> } }
        focusedOn("Continue"); rule.onNodeWithText("Match TV Language (English)").assertDoesNotExist()
    }

    @Test fun categoriesCanBeHiddenAndMovedTogetherBeforeSaving() {
        val rows = (1L..3L).map { id ->
            org.imdtv.iptvtv.data.db.CategoryEntity(id = id, providerId = 1, kind = org.imdtv.iptvtv.data.model.Kind.LIVE,
                remoteId = id.toString(), name = "Category $id", sortOrder = id.toInt(), country = "DK")
        }
        var result: List<org.imdtv.iptvtv.data.db.CategoryEntity>? = null
        show { CategorySetupScreen(FormState(setupCategories = rows), { result = it }, {}) }
        rule.onNodeWithText("Category 2").performClick()
        rule.onNodeWithText("Sort categories").performClick()
        rule.onNodeWithText("Category 2").assertDoesNotExist()
        rule.onNodeWithText("Category 3").performClick()
        focusedOn("Category 3")
        press(Key.DirectionLeft)
        focusedOn("Move to top")
        press(Key.DirectionCenter)
        rule.onNodeWithText("Save and continue").performClick()
        assertEquals(listOf(3L, 1L, 2L), result!!.map { it.id })
        assertEquals(listOf(2L), result!!.filter { it.hidden }.map { it.id })
    }

    @Test fun finalSetupCanBeLeftWithoutCancelPrompt() {
        var left = 0
        rule.mainClock.autoAdvance = false
        show { LoadingScreen(FormState(busy = true, load = LoadState(emptyList()), result = org.imdtv.iptvtv.data.repo.SyncResult(0, 1, 0, 0, 0, 0))) { left++ } }
        rule.mainClock.advanceTimeBy(200)
        focusedOn("Skip"); back(); assertEquals(1, left)
    }
}
