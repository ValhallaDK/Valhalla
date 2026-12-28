package org.imdtv.iptvtv.ui

import android.content.Context
import android.view.InputDevice
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.isTv

/** Chromebook, tablets/phones, and a TV with a mouse connected. Keep remote-only layouts unchanged. */
val LocalPointerNavigation = staticCompositionLocalOf { false }

internal fun pointerNavigation(context: Context): Boolean = !isTv(context) ||
    runCatching { InputDevice.getDeviceIds().any { id -> InputDevice.getDevice(id)?.supportsSource(InputDevice.SOURCE_MOUSE) == true } }.getOrDefault(false)

/** No accidental exit button on the app's home/root tabs, nor a permanent control over the video. */
internal fun pointerBackVisible(top: Screen, stackSize: Int, vodGridOpen: Boolean): Boolean =
    top != Screen.Loading && top !is Screen.Player &&
        (top is Screen.Setup || top is Screen.Settings || stackSize > 1 || top == Screen.Vod && vodGridOpen)

/** Click/tap without taking D-pad focus; invoke the same Back handler as Android, or a dialog's dismiss action. */
@Composable
internal fun PointerBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.pointer_back)
    Box(modifier.size(42.dp).clip(CircleShape).background(Color(0xE625272C))
        .border(1.dp, Color(0x80FFFFFF), CircleShape)
        .focusProperties { canFocus = false }.clickable(role = Role.Button, onClick = onBack)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text("‹", fontSize = 31.sp, color = Color.White)
    }
}
