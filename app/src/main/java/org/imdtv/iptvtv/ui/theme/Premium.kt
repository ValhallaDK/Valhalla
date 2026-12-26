package org.imdtv.iptvtv.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import org.imdtv.iptvtv.data.settings.ThemeId

/**
 * Very light, static detailing behind the content. No extra focus nodes, bitmap allocation,
 * animation, or blur pass: the guide must remain responsive on low-powered TV boxes.
 */
internal fun DrawScope.drawPremiumDetails(theme: Theme) {
    if (!theme.id.isPremium) return
    val accent = theme.colors.accent
    val w = size.width
    val h = size.height
    val unit = minOf(w, h)
    if (theme.id == ThemeId.VALHALLA_NORDIC) {
        // Angular, interlocking geometry, kept at the outer edges so it never competes with text.
        for (i in 0..2) {
            val d = unit * (.025f * i)
            val a = accent.copy(alpha = .14f)
            val reach = unit * .25f
            drawLine(a, Offset(w - reach - d, 0f), Offset(w - d, reach), 1.dp.toPx())
            drawLine(a, Offset(w - d, reach), Offset(w - reach - d, reach * 2), 1.dp.toPx())
            drawLine(a, Offset(0f, h - unit * .15f - d), Offset(unit * .15f + d, h), 1.dp.toPx())
        }
    } else {
        // Signature: a single quiet perimeter accent, rather than a decorative pattern.
        drawLine(accent.copy(alpha = .13f), Offset(24.dp.toPx(), 68.dp.toPx()),
            Offset((w - 24.dp.toPx()).coerceAtLeast(24.dp.toPx()), 68.dp.toPx()), 1.dp.toPx())
    }
}
