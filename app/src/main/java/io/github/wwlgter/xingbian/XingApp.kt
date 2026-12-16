package io.github.wwlgter.xingbian

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * 全局图片加载器。
 *
 * Coil 默认不认识视频，必须手动注册 [VideoFrameDecoder] 才能拿视频首帧当缩略图。
 * 内存缓存给 25%，磁盘缓存 120MB —— 一屏十几条缩略图，来回滑不该反复解码。
 */
class XingApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        installCrashLog()
        // 后台提前把 HRTF 资源解出来，别等到第一次打开 3D 声场时卡主线程
        io.github.wwlgter.xingbian.core.Hrtf.preload(this)
    }

    /** 崩溃时把堆栈写到文件（应用目录 + 输出目录各一份），下次能查是什么原因。 */
    private fun installCrashLog() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val text = "time=" + java.util.Date() + "\nthread=" + t.name + "\n" +
                        android.util.Log.getStackTraceString(e)
                try { java.io.File(filesDir, "crash-last.txt").writeText(text) } catch (_: Throwable) {}
                try {
                    getExternalFilesDir(null)?.let { java.io.File(it, "crash-last.txt").writeText(text) }
                } catch (_: Throwable) {}
                try {
                    val dir = io.github.wwlgter.xingbian.core.Prefs(this).resolvedOutDir(this)
                    if (dir.exists() || dir.mkdirs()) java.io.File(dir, "crash-last.txt").writeText(text)
                } catch (_: Throwable) {}
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache {
                MemoryCache.Builder(this).maxSizePercent(0.25).build()
            }
            .diskCache {
                DiskCache.Builder().directory(cacheDir.resolve("thumbs")).maxSizeBytes(120L * 1024 * 1024).build()
            }
            .crossfade(true)
            .build()
}
