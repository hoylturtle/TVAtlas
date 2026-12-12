package com.tvatlas.player.ui

import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.flow.first

internal enum class ExitOrigin { HOME, LIVE_MENU, PAGE_MENU }

@Composable internal fun ExitConfirmation(onCancel: () -> Unit, onExit: () -> Unit) {
    val tv = atlasTv()
    AlertDialog(onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = !tv),
        title = { Text("退出 TVAtlas？") },
        text = { Text(if (tv) "退出后将停止播放。用方向键切换选项。" else "退出后将停止播放。") },
        confirmButton = { TvExitActions(tv, onCancel, onExit) })
}

@Composable private fun TvExitActions(tv: Boolean, onCancel: () -> Unit, onExit: () -> Unit) {
    val stay = remember { FocusRequester() }
    val exit = remember { FocusRequester() }
    val press = remember { DecisionPress() }
    var exitSelected by remember { mutableStateOf(false) }
    var remoteUsed by remember { mutableStateOf(false) }
    val cancelAction by rememberUpdatedState(onCancel)
    val exitAction by rememberUpdatedState(onExit)

    fun handle(key: KeyEvent): Boolean {
        return when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_NUMPAD_4, KeyEvent.KEYCODE_NUMPAD_8,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_NUMPAD_6, KeyEvent.KEYCODE_NUMPAD_2 -> {
                if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0 && !key.isCanceled) {
                    val selectExit = key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || key.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                        key.keyCode == KeyEvent.KEYCODE_NUMPAD_6 || key.keyCode == KeyEvent.KEYCODE_NUMPAD_2
                    press.clear()
                    remoteUsed = true
                    exitSelected = selectExit
                    (if (selectExit) exit else stay).requestFocus()
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                when (key.action) {
                    KeyEvent.ACTION_DOWN -> if (key.repeatCount == 0 && !key.isCanceled) {
                        press.keyCode = key.keyCode
                        press.downEventTime = key.eventTime
                        press.deviceId = key.deviceId
                        press.exitSelected = exitSelected
                        press.repeated = false
                    } else press.repeated = true
                    KeyEvent.ACTION_UP -> {
                        // Some remote/input bridges do not preserve downTime on release.
                        // Match the source and measure from the actual observed ACTION_DOWN.
                        val held = key.eventTime - press.downEventTime
                        val activate = press.keyCode == key.keyCode && press.deviceId == key.deviceId &&
                            press.exitSelected == exitSelected && !press.repeated && !key.isCanceled &&
                            held >= 0 && held < ViewConfiguration.getLongPressTimeout()
                        press.clear()
                        if (activate) {
                            if (exitSelected) exitAction() else cancelAction()
                        }
                    }
                }
                true
            }
            else -> false
        }
    }

    // A physical remote can deliver events before any Compose child has focus
    // (or after the box reenters touch mode). Handle decisions at this dialog
    // window, never at the underlying Activity or another navigation layer.
    val view = LocalView.current
    val dialogWindow = remember(view) {
        generateSequence(view) { it.parent as? View }
            .filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
    }
    val currentHandler by rememberUpdatedState<(KeyEvent) -> Boolean>(::handle)
    DisposableEffect(dialogWindow) {
        val previous = dialogWindow?.callback
        if (dialogWindow == null || previous == null) return@DisposableEffect onDispose {}
        val callback = object : Window.Callback by previous {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                currentHandler(event) || previous.dispatchKeyEvent(event)
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) press.clear()
                previous.onWindowFocusChanged(hasFocus)
            }
        }
        dialogWindow.callback = callback
        onDispose { if (dialogWindow.callback === callback) dialogWindow.callback = previous }
    }

    fun focusChanged(hasFocus: Boolean, selected: Boolean) {
        if (hasFocus && exitSelected != selected) {
            press.clear()
            exitSelected = selected
        }
    }
    Row(modifier = Modifier.onPreviewKeyEvent { currentHandler(it.nativeKeyEvent) },
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExitDecisionButton("继续观看", "exit-cancel", tv || remoteUsed, !exitSelected, onCancel, Modifier
            .focusProperties { left = FocusRequester.Cancel; right = exit; up = FocusRequester.Cancel; down = exit }
            .focusRequester(stay).onFocusChanged { focusChanged(it.isFocused, false) })
        ExitDecisionButton("退出 APP", "exit-confirm", tv || remoteUsed, exitSelected, onExit, Modifier
            .focusProperties { left = stay; right = FocusRequester.Cancel; up = stay; down = FocusRequester.Cancel }
            .focusRequester(exit).onFocusChanged { focusChanged(it.isFocused, true) })
    }
    RequestTvActionFocus(stay, tv)
}

private class DecisionPress {
    var keyCode: Int? = null
    var downEventTime: Long = 0
    var deviceId: Int = 0
    var exitSelected = false
    var repeated = false
    fun clear() { keyCode = null; repeated = false }
}

@Composable private fun ExitDecisionButton(label: String, tag: String, highlight: Boolean, choiceSelected: Boolean, action: () -> Unit, modifier: Modifier) {
    val palette = MaterialTheme.colorScheme
    TextButton(onClick = action, modifier = modifier.testTag(tag).then(
        if (highlight) Modifier.heightIn(min = 48.dp).semantics { selected = choiceSelected } else Modifier
    ), colors = if (highlight) ButtonDefaults.textButtonColors(
        containerColor = if (choiceSelected) palette.primary else palette.surfaceVariant,
        contentColor = if (choiceSelected) palette.onPrimary else palette.onSurfaceVariant,
    ) else ButtonDefaults.textButtonColors(contentColor = palette.onSurface)) { Text(label) }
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
