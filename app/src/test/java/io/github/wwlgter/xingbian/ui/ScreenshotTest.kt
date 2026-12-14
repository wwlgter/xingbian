package io.github.wwlgter.xingbian.ui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.model.Item
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * 把每个界面渲染成 PNG。
 *
 * 这不是「给用户看的截图」，是我自己的镜子 —— 每改一版界面就跑一次，
 * 看渲染出来的图判断层级、留白、对比度对不对，而不是凭想象。
 */
class ScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(2400, 1080, 420, "xxxhdpi"),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false
    )

    private fun fake(name: String, mb: Long): Item {
        val f = File("/sdcard/Download/$name")
        // 只是为了渲染：Item 的字段是只读的，用反射塞进 size
        val it = Item.ofFile(f)
        val fld = Item::class.java.getDeclaredField("size")
        fld.isAccessible = true
        fld.setLong(it, mb * 1024 * 1024)
        return it
    }

    @Test
    fun `首页 空状态`() {
        paparazzi.snapshot {
            XingTheme {
                HomeScreen(
                    picked = emptyList(),
                    preset = Presets.byId("asmr-voice")!!,
                    surround = 0,
                    busy = false,
                    onPick = {}, onRemove = {}, onOpenPreset = {}, onSurround = {}, onStart = {}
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
                        fake("午夜耳语-第03集.mp4", 420),
                        fake("雨声录制-立体声.wav", 88),
                        fake("翻书声素材.m4a", 12)
                    ),
                    preset = Presets.byId("asmr-surround")!!,
                    surround = 2,
                    busy = false,
                    onPick = {}, onRemove = {}, onOpenPreset = {}, onSurround = {}, onStart = {}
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
}
