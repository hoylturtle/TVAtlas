package com.tvatlas.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.tvatlas.core.model.*
import com.tvatlas.core.routing.RuleConfig
import com.tvatlas.player.storage.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlaylistBundleTest {
    @get:Rule val compose = createComposeRule()
    @Test fun tvShowsSourceListAndItsChannelPreviewTogether() {
        val playlist = DefaultPlaylists.entries.first()
        val channel = Channel("jade", "翡翠台", "香港 · 综合", streams = listOf(Stream("s", "https://example.com/live", playlist.id)))
        val library = Library(DefaultPlaylists.entries, listOf(channel), emptyList(), RuleConfig())
        compose.setContent { MaterialTheme { CompositionLocalProvider(LocalTvMode provides true) { PlaylistPage(library, false, {}, {}, {}) } } }
        compose.onAllNodesWithText("TVAtlas 默认频道").assertCountEquals(2)
        compose.onNodeWithText("翡翠台").assertIsDisplayed()
        compose.onNodeWithText("1 个频道 · 订阅详情").assertIsDisplayed()
    }
    @Test fun existingBuiltInSourcesShowOneSubscriptionAndCustomSourceStaysSeparate() {
        val custom = Playlist("custom", "用户测试订阅", "https://example.com/channels.m3u")
        val library = Library(DefaultPlaylists.entries + custom, emptyList(), emptyList(), RuleConfig())
        var allRefreshed = false
        var customRefreshed = false
        // This regression checks the single-pane touch layout even when the host is TV.
        compose.setContent { MaterialTheme { CompositionLocalProvider(LocalTvMode provides false) {
            PlaylistPage(library, false, {}, { customRefreshed = it.id == custom.id }, { allRefreshed = true })
        } } }
        compose.onAllNodesWithText("TVAtlas 默认频道").assertCountEquals(1)
        compose.onNodeWithText("TVB Plus 官方（实验）").assertDoesNotExist()
        compose.onNodeWithText("ViuTV 官方（实验）").assertDoesNotExist()
        compose.onNodeWithText("查看内置线路详情").performScrollTo().performClick()
        compose.onNodeWithText("内置订阅详情").assertIsDisplayed()
        compose.onNodeWithText("翡翠台官方（实验）").assertExists()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("刷新订阅").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(allRefreshed) }
        compose.onNodeWithText("用户测试订阅").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("刷新", substring = false).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(customRefreshed) }
    }
    @Test fun sourceLibraryActionPassesOnlyTheSelectedProvider() {
        val library = Library(emptyList(), emptyList(), emptyList(), RuleConfig())
        val a = "https://fixture.test/a"
        val b = "https://fixture.test/b"
        var selected: String? = null
        compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides true) {
            PlaylistPage(library, false, {}, {}, {}, vodSources = listOf("来源甲" to a, "来源乙" to b),
                onBrowseVod = { selected = it })
        } } }
        compose.onNodeWithTag("playlist-management-list").performScrollToNode(hasContentDescription("查看来源乙的片库"))
        val action = compose.onNodeWithContentDescription("查看来源乙的片库").assertIsDisplayed()
        action.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        action.assertIsFocused()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnIdle { assertEquals(b, selected) }
    }

}
