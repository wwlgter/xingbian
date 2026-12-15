package io.github.wwlgter.xingbian.ui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.model.Item
import org.junit.Rule
import org.junit.Test

/**
 * 把每个界面渲染成 PNG，用来看层级、留白、对比度。
 * 浅色和深色各渲一遍；3D 人头用真机截图，不在 Paparazzi 里。
 */
class ScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 2400),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false
    )

    private fun fake(name: String, mb: Long, secs: Double = 0.0): Item {
        val it = Item.ofUri(
            android.net.Uri.parse("file:///sdcard/Download/$name"),
            name, mb * 1024 * 1024, System.currentTimeMillis()
        )
        if (secs > 0) {
            val m = io.github.wwlgter.xingbian.model.MediaMeta()
            m.duration = secs
            it.meta = m
        }
        return it
    }

    @Test
    fun `首页_浅色`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = false) {
                HomeDashboard(
                    picked = emptyList(), tasks = emptyList(), layout = HomeLayout.default(),
                    onPickFile = {}, onOpenConvert = {}, onOpenAudio = {}, onOpenVideo = {},
                    onOpenSpatial = {}, onOpenPreset = {}, onOpenTasks = {}, onOpenLayout = {}
                )
            }
        }
    }

    @Test
    fun `首页_深色`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = true) {
                HomeDashboard(
                    picked = listOf(
                        fake("午夜耳语-第03集.mp4", 420, 1920.0),
                        fake("雨声录制-立体声.wav", 88, 300.0)
                    ),
                    tasks = emptyList(), layout = HomeLayout.default(),
                    onPickFile = {}, onOpenConvert = {}, onOpenAudio = {}, onOpenVideo = {},
                    onOpenSpatial = {}, onOpenPreset = {}, onOpenTasks = {}, onOpenLayout = {}
                )
            }
        }
    }

    @Test
    fun `转换页_浅色`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = false) {
                ConvertScreen(
                    picked = listOf(
                        fake("午夜耳语-第03集.mp4", 420, 1920.0),
                        fake("雨声录制-立体声.wav", 88, 300.0),
                        fake("翻书声素材.m4a", 12, 45.0)
                    ),
                    preset = Presets.byId("asmr-surround")!!,
                    spatial = SpatialSpec().apply {
                        binaural = true
                        taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0))
                        taps.add(SpatialSpec.Tap(SpatialSpec.Channel.LEFT, 80, 90.0, 0.0, -3.0))
                    },
                    busy = false,
                    onBack = {}, onPick = {}, onRemove = {}, onOpenPreset = {},
                    onOpenSpatial = {}, onStart = {}
                )
            }
        }
    }

    @Test
    fun `编辑入口`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = true) {
                EditorHub(
                    picked = listOf(
                        fake("午夜耳语-第03集.mp4", 420, 1920.0),
                        fake("雨声录制-立体声.wav", 88, 300.0)
                    ),
                    onPickFile = {}, onEdit = {}
                )
            }
        }
    }

    @Test
    fun `预设弹层`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = true) {
                PresetSheet(
                    current = Presets.byId("asmr-voice")!!,
                    onPick = {}, onClose = {}
                )
            }
        }
    }

    @Test
    fun `任务页`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = true) {
                TasksScreen(tasks = emptyList(), onCancel = {}, onOpen = {})
            }
        }
    }

    @Test
    fun `设置_深色`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = true) {
                SettingsScreen(themeMode = 2, onThemeMode = {}, onPickDir = {}, onOpenLayout = {})
            }
        }
    }

    @Test
    fun `主界面布局`() {
        paparazzi.snapshot {
            XingTheme(darkTheme = false) {
                HomeLayoutSettings(layout = HomeLayout.default(), onLayoutChange = {}, onBack = {})
            }
        }
    }
}
