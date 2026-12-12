package com.tvatlas.player.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ExitConfirmationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun phoneStillSupportsExplicitTouchDecisions() {
        var exited = false
        var cancelled = false
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides false) {
            ExitConfirmation({ cancelled = true }, { exited = true })
        } } }
        compose.onNodeWithText("继续观看").performClick()
        compose.runOnIdle { assertTrue(cancelled); assertFalse(exited) }
        compose.onNodeWithText("退出 APP").performClick()
        compose.runOnIdle { assertTrue(exited) }
    }

    @Test fun hardwareKeysChooseExactlyOneActionAndRestoreLiveDrawerFocus() {
        var prompt by mutableStateOf(false)
        var restore by mutableStateOf(true)
        var drawer by mutableStateOf(true)
        var stopped = 0
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides true) {
            if (drawer) LiveNavigationDrawer(onDismiss = { drawer = false },
                onExit = { prompt = true }, restoreExitFocus = restore,
                onExitFocusRestored = { restore = false }) { Text("直播") }
            if (prompt) ExitConfirmation({ restore = true; prompt = false }, { stopped++; prompt = false })
        } } }
        requireFocus("menu-exit-action")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        requireFocus("exit-confirm")
        holdSelect()
        requireFocus("exit-confirm")
        compose.runOnIdle { assertEquals(0, stopped) }
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        requireFocus("menu-exit-action")
        compose.runOnIdle { assertTrue(drawer); assertEquals(0, stopped) }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        requireFocus("exit-confirm")
        key(KeyEvent.KEYCODE_BACK)
        requireFocus("menu-exit-action")
        compose.runOnIdle { assertTrue(drawer); assertEquals(0, stopped) }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        requireFocus("exit-confirm")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(5000) { stopped == 1 }
        compose.onNodeWithTag("exit-confirm").assertDoesNotExist()
    }

    @Test fun homeBackKeepsThePreviouslyFocusedElement() {
        var prompt by mutableStateOf(false)
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides true) {
            val prior = remember { FocusRequester() }
            BackHandler(!prompt) { prompt = true }
            TvTextButton(onClick = {}, modifier = Modifier.focusRequester(prior).testTag("home-prior")) { Text("继续看电影") }
            LaunchedEffect(Unit) { withFrameNanos { }; prior.requestFocus() }
            if (prompt) ExitConfirmation({ prompt = false }) { error("Back must not confirm exit") }
        } } }
        requireFocus("home-prior")
        key(KeyEvent.KEYCODE_BACK)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_BACK)
        requireFocus("home-prior")
        compose.onNodeWithTag("exit-cancel").assertDoesNotExist()
    }

    @Test fun alternateRemoteDirectionsAndConfirmWorkInTheRealDialog() {
        var prompt by mutableStateOf(true)
        var exits = 0
        var cancellations = 0
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides true) {
            if (prompt) ExitConfirmation({ cancellations++; prompt = false }, { exits++; prompt = false })
        } } }
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        requireFocus("exit-confirm")
        key(KeyEvent.KEYCODE_DPAD_UP)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_NUMPAD_6)
        requireFocus("exit-confirm")
        key(KeyEvent.KEYCODE_NUMPAD_4)
        requireFocus("exit-cancel")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        requireFocus("exit-confirm")
        key(KeyEvent.KEYCODE_BUTTON_A)
        compose.waitUntil(5000) { exits == 1 }
        compose.runOnIdle { assertEquals(0, cancellations) }
    }

    @Test fun remoteCanChooseExitWhenVendorReportsTouchMode() {
        var prompt by mutableStateOf(true)
        var exits = 0
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides false) {
            if (prompt) ExitConfirmation({ prompt = false }, { exits++; prompt = false })
        } } }
        compose.onNodeWithTag("exit-cancel").assertExists()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag("exit-confirm").assertIsSelected()
        key(KeyEvent.KEYCODE_ENTER)
        compose.waitUntil(5000) { exits == 1 }
    }

    private fun requireFocus(tag: String) {
        compose.waitUntil(5000) { runCatching { compose.onNodeWithTag(tag).assertIsFocused() }.isSuccess }
        compose.onNodeWithTag(tag).assertIsFocused()
    }

    private fun key(code: Int) { InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code) }

    private fun holdSelect() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val start = SystemClock.uptimeMillis()
        val code = KeyEvent.KEYCODE_DPAD_CENTER
        instrumentation.sendKeySync(KeyEvent(start, start, KeyEvent.ACTION_DOWN, code, 0))
        instrumentation.sendKeySync(KeyEvent(start, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1))
        instrumentation.sendKeySync(KeyEvent(start, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
    }
}
