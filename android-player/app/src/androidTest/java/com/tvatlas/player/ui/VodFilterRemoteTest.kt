package com.tvatlas.player.ui

import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.tvatlas.core.vod.VodFilter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VodFilterRemoteTest {
    @get:Rule val compose = createComposeRule()

    @Test fun filterHasSafeInitialFocusAndBackRestoresTheLauncher() {
        var open by mutableStateOf(false)
        var restore by mutableStateOf(true)
        var applied = 0
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides true) {
            val filterFocus = remember { FocusRequester() }
            fun close() { open = false; restore = true }
            VodLibraryToolbar("影视片库", "", false, onFilter = { open = true; restore = false },
                filterModifier = Modifier.focusRequester(filterFocus))
            RequestTvActionFocus(filterFocus, restore) { restore = false }
            if (open) VodFilterDialog(VodFilter(), ::close) { applied++; close() }
        } } }
        focus("vod-filter-open"); key(KeyEvent.KEYCODE_DPAD_CENTER)
        focus("vod-filter-cancel"); key(KeyEvent.KEYCODE_BACK)
        focus("vod-filter-open"); key(KeyEvent.KEYCODE_DPAD_CENTER)
        focus("vod-filter-cancel"); key(KeyEvent.KEYCODE_DPAD_CENTER)
        focus("vod-filter-open")
        compose.onNodeWithTag("vod-filter-cancel").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, applied) }
    }

    private fun key(code: Int) = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)

    private fun focus(tag: String) {
        compose.waitUntil(5000) { runCatching { compose.onNodeWithTag(tag).assertIsFocused() }.isSuccess }
        compose.onNodeWithTag(tag).assertIsFocused()
    }
}
