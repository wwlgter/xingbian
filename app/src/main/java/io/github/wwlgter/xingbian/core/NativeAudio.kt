package io.github.wwlgter.xingbian.core

import io.github.wwlgter.xingbian.engine.SpatialSpec

/**
 * C++ 实时双耳播放器：解码好的 48k 立体声 PCM + 每条声轨的 HRIR 卷积。
 * 拖动人头时调用 setSpec()，声音立刻跟着变，不用重新渲染。
 */
class NativeAudio : AutoCloseable {
    private var handle: Long = nativeCreate()

    fun loadPcm(path: String): Boolean = nativeLoad(handle, path)
    fun setHrtfDir(dir: String): Boolean = nativeSetHrtfDir(handle, dir)

    fun setSpec(spec: SpatialSpec) {
        val taps = spec.taps.filter { it.enabled }.take(16)
        nativeSetTapCount(handle, taps.size)
        taps.forEachIndexed { i, t ->
            val ch = when (t.channel) {
                SpatialSpec.Channel.LEFT -> 0
                SpatialSpec.Channel.RIGHT -> 1
                else -> 2
            }
            nativeSetTap(handle, i, t.azimuth.toFloat(), t.elevation.toFloat(),
                t.delayMs, t.gainDb.toFloat(), ch, true)
        }
        nativeSetRotation(handle, spec.rotationDegPerSec.toFloat())
        nativeSetBinaural(handle, spec.binaural)
    }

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
        @JvmStatic external fun nativeLoad(h: Long, path: String): Boolean
        @JvmStatic external fun nativeSetHrtfDir(h: Long, dir: String): Boolean
        @JvmStatic external fun nativeSetTap(h: Long, index: Int, az: Float, el: Float,
                                             delayMs: Int, gainDb: Float, channel: Int, enabled: Boolean)
        @JvmStatic external fun nativeSetTapCount(h: Long, n: Int)
        @JvmStatic external fun nativeSetRotation(h: Long, degPerSec: Float)
        @JvmStatic external fun nativeSetBinaural(h: Long, b: Boolean)
        @JvmStatic external fun nativeStart(h: Long): Boolean
        @JvmStatic external fun nativeStop(h: Long)
        @JvmStatic external fun nativeRelease(h: Long)
        @JvmStatic external fun nativeIsPlaying(h: Long): Boolean
        @JvmStatic external fun nativePositionMs(h: Long): Long
    }
}
