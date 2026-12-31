package org.imdtv.iptvtv.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import org.imdtv.iptvtv.data.settings.ThemeId
import org.imdtv.iptvtv.data.settings.ThemeColour
import org.imdtv.iptvtv.data.settings.CustomColours
import androidx.compose.ui.graphics.lerp

/** One theme's colours (spec §6A.2). bg = background gradient stops; vod* = Movies/Series screens. */
data class ThemeColors(
    val bg: List<Color>, val panel: Color, val cell: Color, val cellDim: Color, val focus: Color, val onFocus: Color,
    val accent: Color, val text: Color, val muted: Color, val vodBg: Color, val vodCard: Color,
)

/** How far Theme mode › Dark pulls each gradient stop towards black (still reads as the colour). */
const val DARK_PULL = .75f

/**
 * Celestial Glass's darkest stop is already dark and colours the panels and Settings/Movies backgrounds, so it is pulled
 * less: at .75 they read as plain black on the TV.
 */
private const val DARK_PULL_DEEPEST = .5f

/** One gradient stop of a [ThemeColour], darkened for Theme mode › Dark. */
fun themeStop(argb: Long, dark: Boolean, pull: Float = DARK_PULL): Color = Color(argb).let { if (dark) lerp(it, Color.Black, pull) else it }

fun colorsOf(id: ThemeId, colour: ThemeColour = ThemeColour.DEFAULT, dark: Boolean = false, custom: CustomColours? = null): ThemeColors {
    val base = baseColors(id)
    if (colour == ThemeColour.CUSTOM) return withCustom(id, colorsOf(id, ThemeColour.DEFAULT, dark), custom ?: CustomColours(null, null, null, null), dark)
    if (colour == ThemeColour.DEFAULT && !dark) return base
    return when (id) {
        ThemeId.VALHALLA_GOLD, ThemeId.NORDIC_FROST, ThemeId.RAGNAROK, ThemeId.BIFROST, ThemeId.ODINS_SHADOW, ThemeId.DANISH_HERITAGE,
        ThemeId.VALHALLA_NORDIC, ThemeId.VALHALLA_SIGNATURE -> {
            // Optional presets tint the dark material instead of replacing the premium palette.
            // Dark mode deepens the surfaces, never the text or the focus colour.
            val tint = colour.glass[1]
            fun surface(c: Color): Color {
                val tinted = if (colour == ThemeColour.DEFAULT) c else lerp(c, Color(tint), .22f)
                return if (dark) lerp(tinted, Color.Black, .35f) else tinted
            }
            base.copy(bg = base.bg.map(::surface), panel = surface(base.panel),
                cell = surface(base.cell), cellDim = surface(base.cellDim),
                vodBg = surface(base.vodBg), vodCard = surface(base.vodCard))
        }
        // Celestial Glass: cells, panel and VOD colours follow the chosen gradient the way the default blue's do.
        ThemeId.CELESTIAL_GLASS -> {
            val (d, m, l) = colour.glass.mapIndexed { i, c -> themeStop(c, dark, if (i == 0) DARK_PULL_DEEPEST else DARK_PULL) }
            base.copy(bg = listOf(d, m, l), cell = lerp(l, Color.White, .08f).copy(alpha = .55f), cellDim = l.copy(alpha = .35f),
                panel = lerp(d, Color.Black, .25f).copy(alpha = .94f), onFocus = d, vodBg = lerp(d, Color.Black, .1f), vodCard = lerp(d, m, .35f))
        }
        ThemeId.LIQUID_GLASS -> {
            val bg = colour.liquid.map { themeStop(it, dark) }
            // Dark: the Movies hero fades into vodBg, so the light theme's indigo would show as a bright band; use the
            // middle of the dark backdrop instead.
            if (dark) base.copy(bg = bg, vodBg = lerp(bg[0], bg[1], .5f)) else base.copy(bg = bg)
        }
        ThemeId.TV_FRIEND -> {
            val (d, m, l) = colour.glass.mapIndexed { i, c -> themeStop(c, dark, if (i == 0) DARK_PULL_DEEPEST else DARK_PULL) }
            friend(base, d, m, l)
        }
        // #86: Gamestation takes the preset's two darker stops (its default stays its own blue); panels and focused text follow the darkest.
        ThemeId.GAMESTATION -> {
            val (d, m) = (if (colour == ThemeColour.DEFAULT) listOf(0xFF0B2A5A, 0xFF0E5C8C) else colour.glass.take(2)).map { themeStop(it, dark) }
            base.copy(bg = listOf(d, m), panel = d.copy(alpha = .94f), onFocus = d, vodBg = d)
        }
        else -> base
    }
}

/** #92: Custom colours over the theme's own. Background makes a gradient around the colour, the way each theme's default runs. */
private fun withCustom(id: ThemeId, base: ThemeColors, c: CustomColours, dark: Boolean): ThemeColors {
    var t = base
    c.background?.let { argb ->
        val b = themeStop(argb, dark)
        t = when (id) {
            ThemeId.CELESTIAL_GLASS -> {
                val d = lerp(b, Color.Black, .55f); val l = lerp(b, Color.White, .15f)
                t.copy(bg = listOf(d, b, l), cell = lerp(l, Color.White, .08f).copy(alpha = .55f), cellDim = l.copy(alpha = .35f),
                    panel = lerp(d, Color.Black, .25f).copy(alpha = .94f), vodBg = lerp(d, Color.Black, .1f), vodCard = lerp(d, b, .35f))
            }
            ThemeId.LIQUID_GLASS -> t.copy(bg = listOf(b, lerp(b, Color.Black, .45f)), vodBg = lerp(b, Color.Black, .55f))
            ThemeId.TV_FRIEND -> friend(t, lerp(b, Color.Black, .55f), b, lerp(b, Color.White, .15f))
            else -> { val d = lerp(b, Color.Black, .45f); t.copy(bg = listOf(d, b), panel = d.copy(alpha = .94f), vodBg = d) }
        }
    }
    c.accent?.let { t = t.copy(focus = Color(it), accent = Color(it)) }
    c.accentText?.let { t = t.copy(onFocus = Color(it)) }
    c.text?.let { t = t.copy(text = Color(it), muted = Color(it).copy(alpha = .62f)) }
    return t
}

/** TV Friend from a Celestial-style gradient (dark, mid, light): a flat page between dark and mid, rows lighter towards light. */
private fun friend(t: ThemeColors, d: Color, m: Color, l: Color): ThemeColors {
    val page = lerp(d, m, .4f)
    // A touch of white too: in Theme mode › Dark all three stops are near black and the rows vanished into the page.
    val cell = lerp(lerp(page, l, .35f), Color.White, .07f)
    return t.copy(bg = listOf(page, lerp(d, m, .55f)), panel = page, cell = cell, cellDim = lerp(lerp(page, l, .25f), Color.White, .05f),
        onFocus = d, vodBg = page, vodCard = cell)
}

private fun baseColors(id: ThemeId): ThemeColors = when (id) {
    ThemeId.VALHALLA_GOLD -> ThemeColors(
        bg = listOf(Color(0xFF0D0B0A), Color(0xFF211710), Color(0xFF3A2414)),
        panel = Color(0xFF19130E), cell = Color(0xFF372619), cellDim = Color(0xFF4B3421),
        focus = Color(0xFFF5D38C), onFocus = Color(0xFF211406), accent = Color(0xFFD4A64D),
        text = Color(0xFFFFF1D8), muted = Color(0xFFC9B89A), vodBg = Color(0xFF0D0B0A), vodCard = Color(0xFF372619),
    )
    ThemeId.NORDIC_FROST -> ThemeColors(
        bg = listOf(Color(0xFF0A131B), Color(0xFF122938), Color(0xFF28475A)),
        panel = Color(0xFF10212B), cell = Color(0xFF243E50), cellDim = Color(0xFF36586B),
        focus = Color(0xFFBDEBFF), onFocus = Color(0xFF0A1D29), accent = Color(0xFF82C8EA),
        text = Color(0xFFF0FAFF), muted = Color(0xFFB1CAD8), vodBg = Color(0xFF0A131B), vodCard = Color(0xFF243E50),
    )
    ThemeId.RAGNAROK -> ThemeColors(
        bg = listOf(Color(0xFF100D0E), Color(0xFF280F15), Color(0xFF481A20)),
        panel = Color(0xFF1C1014), cell = Color(0xFF3A2025), cellDim = Color(0xFF552B30),
        focus = Color(0xFFFFB7A3), onFocus = Color(0xFF2B0D12), accent = Color(0xFFE86A63),
        text = Color(0xFFFFF0EE), muted = Color(0xFFD6B3B2), vodBg = Color(0xFF100D0E), vodCard = Color(0xFF3A2025),
    )
    ThemeId.BIFROST -> ThemeColors(
        bg = listOf(Color(0xFF0A111C), Color(0xFF221833), Color(0xFF123B3E)),
        panel = Color(0xFF141928), cell = Color(0xFF292B40), cellDim = Color(0xFF343852),
        focus = Color(0xFF97F4DE), onFocus = Color(0xFF0A2827), accent = Color(0xFFB8A0F2),
        text = Color(0xFFF0F6FF), muted = Color(0xFFB8C6D9), vodBg = Color(0xFF0A111C), vodCard = Color(0xFF292B40),
    )
    ThemeId.ODINS_SHADOW -> ThemeColors(
        bg = listOf(Color(0xFF0B0C0D), Color(0xFF202324), Color(0xFF383C40)),
        panel = Color(0xFF16191C), cell = Color(0xFF2A3034), cellDim = Color(0xFF3E464B),
        focus = Color(0xFFDBE2E8), onFocus = Color(0xFF11171C), accent = Color(0xFF9EB0BF),
        text = Color(0xFFF1F4F6), muted = Color(0xFFB2BEC8), vodBg = Color(0xFF0B0C0D), vodCard = Color(0xFF2A3034),
    )
    ThemeId.DANISH_HERITAGE -> ThemeColors(
        bg = listOf(Color(0xFF120D10), Color(0xFF30141A), Color(0xFF531D26)),
        panel = Color(0xFF221318), cell = Color(0xFF391F26), cellDim = Color(0xFF542B35),
        focus = Color(0xFFFFF1DC), onFocus = Color(0xFF2B1516), accent = Color(0xFFECA5A6),
        text = Color(0xFFFFF4EE), muted = Color(0xFFDBC0B9), vodBg = Color(0xFF120D10), vodCard = Color(0xFF391F26),
    )
    // Valhalla Nordic: warm charcoal, forged bronze and high-contrast pale gold focus.
    ThemeId.VALHALLA_NORDIC -> ThemeColors(
        bg = listOf(Color(0xFF101214), Color(0xFF201B18), Color(0xFF393027)),
        panel = Color(0xFF171513), cell = Color(0xFF352C24), cellDim = Color(0xFF514132),
        focus = Color(0xFFE8C994), onFocus = Color(0xFF17120E), accent = Color(0xFFC8A474),
        text = Color(0xFFF3E9D7), muted = Color(0xFFC8BBAA), vodBg = Color(0xFF101214), vodCard = Color(0xFF352C24),
    )
    // Valhalla Signature: cool graphite and slate, restrained champagne for interaction.
    ThemeId.VALHALLA_SIGNATURE -> ThemeColors(
        bg = listOf(Color(0xFF101319), Color(0xFF20252D), Color(0xFF313945)),
        panel = Color(0xFF171C24), cell = Color(0xFF2D3541), cellDim = Color(0xFF414C5C),
        focus = Color(0xFFF1E3C6), onFocus = Color(0xFF161A20), accent = Color(0xFFD5BE98),
        text = Color(0xFFF2F4F7), muted = Color(0xFFB1BBC9), vodBg = Color(0xFF101319), vodCard = Color(0xFF2D3541),
    )
    // Spec §6A.3: the old blue ~10% darker.
    ThemeId.CELESTIAL_GLASS -> ThemeColors(
        bg = listOf(Color(0xFF0A1753), Color(0xFF1A39A6), Color(0xFF3459CA)),
        panel = Color(0xF0071040), cell = Color(0x8C3F63CF), cellDim = Color(0x59365ABD),
        focus = Color(0xFFEEF3FF), onFocus = Color(0xFF0A1753), accent = Color(0xFFE5A00D),
        text = Color.White, muted = Color(0x9EFFFFFF), vodBg = Color(0xFF0A1440), vodCard = Color(0xFF16245E),
    )
    // Spec §6A.4: light top band, dark grid panel (also the selected tab), yellow focus.
    ThemeId.CELESTIAL_PLUS -> ThemeColors(
        bg = listOf(Color(0xFF2C64D8), Color(0xFF3F7BEA)),
        panel = Color(0xFF1A3696), cell = Color(0xFF2550C8), cellDim = Color(0xFF2F5BD4),
        focus = Color(0xFFF2C94C), onFocus = Color(0xFF0A1A5C), accent = Color(0xFFE5A00D),
        text = Color.White, muted = Color(0xB3FFFFFF), vodBg = Color(0xFF173A9E), vodCard = Color(0xFF2550C8),
    )
    // Spec §6A.5: pale sky, navy number cells, royal-blue name cells, yellow focus.
    ThemeId.CELESTIAL_RETRO -> ThemeColors(
        bg = listOf(Color(0xFFB9D3F2), Color(0xFFE6F0FB)),
        panel = Color(0xFF15257A), cell = Color(0xFF1F3FBF), cellDim = Color(0xFF2546C8),
        focus = Color(0xFFFFCC33), onFocus = Color(0xFF15257A), accent = Color(0xFFE5A00D),
        text = Color.White, muted = Color(0xFF8FA6D9), vodBg = Color(0xFF15257A), vodCard = Color(0xFF1F3FBF),
    )
    // Spec §6A.6: tints over a sharp teal-to-violet backdrop; panels are glass (see Glass.kt).
    ThemeId.LIQUID_GLASS -> ThemeColors(
        bg = listOf(Color(0xFF0FB5BA), Color(0xFF7A3CF0)),
        panel = Color(0x2EFFFFFF), cell = Color(0x26FFFFFF), cellDim = Color(0x1AFFFFFF),
        focus = Color(0xE6FFFFFF), onFocus = Color(0xFF1A1440), accent = Color(0xFFFFB347),
        text = Color.White, muted = Color(0xB3FFFFFF), vodBg = Color(0xFF2A2A6A), vodCard = Color(0x26FFFFFF),
    )
    // Spec §6A.7: green blade, silver side blades (drawn in XcubeFrame), pale-green glossy focus.
    ThemeId.XCUBE_180 -> ThemeColors(
        bg = listOf(Color(0xFF2E8B1E), Color(0xFF5DBB3A), Color(0xFF7BD34A)),
        panel = Color(0xCC1F6A14), cell = Color(0x00000000), cellDim = Color(0x26FFFFFF),
        focus = Color(0xFFE8F5D8), onFocus = Color(0xFF1A3A0E), accent = Color(0xFFE9D58A),
        text = Color.White, muted = Color(0xCCFFFFFF), vodBg = Color(0xFF2E8B1E), vodCard = Color(0x33FFFFFF),
    )
    // Teletext: the eight teletext colours on black; blue bands, yellow focus, cyan for the quieter text.
    ThemeId.TELETEXT -> ThemeColors(
        bg = listOf(Color.Black, Color.Black),
        panel = Color.Black, cell = Color(0xFF0000AA), cellDim = Color(0xFF00005A),
        focus = Color(0xFFFFFF00), onFocus = Color.Black, accent = Color(0xFF00FFFF),
        text = Color.White, muted = Color(0xFF00FFFF), vodBg = Color.Black, vodCard = Color(0xFF0000AA),
    )
    // TV Friend: Celestial Glass's blue as a flat page, lighter rows, Celestial's pale focus with navy text.
    ThemeId.TV_FRIEND -> friend(ThemeColors(
        bg = emptyList(), panel = Color.Unspecified, cell = Color.Unspecified, cellDim = Color.Unspecified,
        focus = Color(0xFFEEF3FF), onFocus = Color.Unspecified, accent = Color(0xFF8FA2FF),
        text = Color.White, muted = Color(0xFFB4B9D9), vodBg = Color.Unspecified, vodCard = Color.Unspecified,
    ), Color(0xFF0A1753), Color(0xFF1A39A6), Color(0xFF3459CA))
    // Celestial Q (Sky Q look): bright royal blue, a darker left column (panel), white focus with blue text.
    ThemeId.CELESTIAL_Q -> ThemeColors(
        bg = listOf(Color(0xFF1A63D6), Color(0xFF0C3FA8)),
        // cellDim is drawn at 35% alpha: black made the guide too dark (user, 15 Dec); a lighter blue keeps Sky Q's bright cells.
        panel = Color(0xFF0B3A9C), cell = Color(0x00000000), cellDim = Color(0xFF3B7FE6),
        focus = Color(0xFFEEF3FF), onFocus = Color(0xFF0C3FA8), accent = Color(0xFF7FC4FF),
        text = Color.White, muted = Color(0xCCFFFFFF), vodBg = Color(0xFF1450C2), vodCard = Color(0xFF1F5ACB),
    )
    // Spec §6A.8: deep blue, white text that glows when focused; no cell boxes.
    ThemeId.GAMESTATION -> ThemeColors(
        bg = listOf(Color(0xFF0B2A5A), Color(0xFF0E5C8C)),
        panel = Color(0xF00B2A5A), cell = Color(0x26FFFFFF), cellDim = Color(0x14FFFFFF),
        focus = Color.White, onFocus = Color(0xFF0B2A5A), accent = Color(0xFF99D9FF),
        text = Color.White, muted = Color(0x8CFFFFFF), vodBg = Color(0xFF0B2A5A), vodCard = Color(0x26FFFFFF),
    )
}

data class Theme(val id: ThemeId, val colors: ThemeColors)

fun themeOf(id: ThemeId, colour: ThemeColour = ThemeColour.DEFAULT, dark: Boolean = false, custom: CustomColours? = null) = Theme(id, colorsOf(id, colour, dark, custom))

val LocalTheme = staticCompositionLocalOf { themeOf(ThemeId.VALHALLA_GOLD) }

/** Celestial Glass, Liquid Glass and TV Friend use Inter (the website's font), Teletext the Bedstead teletext font; the others keep the TV's default font. */
fun themeFont(id: ThemeId): androidx.compose.ui.text.font.FontFamily? = when (id) {
    ThemeId.VALHALLA_GOLD, ThemeId.NORDIC_FROST, ThemeId.RAGNAROK, ThemeId.BIFROST, ThemeId.ODINS_SHADOW, ThemeId.DANISH_HERITAGE,
    ThemeId.VALHALLA_NORDIC, ThemeId.VALHALLA_SIGNATURE,
    ThemeId.CELESTIAL_GLASS, ThemeId.LIQUID_GLASS, ThemeId.TV_FRIEND, ThemeId.CELESTIAL_Q -> Inter
    ThemeId.TELETEXT -> Bedstead
    else -> null
}

/** Bedstead (public domain), a copy of the SAA5050 teletext character set. */
val Bedstead = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(org.imdtv.iptvtv.R.font.bedstead))

/** Inter, one variable font file at the weights the app uses. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Inter = androidx.compose.ui.text.font.FontFamily(listOf(400, 500, 600, 700, 800).map { w ->
    androidx.compose.ui.text.font.Font(org.imdtv.iptvtv.R.font.inter, androidx.compose.ui.text.font.FontWeight(w),
        variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
})
