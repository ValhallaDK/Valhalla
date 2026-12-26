package org.imdtv.iptvtv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** Dannebrog, drawn natively at the 37:28 proportions so it works on every Android TV. */
@Composable
private fun DanishFlag(height: Dp) {
    Canvas(Modifier.size(width = height * (37f / 28f), height = height)) {
        drawRect(Color(0xFFC60C30))
        drawRect(Color.White, Offset(size.width * 12f / 37f, 0f), Size(size.width * 4f / 37f, size.height))
        drawRect(Color.White, Offset(0f, size.height * 12f / 28f), Size(size.width, size.height * 4f / 28f))
    }
}

/** A legible origin line, not an interactive control. The flag is decorative next to the localized label. */
@Composable
fun DanishIdentity(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    color: Color = LocalTheme.current.colors.text,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        DanishFlag(if (compact) 10.dp else 16.dp)
        Text(stringResource(R.string.valhalla_danish_tv), color = color,
            fontSize = if (compact) 10.sp else 15.sp, fontWeight = FontWeight.SemiBold,
            letterSpacing = if (compact) 0.3.sp else 0.9.sp, maxLines = 1)
    }
}

/** Stacked to keep the main top-menu navigation clear while strengthening the brand. */
@Composable
fun ValhallaBrandLockup(modifier: Modifier = Modifier, logoHeight: Dp = 28.dp) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        AppLogo(Modifier.height(logoHeight))
        DanishIdentity(compact = true, color = LocalTheme.current.colors.text)
    }
}
