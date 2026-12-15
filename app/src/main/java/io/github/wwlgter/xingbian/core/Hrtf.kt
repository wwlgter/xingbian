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
            val names = runCatching { ctx.assets.list("hrtf") }.getOrNull() ?: emptyArray()
            val manifest = File(d, "manifest.txt")
            val complete = manifest.isFile && names.isNotEmpty() && names.all { File(d, it).isFile }
            if (!complete) {
                d.mkdirs()
                for (n in names) {
                    // 复制到临时文件再改名，避免中断后留下半个文件被当成可用
                    val target = File(d, n)
                    val tmp = File(d, n + ".tmp")
                    runCatching {
                        ctx.assets.open("hrtf/$n").use { input ->
                            tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                        }
                        if (target.exists()) target.delete()
                        tmp.renameTo(target)
                    }.onFailure { tmp.delete() }
                }
            }
            // 全部复制成功才缓存；失败下次还会重试
            val ok = manifest.isFile && names.isNotEmpty() && names.all { File(d, it).isFile }
            if (ok) cached = d.absolutePath
            return d.absolutePath
        }
    }

    /** 后台提前解包，别卡主线程。 */
    fun preload(ctx: Context) {
        if (cached != null) return
        Thread { runCatching { dir(ctx) } }.start()
    }
}
