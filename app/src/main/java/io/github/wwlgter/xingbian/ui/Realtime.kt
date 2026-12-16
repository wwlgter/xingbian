package io.github.wwlgter.xingbian.ui

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.core.NativeAudio
import io.github.wwlgter.xingbian.engine.SpatialSpec
import java.io.File

/**
 * 实时试听（时间轴引擎，无时长限制）：
 * 第一次把源文件整段解码成缓存 PCM（48k 立体声 16bit，约 11MB/分钟，mmap 读取，编辑结束可删）；
 * 之后由 C++ AAudio 实时混音 + HRIR 卷积，播放/暂停/定位/改参数（片段、音量、3D 方向）立刻生效。
 *
 * 解码单独一把锁，不让 UI 线程的 update() 卡在解码上。
 */
object Realtime {
    private var audio: NativeAudio? = null
    private var loadedFor: String? = null
    private val pcmLock = Any()
    private val nativeLock = Any()
    @Volatile private var generation = 0

    private fun pcmFile(ctx: Context) = File(ctx.cacheDir, "pcm_preview.s16")
    private fun keyFile(ctx: Context) = File(ctx.cacheDir, "pcm_preview.key")

    private fun stamp(path: String): String {
        val f = File(path)
        return path + "|" + f.length() + "|" + f.lastModified()
    }

    /** 把源解码成 48k 立体声 16bit PCM 缓存。返回 false 表示解码失败。 */
    fun prepare(ctx: Context, path: String): Boolean {
        val want = stamp(path)
        val f = pcmFile(ctx)
        val key = keyFile(ctx)
        synchronized(pcmLock) {
            if (f.isFile && f.length() > 4800L && key.isFile && runCatching { key.readText() }.getOrNull() == want) {
                return true
            }
            val args = arrayOf(
                "-hide_banner", "-nostdin", "-y", "-i", path, "-vn",
                "-ac", "2", "-ar", "48000", "-f", "s16le", f.absolutePath
            )
            val s = try { FFmpegKit.executeWithArguments(args) } catch (e: Exception) { return false }
            if (!ReturnCode.isSuccess(s.returnCode) || !f.isFile || f.length() < 4800L) {
                runCatching { f.delete() }
                return false
            }
            runCatching { key.writeText(want) }
            return true
        }
    }

    /** 准备好 PCM 并开始从 seekMs 播放。true = 实时引擎已接管。 */
    fun start(ctx: Context, path: String, spec: SpatialSpec, masterGainDb: Float = 0f, seekMs: Long = 0L): Boolean {
        val gen = generation
        // 换文件前先关掉旧引擎，避免解码覆盖正在 mmap 的 PCM 文件
        synchronized(nativeLock) {
            if (audio != null && loadedFor != path) {
                runCatching { audio?.close() }
                audio = null
                loadedFor = null
            }
        }
        if (!prepare(ctx, path)) return false
        synchronized(nativeLock) {
            if (gen != generation) return false
            try {
                var a = audio
                if (a == null || loadedFor != path) {
                    runCatching { a?.close() }
                    a = NativeAudio()
                    if (!a.setHrtfDir(Hrtf.dir(ctx))) { a.close(); return false }
                    if (!a.loadPcm16(pcmFile(ctx).absolutePath)) { a.close(); return false }
                    audio = a
                    loadedFor = path
                }
                if (gen != generation) {
                    runCatching { audio?.close() }
                    audio = null
                    loadedFor = null
                    return false
                }
                val eng = a ?: return false
                eng.setTimeline(spec, masterGainDb)
                eng.seek(seekMs)
                if (!eng.start()) return false
                return true
            } catch (t: Throwable) {
                runCatching { audio?.close() }
                audio = null
                loadedFor = null
                return false
            }
        }
    }

    /** 播放中改参数（片段/音量/3D）；不阻塞解码线程以外的地方，很快返回。 */
    fun update(spec: SpatialSpec, masterGainDb: Float = 0f) {
        synchronized(nativeLock) {
            try { audio?.setTimeline(spec, masterGainDb) } catch (t: Throwable) { }
        }
    }

    fun seek(ms: Long) {
        synchronized(nativeLock) { try { audio?.seek(ms) } catch (t: Throwable) { } }
    }

    fun pause() {
        synchronized(nativeLock) { try { audio?.pause() } catch (t: Throwable) { } }
    }

    fun resume(): Boolean {
        synchronized(nativeLock) {
            return try { audio?.start() == true } catch (t: Throwable) { false }
        }
    }

    fun stop() {
        synchronized(nativeLock) { try { audio?.stop() } catch (t: Throwable) { } }
    }

    fun release() {
        generation++
        synchronized(nativeLock) {
            try { audio?.close() } catch (t: Throwable) { }
            audio = null
            loadedFor = null
        }
    }

    fun isPlaying(): Boolean {
        synchronized(nativeLock) {
            return try { audio?.isPlaying() == true } catch (t: Throwable) { false }
        }
    }

    fun positionMs(): Long {
        synchronized(nativeLock) {
            return try { audio?.positionMs() ?: 0L } catch (t: Throwable) { 0L }
        }
    }
}
