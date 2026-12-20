package io.github.wwlgter.xingbian.ui

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.core.NativeAudio
import io.github.wwlgter.xingbian.engine.SpatialSpec
import java.io.File
import java.util.Locale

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
    /** 最近一次失败原因，UI 用来区分“解码失败”和“音频输出失败”。 */
    @Volatile var lastError: String = ""
        private set

    private fun pcmFile(ctx: Context) = File(ctx.cacheDir, "pcm_preview.s16")
    private fun keyFile(ctx: Context) = File(ctx.cacheDir, "pcm_preview.key")

    private fun stamp(path: String): String {
        val f = File(path)
        return path + "|" + f.length() + "|" + f.lastModified()
    }

    /** 把源解码成 48k 立体声 float32 PCM 缓存（可先做降噪）。返回 false 表示解码失败。 */
    fun prepare(ctx: Context, path: String, denoise: Boolean = false, denoiseStrength: Int = 12): Boolean {
        val nr = 1.0 + denoiseStrength.coerceIn(0, 100) / 100.0 * 96.0
        val denoiseTag = if (denoise) String.format(Locale.US, "|dn=%.1f", nr) else "|dn=0"
        val want = "f32v2|" + stamp(path) + denoiseTag
        val f = pcmFile(ctx)
        val key = keyFile(ctx)
        synchronized(pcmLock) {
            if (f.isFile && f.length() > 9600L && key.isFile && runCatching { key.readText() }.getOrNull() == want) {
                return true
            }
            // 先关掉旧引擎，别在它 mmap 着 PCM 的时候覆盖同一个文件（否则会 SIGBUS）
            synchronized(nativeLock) {
                runCatching { audio?.close() }
                audio = null
                loadedFor = null
            }
            runCatching { key.delete() }
            val tmp = File(ctx.cacheDir, "pcm_preview.tmp")
            runCatching { tmp.delete() }
            val args = if (denoise) arrayOf(
                "-hide_banner", "-nostdin", "-y", "-i", path, "-vn",
                "-af", "afftdn=nr=" + String.format(Locale.US, "%.1f", nr),
                "-ac", "2", "-ar", "48000", "-f", "f32le", tmp.absolutePath
            ) else arrayOf(
                "-hide_banner", "-nostdin", "-y", "-i", path, "-vn",
                "-ac", "2", "-ar", "48000", "-f", "f32le", tmp.absolutePath
            )
            val s = try { FFmpegKit.executeWithArguments(args) } catch (e: Exception) {
                lastError = "源音频解码失败"
                return false
            }
            if (!ReturnCode.isSuccess(s.returnCode) || !tmp.isFile || tmp.length() < 9600L) {
                runCatching { tmp.delete() }
                lastError = "源音频解码失败"
                return false
            }
            runCatching { f.delete() }
            if (!tmp.renameTo(f)) {
                runCatching { tmp.delete() }
                lastError = "试听缓存写入失败"
                return false
            }
            runCatching { key.writeText(want) }
            return true
        }
    }

    /** 后台提前解码，减少第一次点播放的“准备中”。 */
    fun prewarm(ctx: Context, path: String, denoise: Boolean = false, denoiseStrength: Int = 12) {
        if (audio == null && loadedFor == null) {
            Thread { runCatching { prepare(ctx, path, denoise, denoiseStrength) } }.start()
        }
    }

    /** 准备好 PCM 并开始从 seekMs 播放。true = 实时引擎已接管。 */
    fun start(ctx: Context, path: String, spec: SpatialSpec, masterGainDb: Float = 0f,
              seekMs: Long = 0L, bassDb: Float = 0f, trebleDb: Float = 0f,
              denoise: Boolean = false, denoiseStrength: Int = 12): Boolean {
        lastError = ""
        val gen = generation
        // 换文件前先关掉旧引擎，避免解码覆盖正在 mmap 的 PCM 文件
        synchronized(nativeLock) {
            if (audio != null && loadedFor != path) {
                runCatching { audio?.close() }
                audio = null
                loadedFor = null
            }
        }
        if (!prepare(ctx, path, denoise, denoiseStrength)) return false
        synchronized(nativeLock) {
            if (gen != generation) return false
            try {
                var a = audio
                if (a == null || loadedFor != path) {
                    runCatching { a?.close() }
                    a = NativeAudio()
                    if (!a.setHrtfDir(Hrtf.dir(ctx))) {
                        a.close(); lastError = "HRIR 资源加载失败"; return false
                    }
                    if (!a.loadPcmF32(pcmFile(ctx).absolutePath)) {
                        a.close(); lastError = "试听 PCM 读取失败"; return false
                    }
                    audio = a
                    loadedFor = path
                }
                if (gen != generation) {
                    runCatching { audio?.close() }
                    audio = null
                    loadedFor = null
                    lastError = "已取消"
                    return false
                }
                val eng = a ?: return false
                eng.setTimeline(spec, masterGainDb, bassDb, trebleDb)
                eng.seek(seekMs)
                if (!eng.start()) {
                    val code = eng.lastErrorCode()
                    runCatching { eng.close() }
                    audio = null
                    loadedFor = null
                    lastError = when (code) {
                        -3 -> "没有可播放的声轨"
                        -20 -> "AAudio 不匹配（采样率/格式）"
                        -10 -> "AAudio 创建失败"
                        else -> if (code == 0) "实时引擎启动失败" else "AAudio 打开失败（$code）"
                    }
                    return false
                }
                return true
            } catch (t: Throwable) {
                runCatching { audio?.close() }
                audio = null
                loadedFor = null
                lastError = "实时引擎异常" + (t.message?.let { "：$it" } ?: "")
                return false
            }
        }
    }

    /** 播放中改参数（片段/音量/3D）；不阻塞解码线程以外的地方，很快返回。 */
    fun update(spec: SpatialSpec, masterGainDb: Float = 0f, bassDb: Float = 0f, trebleDb: Float = 0f) {
        synchronized(nativeLock) {
            try { audio?.setTimeline(spec, masterGainDb, bassDb, trebleDb) } catch (t: Throwable) { }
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

    /** 取消进行中的准备/启动，并停掉当前声音（保留解码缓存，下次 start 仍可用）。 */
    fun cancel() {
        generation++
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

    fun lastErrorCode(): Int {
        synchronized(nativeLock) {
            return try { audio?.lastErrorCode() ?: 0 } catch (t: Throwable) { 0 }
        }
    }
}
