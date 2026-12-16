package io.github.wwlgter.xingbian.core

import io.github.wwlgter.xingbian.engine.SpatialSpec

/**
 * C++ 实时双耳时间轴播放器。
 * 输入是解码好的 48k 立体声 16bit PCM（mmap 读取），按 声轨→片段 的时间轴实时混音；
 * 用 setTimeline() 更新参数，正在播的声音立刻跟着变，不用重新渲染。
 */
class NativeAudio : AutoCloseable {
    private var handle: Long = nativeCreate()

    fun loadPcm16(path: String): Boolean = nativeLoad16(handle, path)
    fun setHrtfDir(dir: String): Boolean = nativeSetHrtfDir(handle, dir)

    fun setTimeline(spec: SpatialSpec, masterGainDb: Float) {
        val taps = spec.taps
        nativeSetTapCount(handle, taps.size)
        taps.forEachIndexed { i, t ->
            val ch = when (t.channel) {
                SpatialSpec.Channel.LEFT -> 0
                SpatialSpec.Channel.RIGHT -> 1
                else -> 2
            }
            nativeSetTap(handle, i, t.azimuth.toFloat(), t.elevation.toFloat(),
                t.delayMs, t.gainDb.toFloat(), ch, t.enabled)
            val clips = t.clips
            if (clips != null && clips.isNotEmpty()) {
                val n = minOf(clips.size, 64)
                nativeSetClipCount(handle, i, n)
                for (j in 0 until n) {
                    val c = clips[j]
                    nativeSetClip(handle, i, j, c.srcStart, c.srcEnd, c.at)
                }
            } else {
                nativeSetClipCount(handle, i, 0)
            }
        }
        nativeSetRotation(handle, spec.rotationDegPerSec.toFloat())
        nativeSetBinaural(handle, spec.binaural)
        nativeSetMasterGain(handle, masterGainDb)
    }

    fun seek(ms: Long) = nativeSeek(handle, ms)
    fun pause() = nativePause(handle)
    fun start(): Boolean = nativeStart(handle)
    fun stop() { nativeStop(handle) }
    fun isPlaying(): Boolean = nativeIsPlaying(handle)
    fun positionMs(): Long = nativePositionMs(handle)

    override fun close() {
        if (handle != 0L) {
            nativeRelease(handle)
            handle = 0L
        }
    }

    companion object {
        init {
            System.loadLibrary("xingbian_audio")
        }
        @JvmStatic external fun nativeCreate(): Long
        @JvmStatic external fun nativeLoad16(h: Long, path: String): Boolean
        @JvmStatic external fun nativeSetHrtfDir(h: Long, dir: String): Boolean
        @JvmStatic external fun nativeSetTap(h: Long, index: Int, az: Float, el: Float,
                                             delayMs: Int, gainDb: Float, channel: Int, enabled: Boolean)
        @JvmStatic external fun nativeSetTapCount(h: Long, n: Int)
        @JvmStatic external fun nativeSetClipCount(h: Long, track: Int, count: Int)
        @JvmStatic external fun nativeSetClip(h: Long, track: Int, idx: Int,
                                              srcStart: Double, srcEnd: Double, at: Double)
        @JvmStatic external fun nativeSetRotation(h: Long, degPerSec: Float)
        @JvmStatic external fun nativeSetBinaural(h: Long, b: Boolean)
        @JvmStatic external fun nativeSetMasterGain(h: Long, db: Float)
        @JvmStatic external fun nativeSeek(h: Long, ms: Long)
        @JvmStatic external fun nativePause(h: Long)
        @JvmStatic external fun nativeStart(h: Long): Boolean
        @JvmStatic external fun nativeStop(h: Long)
        @JvmStatic external fun nativeRelease(h: Long)
        @JvmStatic external fun nativeIsPlaying(h: Long): Boolean
        @JvmStatic external fun nativePositionMs(h: Long): Long
    }
}
