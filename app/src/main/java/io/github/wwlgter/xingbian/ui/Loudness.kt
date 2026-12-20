package io.github.wwlgter.xingbian.ui

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.engine.LoudnessMeter
import java.io.File
import java.util.Locale

/**
 * 实时预听的响度处理。
 *
 * 预听走 C++ 实时引擎（不可能在里面跑 ffmpeg 的 loudnorm），
 * 所以这里用「测量 + 静态增益」近似：先测一次源音频的积分响度，
 * 再算出一个增益，让预听的响度接近设置里的目标 LUFS。
 *
 * 导出用的是 ffmpeg 的两遍线性归一（更准，且不会压缩动态），
 * 所以预听和成品在响度上基本一致，动态范围上预听更接近原声。
 *
 * 关掉响度归一就不会调用测量，准备阶段更快。
 */
internal object Loudness {
    private data class Key(val path: String, val length: Long, val modified: Long, val nr: String)
    private val cache = HashMap<Key, LoudnessMeter.Result?>()

    /**
     * 测量源音频（可先降噪，因为降噪会改变响度）。
     *
     * @param userGainDb 用户已经加在信号上的增益（轨音量/整体音量），要从目标里扣掉
     * @return 需要额外加的增益 dB；测不出来返回 0
     */
    fun previewGainDb(
        ctx: Context,
        path: String,
        denoise: Boolean,
        denoiseStrength: Int,
        targetLufs: Int,
        truePeak: Double,
        userGainDb: Double
    ): Double {
        val r = measure(path, denoise, denoiseStrength) ?: return 0.0
        var g = targetLufs - r.integratedLufs - userGainDb
        // 真峰值不能超上限：超了就压低（仍然是线性，只是不达目标响度）
        if (r.truePeakDb + g > truePeak) g = truePeak - r.truePeakDb
        return g.coerceIn(-24.0, 24.0)
    }

    /** 测量并缓存（同一个文件只测一次）。 */
    fun measure(path: String, denoise: Boolean, denoiseStrength: Int): LoudnessMeter.Result? {
        val file = File(path)
        val nr = 1.0 + denoiseStrength.coerceIn(0, 100) / 100.0 * 96.0
        val nrText = String.format(Locale.US, "%.1f", nr)
        val key = Key(path, file.length(), file.lastModified(), if (denoise) nrText else "off")
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
        }
        val af = if (denoise) "afftdn=nr=$nrText,ebur128=peak=true:framelog=quiet"
                 else "ebur128=peak=true:framelog=quiet"
        val result = try {
            val s = FFmpegKit.executeWithArguments(arrayOf(
                "-hide_banner", "-nostdin", "-i", path, "-vn", "-af", af, "-f", "null", "-"
            ))
            if (s == null || !ReturnCode.isSuccess(s.returnCode)) null
            else {
                val logs = s.allLogsAsString ?: s.output ?: ""
                val r = LoudnessMeter.parse(logs)
                if (r.linearOk) r else null
            }
        } catch (t: Throwable) {
            null
        }
        synchronized(cache) { cache[key] = result }
        return result
    }
}
