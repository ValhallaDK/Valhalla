package org.imdtv.iptvtv.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import org.imdtv.iptvtv.data.settings.ThemeId

/**
 * Quiet, static detailing behind the content. No extra focus nodes, animated backgrounds, image
 * downloads or blur passes. Drawn with the existing cached premium-theme background.
 */
internal fun DrawScope.drawPremiumDetails(theme: Theme) {
    if (!theme.id.isPremium) return
    val accent = theme.colors.accent
    val w = size.width
    val h = size.height
    val unit = minOf(w, h)
    val px = 1.dp.toPx()
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, alpha: Float = .14f, weight: Float = 1f) =
        drawLine(accent.copy(alpha = alpha), Offset(x1, y1), Offset(x2, y2), px * weight)
    when (theme.id) {
        ThemeId.VALHALLA_GOLD, ThemeId.VALHALLA_NORDIC -> {
            // Interlocking Nordic diamonds / knotwork in the outer corners.
            for (i in 0..2) {
                val d = unit * (.025f * i)
                val reach = unit * .25f
                line(w - reach - d, 0f, w - d, reach)
                line(w - d, reach, w - reach - d, reach * 2)
                line(0f, h - unit * .15f - d, unit * .15f + d, h)
            }
        }
        ThemeId.NORDIC_FROST -> {
            // Crystalline branches, like frost on a dark window.
            val k = unit * .20f
            for (i in 0..2) {
                val x = w - unit * (.06f + i * .06f)
                line(x, 0f, x - k, k, .20f)
                line(x - k * .5f, k * .5f, x - k * .85f, k * .23f)
                line(x - k * .5f, k * .5f, x - k * .28f, k * .84f)
            }
            line(0f, h - k, k, h, .18f)
        }
        ThemeId.RAGNAROK -> {
            // Forged-steel strokes and a quiet ember edge.
            for (i in 0..3) {
                val d = unit * (.045f * i)
                line(w - unit * .22f - d, 0f, w, unit * .22f + d, .20f, 1.4f)
                line(0f, h - unit * .12f - d, unit * .12f + d, h)
            }
        }
        ThemeId.BIFROST -> {
            // Wide static aurora arcs at the top-right rather than animated lights.
            for (i in 0..2) {
                val shift = unit * .055f * i
                drawArc(accent.copy(alpha = .14f + i * .025f), startAngle = 195f, sweepAngle = 155f,
                    useCenter = false, topLeft = Offset(w - unit * .70f + shift, -unit * .26f + shift),
                    size = Size(unit * .90f, unit * .48f), style = Stroke(px * (1f + i * .5f)))
            }
            line(0f, h - unit * .08f, unit * .27f, h, .12f)
        }
        ThemeId.ODINS_SHADOW -> {
            // Abstract rune-like stave marks; decorative geometry, not text.
            val k = unit * .046f
            for (i in 0..3) {
                val x = w - unit * .055f - i * k * 1.45f
                val y = unit * .055f
                line(x, y, x, y + k * 1.7f, .20f)
                line(x, y + k * .45f, x + k * .55f, y, .20f)
                line(x, y + k * .45f, x + k * .55f, y + k * .90f, .20f)
            }
            line(0f, h - unit * .08f, unit * .23f, h - unit * .08f)
        }
        ThemeId.DANISH_HERITAGE -> {
            // Longship-inspired curves and a restrained Nordic cross at the outer edge.
            val x = w - unit * .16f
            val y = unit * .06f
            line(x, y, x, y + unit * .16f, .19f)
            line(x - unit * .10f, y + unit * .06f, x + unit * .10f, y + unit * .06f, .19f)
            val k = unit * .10f
            line(0f, h - k, k * .65f, h - k * .35f, .22f)
            line(k * .65f, h - k * .35f, k * 2.4f, h - k * .35f, .22f)
            line(k * 2.4f, h - k * .35f, k * 2.9f, h - k, .22f)
            line(k * 1.45f, h - k * .35f, k * 1.45f, h - k * 1.45f)
            line(k * 1.45f, h - k * 1.45f, k * 2.2f, h - k * .65f)
        }
        else -> {
            // Retired Signature's quiet perimeter accent, for internal compatibility.
            line(24.dp.toPx(), 68.dp.toPx(), (w - 24.dp.toPx()).coerceAtLeast(24.dp.toPx()), 68.dp.toPx())
        }
    }
}
