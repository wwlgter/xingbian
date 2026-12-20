package io.github.wwlgter.xingbian.ui

import android.content.Context
import android.media.MediaPlayer
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.engine.FfmpegArgs
import io.github.wwlgter.xingbian.engine.Probe
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.engine.Spec
import java.io.File

/**
 * 试听：真的把当前空间感渲染一小段出来播给你听。
 *
 * 不是实时 DSP（那要 C++ 音频层），而是先用 ffmpeg 转出前 20 秒再播。
 * 代价是点下去要等一两秒，但听到的是**最终成品是什么样**，
 * 而不是「预览和成品不一样」。
 */
object Preview {

    private var player: MediaPlayer? = null
    private var current: File? = null

    /** 只能在主线程调用；重复调用安全。 */
    fun stop() {
        val p = player
        player = null
        if (p != null) {
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
    }

    /** 渲染前 20 秒。成功返回临时文件。 */
    fun render(ctx: Context, input: String, surround: Int): File? {
        val out = File(ctx.cacheDir, "preview_${System.currentTimeMillis()}.flac")
        val spec = Spec.audio(input, out.absolutePath)
        spec.audioCodec = "flac"
        spec.bitrateKbps = 0
        spec.surround = surround.takeIf { it in 1..3 } ?: 0
        return runRender(out, spec)
    }

    /** 渲染 3D 空间声场（真实 HRTF 卷积），听到的就是成品。seconds<=0 表示整段（回退用，可能较慢）。 */
    fun renderSpatial(ctx: Context, input: String, spatial: SpatialSpec, hrtfDir: String,
                      seconds: Int = 0, masterGainDb: Float = 0f,
                      bassDb: Int = 0, trebleDb: Int = 0,
                      denoise: Boolean = false, denoiseStrength: Int = 12,
                      loudnorm: Boolean = false, targetLufs: Int = -16,
                      truePeak: Double = -1.5): File? {
        val out = File(ctx.cacheDir, "preview_${System.currentTimeMillis()}.flac")
        val spec = Spec.audio(input, out.absolutePath)
        spec.audioCodec = "flac"
        spec.bitrateKbps = 0
        spec.spatial = spatial.copy()
        spec.hrtfDir = hrtfDir
        spec.gainDb = masterGainDb.toDouble()
        spec.bassDb = bassDb
        spec.trebleDb = trebleDb
        spec.denoise = denoise
        spec.denoiseStrength = denoiseStrength
        spec.loudnorm = loudnorm
        spec.targetLufs = targetLufs
        spec.truePeak = truePeak
        spec.info = runCatching { Probe.probeInfo(input) }.getOrNull()
        return runRender(out, spec, seconds)
    }

    /** 任意 Spec 试听（编辑器里带着剪辑/效果/空间声场的完整方案）。最长 [seconds] 秒。 */
    fun renderSpec(ctx: Context, spec: Spec, seconds: Int = 20): File? {
        val out = File(ctx.cacheDir, "preview_${System.currentTimeMillis()}.flac")
        val s = spec.copy()
        s.output = out.absolutePath
        s.audioCodec = "flac"
        s.bitrateKbps = 0
        return runRender(out, s, seconds)
    }

    /** 当前播放进度（毫秒），没在播时返回 0。 */
    fun positionMs(): Int = try { player?.currentPosition?.coerceAtLeast(0) ?: 0 } catch (e: Exception) { 0 }

    /** 回退渲染文件的时长（毫秒），未准备好时返回 0。 */
    fun durationMs(): Int = try { player?.duration?.coerceAtLeast(0) ?: 0 } catch (e: Exception) { 0 }

    /** 回退试听定位；只能主线程调用。 */
    fun seekTo(ms: Long): Boolean {
        val p = player ?: return false
        return try {
            p.seekTo(ms.coerceAtLeast(0L), MediaPlayer.SEEK_CLOSEST)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** seconds<=0 表示不截断（整段）；-t 必须放在输出文件之前才生效。 */
    private fun runRender(out: File, spec: Spec, seconds: Int = 20): File? {
        val args = try {
            FfmpegArgs.build(spec).toMutableList()
        } catch (e: Exception) {
            return null
        }
        if (seconds > 0) {
            args.add(args.size - 1, "-t")
            args.add(args.size - 1, seconds.toString())
        }

        val session = try {
            FFmpegKit.executeWithArguments(args.toTypedArray())
        } catch (e: Exception) {
            return null
        }
        if (!ReturnCode.isSuccess(session.returnCode)) {
            runCatching { out.delete() }
            return null
        }
        if (!out.isFile || out.length() < 500) return null
        current?.delete()
        current = out
        return out
    }

    /**
     * 只能在主线程调用。用 prepareAsync，避免在主线程等文件解码；
     * 结束 / 出错都会在主线程回调 onEnd。
     */
    fun play(file: File, onEnd: () -> Unit): Boolean {
        stop()
        return try {
            val p = MediaPlayer()
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { stop(); onEnd() }
            p.setOnErrorListener { _, _, _ -> stop(); onEnd(); true }
            p.setOnPreparedListener { it.start() }
            p.prepareAsync()
            player = p
            true
        } catch (e: Exception) {
            stop()
            false
        }
    }
}
