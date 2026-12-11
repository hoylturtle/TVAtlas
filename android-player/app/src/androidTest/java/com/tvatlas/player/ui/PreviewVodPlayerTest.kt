package com.tvatlas.player.ui

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.tvatlas.core.vod.*
import com.tvatlas.player.vod.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PreviewVodPlayerTest {
    @get:Rule val compose = createAndroidComposeRule<OrientationTestActivity>()

    @Test fun dialogRemoteWorksWhenAnotherViewOwnsFocusAndPreservesVisibleMenuActions() {
        compose.setContent { AtlasTheme {} }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val seeks = java.util.concurrent.atomic.AtomicLong(0)
        val clicks = java.util.concurrent.atomic.AtomicInteger(0)
        lateinit var dialog: android.app.Dialog
        lateinit var player: androidx.media3.exoplayer.ExoPlayer
        lateinit var view: VodPlayerView
        lateinit var other: android.widget.Button
        var created = false
        try {
            compose.runOnIdle {
                player = androidx.media3.exoplayer.ExoPlayer.Builder(compose.activity).build()
                dialog = android.app.Dialog(compose.activity)
                view = VodPlayerView(compose.activity) { seeks.addAndGet(it) }.apply {
                    this.player = player
                    controllerShowTimeoutMs = 0
                }
                other = android.widget.Button(compose.activity).apply {
                    text = "Other control"; isFocusableInTouchMode = true
                    setOnClickListener { clicks.incrementAndGet() }
                }
                created = true
                dialog.setContentView(android.widget.LinearLayout(compose.activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    addView(view, android.widget.LinearLayout.LayoutParams(600, 300))
                    addView(other)
                })
                dialog.show()
                val window = dialog.window!!
                window.callback = VodPlaybackWindowCallback(window.callback, { view })
                view.hideController()
                assertTrue(other.requestFocus())
            }
            instrumentation.waitForIdleSync()
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
            compose.runOnIdle { assertEquals(-10_000L, seeks.get()) }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
            compose.runOnIdle { assertEquals(0L, seeks.get()) }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            compose.waitUntil(5000) { view.isControllerFullyVisible }
            compose.runOnIdle { assertTrue(other.requestFocus()) }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            compose.runOnIdle { assertEquals(1, clicks.get()); assertEquals(0L, seeks.get()) }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.runOnIdle { assertFalse(dialog.isShowing) }
        } finally {
            compose.runOnIdle {
                if (created) { dialog.dismiss(); view.player = null; player.release() }
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun tvBackClosesPlaybackLayersInOrderAndRestoresTheInvokingButton() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val source = instrumentation.context.assets.open("vod-fixture.mp4").use { it.readBytes() }
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val response = MockResponse().setHeader("Content-Type", "video/mp4").setHeader("Accept-Ranges", "bytes")
                val range = request.getHeader("Range")?.removePrefix("bytes=")?.split("-", limit = 2)
                val start = range?.firstOrNull()?.toIntOrNull() ?: return response.setBody(Buffer().write(source))
                if (start !in source.indices) return response.setResponseCode(416).setHeader("Content-Range", "bytes */${source.size}")
                val end = (range.getOrNull(1)?.toIntOrNull() ?: source.lastIndex).coerceAtMost(source.lastIndex)
                if (end < start) return response.setResponseCode(416).setHeader("Content-Range", "bytes */${source.size}")
                return response.setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${source.size}")
                    .setBody(Buffer().write(source, start, end - start + 1))
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val closed = java.util.concurrent.atomic.AtomicInteger()
        val storage = object : VodProgressStorage {
            override fun load(key: String): VodBookmark? = null
            override fun save(key: String, bookmark: VodBookmark) {}
        }
        lateinit var controller: VodPlaybackController
        fun shell(command: String): String =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                .bufferedReader().use { it.readText() }
        fun key(code: Int) {
            // Native D-pad input, not generic IME/keyboard input on the API 35 image.
            val output = shell("input dpad keyevent $code")
            check(output.isBlank()) { "D-pad injection: $output" }
            instrumentation.waitForIdleSync()
        }
        fun focus(label: String) = compose.waitUntil(4000) {
            runCatching { compose.onNodeWithText(label).assertIsFocused() }.isSuccess
        }
        try {
            instrumentation.runOnMainSync {
                controller = VodPlaybackController(compose.activity, scope, OkHttpClient(), { storage }, { true },
                    onClosed = { closed.incrementAndGet() })
            }
            compose.setContent { AtlasTheme { CompositionLocalProvider(LocalTvMode provides true) {
                val state by controller.state.collectAsState()
                if (state.item != null) VodPlaybackDialog(state, controller, {}, {})
            } } }
            val item = VodItem.direct(server.url("/back.mp4").toString(), "播放控制测试")
            compose.runOnIdle { controller.open(item) }
            compose.waitUntil(20000) { controller.state.value.ready }
            compose.runOnIdle { controller.pause() }
            val readyForRemoteSeek = {
                compose.runOnIdle {
                    val state = controller.state.value
                    val player = state.player
                    state.error == null && state.ready && state.seekable && player != null && !player.playWhenReady &&
                        player.currentPosition in 28_000L..32_000L
                }
            }
            compose.runOnIdle { controller.seekBy(30_000) }
            compose.waitUntil(15000, readyForRemoteSeek)
            compose.onNodeWithText("关闭点播").assertIsDisplayed()
            compose.waitForIdle()
            instrumentation.waitForIdleSync()
            key(KeyEvent.KEYCODE_BACK)
            try {
                compose.waitUntilDoesNotExist(hasText("关闭点播"), timeoutMillis = 4000)
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                val detail = compose.runOnIdle {
                    val value = controller.state.value
                    "ready=${value.ready} seekable=${value.seekable} player=${value.player != null} closed=${closed.get()} error=${value.error}"
                }
                val focus = shell("dumpsys window windows").lineSequence()
                    .filter { "mCurrentFocus=" in it || "mFocusedApp=" in it }.take(4).joinToString()
                throw AssertionError("Back after seek: $detail; window=$focus", failure)
            }
            compose.runOnIdle { assertEquals(0, closed.get()) }
            val before = compose.runOnIdle { controller.state.value.player!!.currentPosition }
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            compose.runOnIdle { assertTrue(controller.state.value.player!!.currentPosition <= before - 9000) }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            compose.runOnIdle { assertTrue(controller.state.value.player!!.currentPosition >= before - 1000) }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.onNodeWithText("关闭点播").assertExists()
            compose.runOnIdle { assertFalse(controller.state.value.player!!.playWhenReady) }
            val report = "有广告，换线路"
            compose.onNodeWithText(report).performClick()
            compose.waitUntilAtLeastOneExists(hasText("标记广告并换线路？"), timeoutMillis = 4000)
            focus("取消")
            key(KeyEvent.KEYCODE_BACK)
            focus(report)
            compose.onNodeWithText("标记广告并换线路？").assertDoesNotExist()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            focus("取消")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            focus(report)
            val tracks = "音轨／字幕"
            compose.onNodeWithText(tracks).performClick()
            focus("关闭")
            key(KeyEvent.KEYCODE_BACK)
            focus(tracks)
            key(KeyEvent.KEYCODE_BACK)
            compose.waitUntilDoesNotExist(hasText("关闭点播"), timeoutMillis = 4000)
            compose.runOnIdle { assertEquals(0, closed.get()) }
            key(KeyEvent.KEYCODE_BACK)
            compose.runOnIdle { assertEquals(1, closed.get()); assertNull(controller.state.value.item) }
        } finally {
            compose.runOnIdle { if (controller.state.value.item != null) controller.close(); scope.cancel() }
            server.shutdown()
        }
    }

    @Test fun reportedAdvertisementIsRememberedAcrossControllersAndCanBeCleared() {
        compose.setContent { AtlasTheme {} }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val storage = object : VodProgressStorage {
            override fun load(key: String): VodBookmark? = null
            override fun save(key: String, bookmark: VodBookmark) {}
        }
        val bad = VodItem.direct("https://example.invalid/advertisement-test.mp4", "测试")
        val good = VodItem.direct("https://example.invalid/alternative-test.mp4", "测试")
        lateinit var controller: VodPlaybackController
        try {
            compose.runOnIdle {
                controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, { true })
                controller.clearAdvertisementReports()
                controller.open(bad, alternatives = listOf(good))
                controller.reportAdvertisement()
                assertEquals(good, controller.state.value.item)
                controller.close()
                controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, { true })
                controller.open(bad)
                assertNotNull(controller.state.value.error)
                assertNull(controller.state.value.player)
                controller.clearAdvertisementReports()
                controller.open(bad)
                assertNull(controller.state.value.error)
            }
        } finally {
            compose.runOnIdle { controller.clearAdvertisementReports(); controller.close(); scope.cancel() }
        }
    }

    @Test fun naturalEndCanAdvanceButExplicitCloseNeverAdvances() {
        compose.setContent { AtlasTheme {} }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("vod-fixture.mp4").use { it.readBytes() }
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse()
                .setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val ended = java.util.concurrent.atomic.AtomicInteger(0)
        val closed = java.util.concurrent.atomic.AtomicInteger(0)
        val storage = object : VodProgressStorage {
            override fun load(key: String): VodBookmark? = null
            override fun save(key: String, bookmark: VodBookmark) {}
        }
        lateinit var controller: VodPlaybackController
        var created = false
        val first = VodItem.episode(server.url("/one.mp4").toString(), "第1集", "series:episode:1")
        val next = VodItem.episode(server.url("/two.mp4").toString(), "第2集", "series:episode:2")
        try {
            compose.runOnIdle {
                controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, { true },
                    onEnded = { if (ended.incrementAndGet() == 1) controller.open(next) }, onClosed = { closed.incrementAndGet() })
                created = true
                controller.open(first)
            }
            compose.waitUntil(20000) { controller.state.value.ready }
            compose.runOnIdle { controller.state.value.player!!.let { it.seekTo((it.duration - 300).coerceAtLeast(0)); it.play() } }
            compose.waitUntil(20000) { controller.state.value.item?.key == next.key && controller.state.value.ready }
            compose.runOnIdle { assertEquals(0, closed.get()); controller.close() }
            compose.waitUntil(5000) { controller.state.value.item == null }
            compose.runOnIdle { assertEquals(1, ended.get()); assertEquals(1, closed.get()) }
        } finally {
            compose.runOnIdle { if (created) controller.close(); scope.cancel() }
            server.shutdown()
        }
    }

    @Test fun failedMediaAutomaticallyFallsBackToAnotherLine() {
        compose.setContent { AtlasTheme {} }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("vod-fixture.mp4").use { it.readBytes() }
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                if (request.path!!.startsWith("/denied")) MockResponse().setResponseCode(403)
                else MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val storage = object : VodProgressStorage {
            override fun load(key: String): VodBookmark? = null
            override fun save(key: String, bookmark: VodBookmark) {}
        }
        lateinit var controller: VodPlaybackController
        val denied = VodItem.direct(server.url("/denied.mp4").toString(), "第1集")
        val good = VodItem.direct(server.url("/good.mp4").toString(), "第1集")
        try {
            compose.runOnIdle {
                controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, { true })
                controller.open(denied, alternatives = listOf(good))
            }
            compose.waitUntil(20000) { controller.state.value.ready && controller.state.value.item == good }
            compose.runOnIdle { assertNull(controller.state.value.error) }
        } finally {
            compose.runOnIdle { controller.close() }
            scope.cancel(); server.shutdown()
        }
    }

    @Test fun nativePlayerSeeksResumesAndHonoursNetworkPolicy() {
        compose.setContent { AtlasTheme {} }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("vod-fixture.mp4").use { it.readBytes() }
        val server = MockWebServer()
        repeat(8) { server.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))) }
        server.start()
        val records = ConcurrentHashMap<String, VodBookmark>()
        val storage = object : VodProgressStorage {
            override fun load(key: String) = records[key]
            override fun save(key: String, bookmark: VodBookmark) { records[key] = bookmark }
        }
        val allowed = AtomicBoolean(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var controller: VodPlaybackController
        var created = false
        val item = VodItem.direct(server.url("/movie.mp4").toString(), "点播测试")
        try {
            compose.runOnIdle {
                controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, allowed::get)
                created = true
                controller.open(item)
            }
            compose.waitUntil(20000) { controller.state.value.ready }
            compose.runOnIdle {
                assertTrue(controller.state.value.player!!.isCurrentMediaItemSeekable)
                controller.pause()
                controller.seekBy(30000)
                val view = VodPlayerView(compose.activity) { controller.seekBy(it) }
                view.player = controller.state.value.player
                view.hideController()
                val before = controller.state.value.player!!.currentPosition
                assertTrue(view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT)))
                assertTrue(view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_LEFT)))
                assertTrue(controller.state.value.player!!.currentPosition <= before - 9000)
                view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
                view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
                assertTrue(controller.state.value.player!!.currentPosition >= before - 1000)
                view.player = null
                controller.pause()
                controller.close()
            }
            compose.waitUntil(5000) { (records[item.key]?.positionMs ?: 0) >= 30000 }
            compose.runOnIdle { controller.open(item) }
            compose.waitUntil(20000) { controller.state.value.ready }
            compose.runOnIdle {
                assertTrue(controller.state.value.player!!.currentPosition >= 30000)
                controller.pause()
                allowed.set(false)
                controller.state.value.player!!.play()
            }
            compose.waitUntil(5000) { controller.state.value.error != null }
            compose.runOnIdle {
                assertFalse(controller.state.value.player!!.playWhenReady)
                assertNotNull(controller.state.value.error)
            }
        } finally {
            compose.runOnIdle { if (created) controller.close() }
            scope.cancel(); server.shutdown()
        }
    }

    @Test fun pauseDuringResumeLookupDoesNotStartPlaybackLater() {
        compose.setContent { AtlasTheme {} }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val gate = java.util.concurrent.CountDownLatch(1)
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = java.util.concurrent.atomic.AtomicBoolean(false)
        val storage = object : VodProgressStorage {
            override fun load(key: String): VodBookmark? {
                started.set(true)
                gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                completed.set(true)
                return null
            }
            override fun save(key: String, bookmark: VodBookmark) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var controller: VodPlaybackController
        compose.runOnIdle {
            controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, { true })
            controller.open(VodItem.direct("https://media.example/movie.mp4"))
        }
        try {
            compose.waitUntil(5000) { started.get() }
            compose.runOnIdle { controller.pause() }
            gate.countDown()
            compose.waitUntil(5000) { completed.get() }
            compose.runOnIdle {
                assertNull(controller.state.value.player)
                assertEquals("已暂停，点击播放继续", controller.state.value.error)
            }
        } finally { gate.countDown(); compose.runOnIdle { controller.close() }; scope.cancel() }
    }

    @Test fun webpageResponseShowsSafePlaybackError() {
        compose.setContent { AtlasTheme {} }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = MockWebServer()
        repeat(5) { server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html>login required</html>")) }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val storage = object : VodProgressStorage {
            override fun load(key: String): VodBookmark? = null
            override fun save(key: String, bookmark: VodBookmark) {}
        }
        lateinit var controller: VodPlaybackController
        val item = VodItem.direct(server.url("/page?token=private-fixture").toString())
        compose.runOnIdle {
            controller = VodPlaybackController(context, scope, OkHttpClient(), { storage }, { true })
            controller.open(item)
        }
        try {
            compose.waitUntil(20000) { controller.state.value.error != null }
            val error = controller.state.value.error!!
            assertTrue(error.contains("可识别的视频"))
            assertFalse(error.contains("private-fixture"))
        } finally { compose.runOnIdle { controller.close() }; scope.cancel(); server.shutdown() }
    }

    @Test fun encryptedResumeStorageKeepsDamagedRecordsForRecovery() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vod_progress", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val item = VodItem.direct("https://media.example/movie.mp4?token=private", "私密标题")
            val bookmark = VodBookmark(30000, 120000)
            VodProgressStore(context).save(item.key, bookmark)
            assertEquals(bookmark, VodProgressStore(context).load(item.key))
            val raw = prefs.all.values.joinToString()
            assertFalse(raw.contains("private")); assertFalse(raw.contains("私密标题"))
            prefs.edit().putString("positions", "damaged").commit()
            assertThrows(Exception::class.java) { VodProgressStore(context).save(item.key, bookmark) }
            assertEquals("damaged", prefs.getString("positions", null))
        } finally { prefs.edit().clear().commit() }
    }
}
