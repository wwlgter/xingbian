package io.github.wwlgter.xingbian.core

import android.content.Context
import java.io.File

/**
 * HRIR（HRTF）资源：打包在 assets/hrtf 里，第一次用到时解到 filesDir/hrtf。
 * Manifest 每行 "方位角 仰角 文件名"，由引擎的 HrtfBank 读取。
 *
 * 数据来源：SADIE II（University of York，Apache-2.0），受试者 D1（KU 100 人头）。
 */
object Hrtf {
    @Volatile private var cached: String? = null

    fun dir(ctx: Context): String {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val d = File(ctx.filesDir, "hrtf")
            if (!File(d, "manifest.txt").isFile) {
                d.mkdirs()
                val names = runCatching { ctx.assets.list("hrtf") }.getOrNull() ?: emptyArray()
                for (n in names) {
                    runCatching {
                        ctx.assets.open("hrtf/$n").use { input ->
                            File(d, n).outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                        }
                    }
                }
            }
            cached = d.absolutePath
            return d.absolutePath
        }
    }

    /** 后台提前解包，别卡主线程。 */
    fun preload(ctx: Context) {
        if (cached != null) return
        Thread { runCatching { dir(ctx) } }.start()
    }
}
