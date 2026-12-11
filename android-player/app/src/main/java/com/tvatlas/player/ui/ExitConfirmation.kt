package com.tvatlas.player.ui

import android.view.KeyEvent as AndroidKeyEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.first

internal enum class ExitOrigin { HOME, LIVE_MENU, PAGE_MENU }

@Composable internal fun ExitConfirmation(onCancel: () -> Unit, onExit: () -> Unit) {
    val tv = atlasTv()
    if (!tv) {
        AlertDialog(onDismissRequest = onCancel, title = { Text("退出 TVAtlas？") },
            text = { Text("退出后将停止播放。") },
            confirmButton = { TvTextButton(onClick = onExit) { Text("退出 APP") } },
            dismissButton = { TvTextButton(onClick = onCancel) { Text("继续观看") } })
        return
    }
    AlertDialog(onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("退出 TVAtlas？") },
        text = { Text("退出后将停止播放。") },
        confirmButton = {
            val cancel = remember { FocusRequester() }
            val exit = remember { FocusRequester() }
            // A single row keeps the explicit directions stable with larger TV fonts.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExitDecisionButton("继续观看", "exit-cancel", onCancel,
                    Modifier.focusProperties {
                        left = FocusRequester.Cancel; right = exit
                        up = FocusRequester.Cancel; down = FocusRequester.Cancel
                    }.focusRequester(cancel))
                ExitDecisionButton("退出 APP", "exit-confirm", onExit,
                    Modifier.focusProperties {
                        left = cancel; right = FocusRequester.Cancel
                        up = FocusRequester.Cancel; down = FocusRequester.Cancel
                    }.focusRequester(exit))
            }
            RequestTvActionFocus(cancel, true)
        })
}

/** A press belongs to one focused decision: never activate on a held/repeated key
 * or on the release of the key which opened the dialog. */
private class DecisionPress {
    var keyCode: Int? = null
    var repeated = false
}

@Composable private fun ExitDecisionButton(label: String, tag: String, action: () -> Unit, modifier: Modifier) {
    val press = remember { DecisionPress() }
    TvTextButton(onClick = action, modifier = modifier.testTag(tag)
        .onFocusChanged { if (!it.isFocused) press.keyCode = null }
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            when (key.keyCode) {
                AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER,
                AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, AndroidKeyEvent.KEYCODE_BUTTON_A -> {
                    when (key.action) {
                        AndroidKeyEvent.ACTION_DOWN -> if (key.repeatCount == 0) {
                            press.keyCode = key.keyCode
                            press.repeated = false
                        } else press.repeated = true
                        AndroidKeyEvent.ACTION_UP -> {
                            val activate = press.keyCode == key.keyCode && !press.repeated && !key.isCanceled &&
                                key.eventTime - key.downTime < ViewConfiguration.getLongPressTimeout()
                            press.keyCode = null
                            if (activate) action()
                        }
                    }
                    true
                }
                else -> false
            }
        }) { Text(label) }
}

@Composable internal fun RequestTvActionFocus(requester: FocusRequester, request: Boolean, onDone: () -> Unit = {}) {
    val window = LocalWindowInfo.current
    LaunchedEffect(window, request) {
        if (!request) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        withFrameNanos { }
        requester.requestFocus()
        onDone()
    }
}

/** Restores a retained menu's actual invoking button, not the menu's default item. */
@Composable internal fun ExitMenuAction(
    onClick: () -> Unit, modifier: Modifier = Modifier, restoreFocus: Boolean = false, onRestored: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    TvTextButton(onClick = onClick, modifier = modifier.focusRequester(focus).testTag("menu-exit-action")) { Text("退出应用") }
    RequestTvActionFocus(focus, restoreFocus, onRestored)
}
