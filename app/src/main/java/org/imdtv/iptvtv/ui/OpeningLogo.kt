package org.imdtv.iptvtv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R

/** A static launch cover, not a timed intro. It remains only until the initial screen can be drawn. */
class Opening(play: Boolean) {
    var showing by mutableStateOf(play)
        private set
    fun finish() { showing = false }
}

/** All actual start destinations (including Setup and directly playing a channel) are ready. */
internal fun startupReady(stack: List<Screen>): Boolean =
    stack.isNotEmpty() && stack.last() != Screen.Loading

/** Delay heavy screen composition until its destination is known, not until an animation has finished.
 * Keep the last startup image over the first composed frames, then remove it without a timed transition.
 */
fun ComponentActivity.setContentAfterLogo(opening: Opening, ready: @Composable () -> Boolean, content: @Composable () -> Unit) = setContent {
    val isReady = ready()
    Box(Modifier.fillMaxSize()) {
        if (isReady || !opening.showing) content()
        if (opening.showing) {
            OpeningLogo()
            LaunchedEffect(isReady) {
                if (isReady) {
                    withFrameNanos { }
                    withFrameNanos { }
                    opening.finish()
                }
            }
        }
    }
}

@Composable
private fun OpeningLogo() {
    Box(Modifier.fillMaxSize().background(colorResource(R.color.valhalla_splash_background))) {
        Column(Modifier.align(Alignment.Center).fillMaxWidth(.56f),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Image(painterResource(R.drawable.valhalla_emblem), contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(192.dp))
            Text(stringResource(R.string.app_name), color = Color(0xFFEACD94), fontSize = 30.sp,
                fontWeight = FontWeight.Bold)
            DanishIdentity(color = Color(0xFFEACD94))
        }
    }
}
