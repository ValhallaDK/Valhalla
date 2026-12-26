package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import org.imdtv.iptvtv.R
import androidx.compose.ui.unit.dp

/** The logo's animation when the app opens from cold. A key or a tap skips it. */
class Opening(play: Boolean) {
    enum class Phase { PLAYING, COVERING, GONE }
    var phase by mutableStateOf(if (play) Phase.PLAYING else Phase.GONE)
    val playing get() = phase == Phase.PLAYING
    fun end() { if (playing) phase = Phase.COVERING }
    /** Not this time: the screens start at once. */
    fun skip() { if (playing) phase = Phase.GONE }
}

/** Only where the app doesn't open straight onto the last channel. */
internal fun opensWithLogo(start: List<Screen>) = start.lastOrNull() !is Screen.Player

/** Build the app under the finished logo, then fade it to avoid stuttering on TV hardware. */
fun ComponentActivity.setContentAfterLogo(opening: Opening, content: @Composable () -> Unit) = setContent {
    Box(Modifier.fillMaxSize()) {
        if (!opening.playing) content()
        if (opening.phase != Opening.Phase.GONE) OpeningLogo(opening)
    }
}

internal data class OpeningFrame(val opacity: Float, val scale: Float)
internal const val OPENING_MS = 2_550
private val easeOut = CubicBezierEasing(.2f, .75f, .2f, 1f)

internal fun openingFrame(ms: Float): OpeningFrame {
    val reveal = easeOut.transform((ms / 950f).coerceIn(0f, 1f))
    return OpeningFrame(reveal, .92f + .08f * reveal)
}

@Composable
private fun OpeningLogo(opening: Opening) {
    val ms = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        ms.animateTo(OPENING_MS.toFloat(), tween(OPENING_MS, easing = LinearEasing))
        opening.end()
    }
    LaunchedEffect(opening.phase) {
        if (opening.phase != Opening.Phase.COVERING) return@LaunchedEffect
        ms.snapTo(OPENING_MS.toFloat())
        withFrameNanos { }; withFrameNanos { }
        fade.animateTo(0f, tween(250))
        opening.phase = Opening.Phase.GONE
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }
        .background(Brush.linearGradient(listOf(Color(0xFF101214), Color(0xFF201B18), Color(0xFF393027))))) {
        Column(Modifier.align(Alignment.Center).fillMaxWidth(.56f).graphicsLayer {
            val frame = openingFrame(ms.value)
            alpha = frame.opacity
            scaleX = frame.scale
            scaleY = frame.scale
        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Image(painterResource(R.drawable.valhalla_wordmark), contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.fillMaxWidth())
            DanishIdentity(color = Color(0xFFEACD94))
        }
    }
}
