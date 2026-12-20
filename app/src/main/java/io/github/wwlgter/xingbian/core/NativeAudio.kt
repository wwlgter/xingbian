package io.github.wwlgter.xingbian.core

import io.github.wwlgter.xingbian.engine.SpatialSpec

/**
 * C++ 实时双耳时间轴播放器。
 * 输入是解码好的 48k 立体声 float32 PCM（mmap 读取），按 声轨→片段 的时间轴实时混音；
 * 用 setTimeline() 更新参数，正在播的声音立刻跟着变，不用重新渲染。
 */
class NativeAudio : AutoCloseable {
    private var handle: Long = nativeCreate()

    fun loadPcmF32(path: String): Boolean = nativeLoadF32(handle, path)
    fun setHrtfDir(dir: String): Boolean = nativeSetHrtfDir(handle, dir)

    fun setTimeline(spec: SpatialSpec, masterGainDb: Float, bassDb: Float = 0f, trebleDb: Float = 0f) {
        val taps = spec.taps
        val n = minOf(taps.size, 24)
        val az = FloatArray(n)
        val el = FloatArray(n)
        val delay = IntArray(n)
        val gain = FloatArray(n)
        val channel = IntArray(n)
        val enabled = IntArray(n)
        val clipCount = IntArray(n)
        val clipStart = ArrayList<Double>()
        val clipEnd = ArrayList<Double>()
        val clipAt = ArrayList<Double>()
        val clipGain = ArrayList<Float>()
        val clipFadeIn = ArrayList<Float>()
        val clipFadeOut = ArrayList<Float>()
        val motionMode = IntArray(n)
        val motionSpeed = FloatArray(n)
        val motionRange = FloatArray(n)
        val motionPeriod = FloatArray(n)
        val motionPhase = FloatArray(n)
        for (i in 0 until n) {
            val t = taps[i]
            az[i] = t.azimuth.toFloat()
            el[i] = t.elevation.toFloat()
            delay[i] = t.delayMs
            gain[i] = t.gainDb.toFloat()
            val ch = when (t.channel) {
                SpatialSpec.Channel.LEFT -> 0
                SpatialSpec.Channel.RIGHT -> 1
                else -> 2
            }
            channel[i] = ch
            enabled[i] = if (t.enabled) 1 else 0
            motionMode[i] = t.motion.ordinal
            motionSpeed[i] = t.motionSpeed.toFloat()
            motionRange[i] = t.motionRange.toFloat()
            motionPeriod[i] = t.motionPeriod.toFloat()
            motionPhase[i] = t.motionPhase.toFloat()
            val clips = t.clips
            if (clips != null && clips.isNotEmpty()) {
                val m = minOf(clips.size, 64)
                clipCount[i] = m
                for (j in 0 until m) {
                    val c = clips[j]
                    clipStart.add(c.srcStart)
                    clipEnd.add(c.srcEnd)
                    clipAt.add(c.at)
                    clipGain.add(c.gainDb.toFloat())
                    clipFadeIn.add(c.fadeIn.toFloat())
                    clipFadeOut.add(c.fadeOut.toFloat())
                }
            }
        }
        nativeSetTimeline(handle, n, az, el, delay, gain, channel, enabled, clipCount,
            clipStart.toDoubleArray(), clipEnd.toDoubleArray(), clipAt.toDoubleArray(),
            clipGain.toFloatArray(), clipFadeIn.toFloatArray(), clipFadeOut.toFloatArray(),
            clipStart.size, spec.rotationDegPerSec.toFloat(), if (spec.binaural) 1 else 0,
            masterGainDb, bassDb, trebleDb, if (spec.stereoMix) 1 else 0,
            motionMode, motionSpeed, motionRange, motionPeriod, motionPhase)
    }

    fun seek(ms: Long) = nativeSeek(handle, ms)
    fun pause() = nativePause(handle)
    fun start(): Boolean = nativeStart(handle)
    fun stop() { nativeStop(handle) }
    fun isPlaying(): Boolean = nativeIsPlaying(handle)
    fun positionMs(): Long = nativePositionMs(handle)
    fun lastErrorCode(): Int = if (handle != 0L) nativeLastError(handle) else 0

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
        @JvmStatic external fun nativeLoadF32(h: Long, path: String): Boolean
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
        @JvmStatic external fun nativeSetTimeline(h: Long, tapCount: Int,
            az: FloatArray, el: FloatArray, delay: IntArray, gain: FloatArray,
            channel: IntArray, enabled: IntArray, clipCount: IntArray,
            clipStart: DoubleArray, clipEnd: DoubleArray, clipAt: DoubleArray,
            clipGain: FloatArray, clipFadeIn: FloatArray, clipFadeOut: FloatArray,
            clipTotal: Int, rotation: Float, binaural: Int, masterGainDb: Float,
            bassDb: Float, trebleDb: Float, stereoMix: Int,
            motionMode: IntArray, motionSpeed: FloatArray, motionRange: FloatArray,
            motionPeriod: FloatArray, motionPhase: FloatArray)
        @JvmStatic external fun nativeSeek(h: Long, ms: Long)
        @JvmStatic external fun nativePause(h: Long)
        @JvmStatic external fun nativeStart(h: Long): Boolean
        @JvmStatic external fun nativeStop(h: Long)
        @JvmStatic external fun nativeRelease(h: Long)
        @JvmStatic external fun nativeIsPlaying(h: Long): Boolean
        @JvmStatic external fun nativePositionMs(h: Long): Long
        @JvmStatic external fun nativeLastError(h: Long): Int
    }
}
