package org.imdtv.iptvtv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.ThemeColour
import org.imdtv.iptvtv.data.settings.ThemeId
import org.imdtv.iptvtv.data.settings.themeIdOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumThemesTest {
    private val premium = listOf(ThemeId.VALHALLA_NORDIC, ThemeId.VALHALLA_SIGNATURE)
    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f)
    }

    @Test fun bothThemesAreSelectableAndKeepModernFeatures() {
        assertEquals(11, ThemeId.entries.size)
        assertEquals(ThemeId.VALHALLA_NORDIC, AppSettings().theme)
        for (id in premium) {
            assertEquals(id, themeIdOf(id.name))
            assertTrue(id.hasHome && id.usesModernGuide && id.isPremium)
        }
    }

    @Test fun palettesAreDifferentAndLegible() {
        assertNotEquals(colorsOf(premium[0]), colorsOf(premium[1]))
        for (id in premium) for (dark in listOf(false, true)) {
            val c = colorsOf(id, dark = dark)
            assertTrue("$id focus", contrast(c.focus, c.onFocus) >= 4.5f)
            assertTrue("$id body", contrast(c.text, c.panel) >= 4.5f)
            assertTrue("$id muted", contrast(c.muted, c.panel) >= 4.5f)
        }
    }

    @Test fun darkModeAndPresetsWork() {
        for (id in premium) {
            val original = colorsOf(id)
            val dark = colorsOf(id, dark = true)
            assertTrue(dark.bg[1].luminance() < original.bg[1].luminance())
            assertEquals(original.focus, dark.focus)
            assertNotEquals(original.bg, colorsOf(id, ThemeColour.TEAL).bg)
        }
    }

    @Test fun eachPremiumThemeRemembersItsOwnSettings() {
        val nordic = AppSettings(theme = premium[0], themeColour = ThemeColour.TEAL, guideRows = 6)
        val signature = nordic.withTheme(premium[1]).copy(guideRows = 7)
        val restored = signature.withTheme(premium[0])
        assertEquals(ThemeColour.TEAL, restored.themeColour)
        assertEquals(6, restored.guideRows)
        assertEquals(7, restored.withTheme(premium[1]).guideRows)
    }
}
