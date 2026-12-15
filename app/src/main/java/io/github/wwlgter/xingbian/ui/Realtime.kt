package io.github.wwlgter.xingbian.ui

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.core.NativeAudio
import io.github.wwlgter.xingbian.engine.SpatialSpec
import java.io.File

/**
 * 实时试听：先用 ffmpeg 解出前 30 秒的 48k 立体声 PCM，交给 C++ 引擎播放。
 * 拖动声源/改延迟时只需要 setSpec()，声音立刻变。
 *
 * 所有公开方法都加锁：开始播放可能在后台线程，停止/改参数在主线程。
 */
object Realtime {
    private var audio: NativeAudio? = null
    private var loadedFor: String? = null

    @Synchronized
    fun isPlaying(): Boolean = audio?.isPlaying() == true

    @Synchronized
    fun start(ctx: Context, path: String, spec: SpatialSpec): Boolean {
        val pcm = File(ctx.cacheDir, "rt_preview.pcm")
        if (loadedFor != path || !pcm.isFile || pcm.length() < 48000L * 8) {
            val args = arrayOf(
                "-hide_banner", "-nostdin", "-y", "-i", path, "-t", "30", "-vn",
                "-ac", "2", "-ar", "48000", "-f", "f32le", pcm.absolutePath
            )
            val s = try { FFmpegKit.executeWithArguments(args) } catch (e: Exception) { return false }
            if (!ReturnCode.isSuccess(s.returnCode)) return false
            loadedFor = path
        }
        try {
            audio?.close()
            audio = null
            val a = NativeAudio()
            if (!a.setHrtfDir(Hrtf.dir(ctx))) { a.close(); return false }
            if (!a.loadPcm(pcm.absolutePath)) { a.close(); return false }
            a.setSpec(spec)
            if (!a.start()) { a.close(); return false }
            audio = a
            return true
        } catch (t: Throwable) {
            try { audio?.close() } catch (_: Throwable) { }
            audio = null
            return false
        }
    }

    @Synchronized
    fun update(spec: SpatialSpec) {
        try { audio?.setSpec(spec) } catch (t: Throwable) { }
    }

    @Synchronized
    fun stop() {
        try { audio?.stop() } catch (t: Throwable) { }
    }

    @Synchronized
    fun release() {
        try { audio?.close() } catch (t: Throwable) { }
        audio = null
        loadedFor = null
    }
}
