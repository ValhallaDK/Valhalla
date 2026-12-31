package org.imdtv.iptvtv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.ThemeColour
import org.imdtv.iptvtv.data.settings.ThemeId
import org.imdtv.iptvtv.data.settings.themeIdOf
import org.imdtv.iptvtv.ui.settings.themePreviewRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumThemesTest {
    private val viking = listOf(ThemeId.VALHALLA_GOLD,
        ThemeId.NORDIC_FROST,
        ThemeId.RAGNAROK,
        ThemeId.BIFROST,
        ThemeId.ODINS_SHADOW,
        ThemeId.DANISH_HERITAGE)
    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f)
    }

    @Test fun onlySixVikingAndTwoRetainedCelestialThemesAreSelectable() {
        assertEquals(viking + listOf(ThemeId.CELESTIAL_GLASS, ThemeId.CELESTIAL_Q), ThemeId.selectable)
        assertEquals(ThemeId.VALHALLA_GOLD, AppSettings().theme)
        for (id in viking) {
            assertEquals(id, themeIdOf(id.name))
            assertTrue(id.hasHome && id.usesModernGuide && id.isPremium && id.isViking)
        }
        assertEquals(8, ThemeId.selectable.map(::themePreviewRes).distinct().size)
    }

    @Test fun retiredThemesAndUnknownNamesMigrateToGold() {
        ThemeId.entries.filterNot { it.isSelectable }.forEach { assertEquals(it.name, ThemeId.VALHALLA_GOLD, themeIdOf(it.name)) }
        assertEquals(ThemeId.VALHALLA_GOLD, themeIdOf("unknown"))
        for (id in listOf(ThemeId.CELESTIAL_GLASS, ThemeId.CELESTIAL_Q)) assertEquals(id, themeIdOf(id.name))
    }

    @Test fun palettesAreDistinctAndLegible() {
        val palettes = viking.map { colorsOf(it) }
        assertEquals(viking.size, palettes.distinct().size)
        assertEquals(viking.size, palettes.map { it.focus }.distinct().size)
        for (id in viking) for (dark in listOf(false, true)) {
            val c = colorsOf(id, dark = dark)
            assertTrue("$id focus", contrast(c.focus, c.onFocus) >= 4.5f)
            assertTrue("$id body", contrast(c.text, c.panel) >= 4.5f)
            assertTrue("$id muted", contrast(c.muted, c.panel) >= 4.5f)
            assertTrue("$id guide", contrast(c.text, c.cell) >= 4.5f)
        }
    }

    @Test fun darkModeAndPresetsWork() {
        for (id in viking) {
            val original = colorsOf(id)
            val dark = colorsOf(id, dark = true)
            assertTrue(dark.bg[1].luminance() < original.bg[1].luminance())
            assertEquals(original.focus, dark.focus)
            assertNotEquals(original.bg, colorsOf(id, ThemeColour.TEAL).bg)
        }
    }

    @Test fun eachVikingThemeRemembersItsOwnSettings() {
        val gold = AppSettings(theme = viking[0], themeColour = ThemeColour.TEAL, guideRows = 6)
        var switched = gold
        for ((i, theme) in viking.drop(1).withIndex()) switched = switched.withTheme(theme).copy(guideRows = i + 5)
        val restored = switched.withTheme(viking[0])
        assertEquals(ThemeColour.TEAL, restored.themeColour)
        assertEquals(6, restored.guideRows)
        for ((i, id) in viking.drop(1).withIndex()) assertEquals(i + 5, restored.withTheme(id).guideRows)
    }
}
