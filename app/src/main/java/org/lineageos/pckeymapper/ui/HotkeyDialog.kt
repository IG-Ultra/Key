package org.lineageos.pckeymapper.ui

import android.view.KeyEvent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.lineageos.pckeymapper.R
import org.lineageos.pckeymapper.core.Hotkey
import org.lineageos.pckeymapper.core.MetaMasks

@Composable
fun HotkeyDialog(onDismiss: () -> Unit, onPicked: (Hotkey) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            IconBadge(
                Icons.Outlined.Keyboard,
                size = 56.dp,
                shape = RoundedCornerShape(18.dp),
                container = MaterialTheme.colorScheme.primaryContainer,
                content = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        },
        title = { Text(stringResource(R.string.hotkey_dialog_title), fontWeight = FontWeight.SemiBold) },
        text = {
            Box(
                Modifier.fillMaxWidth().focusRequester(focus).focusable().onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    val hotkey = buildHotkey(key)
                    if (key.action == KeyEvent.ACTION_DOWN && hotkey != null) onPicked(hotkey)
                    true
                },
            ) {
                ListeningBox()
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ListeningBox() {
    val pulse by rememberInfiniteTransition(label = "listening").animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "pulse",
    )
    Surface(shape = RowShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.graphicsLayer { scaleX = pulse; scaleY = pulse }) {
                IconBadge(Icons.Outlined.Keyboard, size = 48.dp, shape = CircleShape)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.hotkey_dialog_text),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun buildHotkey(key: KeyEvent): Hotkey? {
    val meta = key.metaState and MetaMasks.CHORD
    if (KeyEvent.isModifierKey(key.keyCode) || meta == 0) return null
    return Hotkey(meta, key.keyCode)
}
