package io.github.wwlgter.xingbian.ui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.model.Item
import org.junit.Rule
import org.junit.Test

/**
 * 把每个界面渲染成 PNG。
 *
 * 这不是「给用户看的截图」，是我自己的镜子 —— 每改一版界面就跑一次，
 * 看渲染出来的图判断层级、留白、对比度对不对，而不是凭想象。
 */
class ScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        // 1080×2400，跟用户那台一致。Paparazzi 的 DeviceConfig 用预置机型改尺寸更稳。
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 2400),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false
    )

    /** 只为了渲染界面：造一个带真实大小的假文件，不走 IO。 */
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
    fun `首页 空状态`() {
        paparazzi.snapshot {
            XingTheme {
                HomeScreen(
                    picked = emptyList(),
                    preset = Presets.byId("asmr-voice")!!,
                    spatial = null,
                    busy = false,
                    onPick = {}, onRemove = {}, onOpenPreset = {}, onOpenSpatial = {}, onStart = {}
                )
            }
        }
    }

    @Test
    fun `首页 三个文件`() {
        paparazzi.snapshot {
            XingTheme {
                HomeScreen(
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
                        taps.add(SpatialSpec.Tap(SpatialSpec.Channel.RIGHT, 160, 270.0, 0.0, -3.0))
                        rotationDegPerSec = 60.0
                    },
                    busy = false,
                    onPick = {}, onRemove = {}, onOpenPreset = {}, onOpenSpatial = {}, onStart = {}
                )
            }
        }
    }

    @Test
    fun `预设弹层`() {
        paparazzi.snapshot {
            XingTheme {
                PresetSheet(
                    current = Presets.byId("asmr-voice")!!,
                    onPick = {}, onClose = {}
                )
            }
        }
    }

    @Test
    fun `任务页 三种状态`() {
        paparazzi.snapshot {
            XingTheme {
                TasksScreen(tasks = emptyList(), onCancel = {}, onOpen = {})
            }
        }
    }

    @Test
    fun `编辑入口`() {
        paparazzi.snapshot {
            XingTheme {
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
    fun `空间声场编辑器`() {
        paparazzi.snapshot {
            XingTheme {
                SpatialEditor(
                    initial = SpatialSpec().apply {
                        binaural = true
                        taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0))
                        taps.add(SpatialSpec.Tap(SpatialSpec.Channel.LEFT, 80, 90.0, 0.0, -3.0))
                        taps.add(SpatialSpec.Tap(SpatialSpec.Channel.RIGHT, 160, 270.0, 0.0, -3.0))
                        rotationDegPerSec = 60.0
                    },
                    previewPath = null,
                    onApply = {}, onClose = {}
                )
            }
        }
    }
}
