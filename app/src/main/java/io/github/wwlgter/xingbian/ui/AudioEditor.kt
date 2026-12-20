package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.engine.Clip
import io.github.wwlgter.xingbian.engine.FfmpegArgs
import io.github.wwlgter.xingbian.engine.MediaInfo
import io.github.wwlgter.xingbian.engine.Probe
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.engine.Spec
import io.github.wwlgter.xingbian.model.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 时间轴上的一个片段：源 [srcStart, srcEnd] 秒，放在时间轴 at 秒。 */
private data class TClip(
    val srcStart: Double,
    val srcEnd: Double,
    val at: Double,
    val gainDb: Double = 0.0,
    val fadeIn: Double = 0.0,
    val fadeOut: Double = 0.0
) {
    val len: Double get() = srcEnd - srcStart

    /** 裁剪/分割后把淡入淡出收到片段长度以内。 */
    fun normalized(): TClip {
        val l = max(0.0, srcEnd - srcStart)
        var fi = fadeIn.coerceIn(0.0, l)
        var fo = fadeOut.coerceIn(0.0, l)
        if (fi + fo > l && fi + fo > 1e-9) {
            val s = l / (fi + fo)
            fi *= s
            fo *= s
        }
        return if (fi == fadeIn && fo == fadeOut) this else copy(fadeIn = fi, fadeOut = fo)
    }
}

/** 一条声轨：片段 + 声道 + 音量 + 3D 方位/仰角。 */
private data class TTrack(
    val clips: List<TClip> = emptyList(),
    val channel: SpatialSpec.Channel = SpatialSpec.Channel.BOTH,
    val gainDb: Double = 0.0,
    val az: Double = 0.0,
    val el: Double = 0.0,
    val enabled: Boolean = true,
    val motion: SpatialSpec.Motion = SpatialSpec.Motion.NONE,
    val motionSpeed: Double = 60.0,
    val motionRange: Double = 90.0,
    val motionPeriod: Double = 4.0,
    val motionPhase: Double = 0.0
)

/** 整个编辑工程（可撤销）。 */
private data class Project(
    val tracks: List<TTrack> = emptyList(),
    val gainDb: Double = 0.0,
    val bassDb: Int = 0,
    val trebleDb: Int = 0,
    val denoise: Boolean = false,
    val loudnorm: Boolean = false,
    val rotation: Double = 0.0,
    val binaural: Boolean = true,
    val spatialOn: Boolean = false
)

private const val MAX_TRACKS = 24
private const val MAX_CLIPS = 64

private fun totalDur(p: Project): Double {
    var t = 0.0
    for (tr in p.tracks) for (c in tr.clips) {
        val e = c.at + c.len
        if (e > t) t = e
    }
    return t
}

private fun Project.toSpatial(): SpatialSpec {
    val sp = SpatialSpec()
    sp.binaural = binaural
    sp.rotationDegPerSec = rotation
    for (tr in tracks) {
        val t = SpatialSpec.Tap(tr.channel, 0, tr.az, tr.el, tr.gainDb)
        t.enabled = tr.enabled
        t.clips = tr.clips.map {
            Clip(it.srcStart, it.srcEnd, it.at, it.gainDb, it.fadeIn, it.fadeOut)
        }
        t.motion = tr.motion
        t.motionSpeed = tr.motionSpeed
        t.motionRange = tr.motionRange
        t.motionPeriod = tr.motionPeriod
        t.motionPhase = tr.motionPhase
        sp.taps.add(t)
    }
    return sp
}

/** 播放/导出用的声场：3D 关闭时走普通立体声直通混音（不 HRTF、不下混单声道、不自动余量）。 */
private fun Project.toPlaybackSpatial(): SpatialSpec {
    val sp = toSpatial()
    if (!spatialOn) {
        sp.stereoMix = true
        sp.binaural = false
        sp.rotationDegPerSec = 0.0
    }
    return sp
}

private fun spatialToProject(sp: SpatialSpec, base: Project, duration: Double): Project {
    val tracks = sp.taps.map { t ->
        val clips = t.clips?.map {
            TClip(it.srcStart, it.srcEnd, it.at, it.gainDb, it.fadeIn, it.fadeOut).normalized()
        }.orEmpty()
            .ifEmpty {
                listOf(TClip(0.0, duration, if (t.delayMs > 0) t.delayMs / 1000.0 else 0.0))
            }
        TTrack(
            clips = clips, channel = t.channel, gainDb = t.gainDb,
            az = t.azimuth, el = t.elevation, enabled = t.enabled,
            motion = t.motion, motionSpeed = t.motionSpeed, motionRange = t.motionRange,
            motionPeriod = t.motionPeriod, motionPhase = t.motionPhase
        )
    }
    return base.copy(tracks = tracks, rotation = sp.rotationDegPerSec, binaural = sp.binaural)
}

/** 抽波形：整条源压成 600 个峰值（够画多轨小波形，内存很小）。 */
internal fun computePeaks(ctx: android.content.Context, path: String, buckets: Int): FloatArray? {
    val raw = File(ctx.cacheDir, "waveform_${System.currentTimeMillis()}.raw")
    val args = arrayOf(
        "-hide_banner", "-nostdin", "-y", "-i", path, "-vn",
        "-ac", "1", "-ar", "4000", "-f", "s16le", raw.absolutePath
    )
    val s = try { FFmpegKit.executeWithArguments(args) } catch (e: Exception) { return null }
    if (!ReturnCode.isSuccess(s.returnCode) || !raw.isFile) { raw.delete(); return null }
    val total = raw.length()
    val n = total / 2
    if (n <= 0) { raw.delete(); return null }
    val out = FloatArray(buckets)
    try {
        RandomAccessFile(raw, "r").use { raf ->
            val buf = ByteArray(64 * 1024)
            for (b in 0 until buckets) {
                val from = n * b / buckets
                val to = n * (b + 1) / buckets
                var left = (to - from).toInt()
                var mx = 0
                if (left > 0) raf.seek(from * 2)
                while (left > 0) {
                    val want = min(left, buf.size / 2)
                    raf.readFully(buf, 0, want * 2)
                    var i = 0
                    while (i < want * 2) {
                        val sv = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)).toShort().toInt()
                        val av = if (sv < 0) -sv else sv
                        if (av > mx) mx = av
                        i += 2
                    }
                    left -= want
                }
                out[b] = (mx / 32767f).coerceIn(0f, 1f)
            }
        }
    } catch (e: Exception) {
        return null
    } finally {
        raw.delete()
    }
    return out
}

internal fun fmtTime(sec: Double): String {
    val s = max(0.0, sec)
    val m = (s / 60).toInt()
    val r = s - m * 60
    return if (m > 0) "%d:%04.1f".format(m, r) else "%.1fs".format(r)
}

private fun fmtRuler(sec: Double): String {
    val s = max(0.0, sec)
    val m = (s / 60).toInt()
    val r = ((s - m * 60) + 0.0001).toInt()
    return "%d:%02d".format(m, r)
}

@Composable
fun AudioEditor(
    path: String,
    displayName: String = File(path).name,
    onClose: () -> Unit,
    onExported: () -> Unit
) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val density = LocalDensity.current
    var info by remember { mutableStateOf<MediaInfo?>(null) }
    var peaks by remember { mutableStateOf<FloatArray?>(null) }
    var loading by remember { mutableStateOf(true) }
    var project by remember { mutableStateOf(Project()) }
    val undoStack = remember { mutableStateListOf<Project>() }
    val redoStack = remember { mutableStateListOf<Project>() }
    var editBase by remember { mutableStateOf<Project?>(null) }
    var selTrack by remember { mutableIntStateOf(-1) }
    var selClip by remember { mutableIntStateOf(-1) }
    var playhead by remember { mutableDoubleStateOf(0.0) }
    var pps by remember { mutableFloatStateOf(40f) }
    var playState by remember { mutableIntStateOf(0) }
    var fallback by remember { mutableStateOf(false) }
    var rangeA by remember { mutableStateOf<Double?>(null) }
    var rangeB by remember { mutableStateOf<Double?>(null) }
    var loopRange by remember { mutableStateOf(false) }
    var loudPreviewGain by remember { mutableDoubleStateOf(0.0) }
    val alive = remember { AtomicBoolean(true) }
    val playToken = remember { AtomicInteger(0) }
    var fmt by remember { mutableIntStateOf(2) }
    var showFx by remember { mutableStateOf(false) }
    var showSpatial by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var modeHint by remember { mutableStateOf("") }
    var showExit by remember { mutableStateOf(false) }
    val hScroll = rememberScrollState()

    val duration = info?.duration ?: 0.0
    val total = totalDur(project)
    val totalNow by rememberUpdatedState(total)
    // 吸附点：0、播放头、所有片段的两端；拖动时排除正在拖的片段自己
    val snapPoints = buildList {
        add(0.0)
        add(playhead)
        for (tr in project.tracks) for (c in tr.clips) { add(c.at); add(c.at + c.len) }
    }
    val selTrackObj = project.tracks.getOrNull(selTrack)
    val selClipObj = selTrackObj?.clips?.getOrNull(selClip)

    LaunchedEffect(path) {
        loading = true
        val res = withContext(Dispatchers.IO) {
            val json = runCatching { Probe.raw(path) }.getOrNull()
            val mi = json?.let { runCatching { MediaInfo.parse(it) }.getOrNull() }
            val pk = if (mi != null && mi.duration > 0.05) computePeaks(ctx, path, 600) else null
            mi to pk
        }
        info = res.first
        peaks = res.second
        val d = res.first?.duration ?: 0.0
        project = Project(
            tracks = if (d > 0.0) listOf(TTrack(clips = listOf(TClip(0.0, d, 0.0)))) else emptyList(),
            denoise = prefs.denoise(),
            loudnorm = prefs.loudnorm()
        )
        undoStack.clear(); redoStack.clear()
        selTrack = -1; selClip = -1; playhead = 0.0; pps = 40f
        rangeA = null; rangeB = null; loopRange = false
        loading = false
        if (d > 0.0) Realtime.prewarm(ctx, path, prefs.denoise(), prefs.denoiseNr())
    }

    DisposableEffect(Unit) {
        onDispose {
            alive.set(false)
            playToken.incrementAndGet()
            Preview.stop()
            Realtime.release()
        }
    }

    fun pushUndo(base: Project) {
        undoStack.add(base)
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun stopPlayback() {
        playToken.incrementAndGet()
        if (playState == 1) {
            Realtime.cancel()
        } else if (playState == 2 && !fallback) {
            Realtime.pause()
        }
        Preview.stop()
        playState = 0
        fallback = false
        modeHint = ""
    }

    fun seekToSec(tt: Double) {
        val t = tt.coerceIn(0.0, max(total, 0.0))
        playhead = t
        if (playState == 2) {
            if (fallback) {
                if (!Preview.seekTo((t * 1000).toLong())) {
                    modeHint = "回退试听还没准备好，稍后再拖"
                }
            } else {
                Realtime.seek((t * 1000).toLong())
            }
        }
    }

    fun markRangeA() {
        val b = rangeB
        if (b != null && playhead >= b - 0.02) rangeB = null
        rangeA = playhead
        if (rangeB == null) loopRange = false
        err = ""
    }

    fun markRangeB() {
        val a = rangeA
        if (a == null) {
            err = "先点 A 设试听起点"
            return
        }
        if (playhead <= a + 0.03) {
            err = "B 要设在 A 后面"
            return
        }
        rangeB = playhead
        err = ""
    }

    fun requestClose() {
        if (undoStack.isNotEmpty()) {
            stopPlayback()
            showExit = true
        } else {
            stopPlayback()
            onClose()
        }
    }

    fun commit(new: Project) {
        editBase = null
        if (new == project) return
        pushUndo(project)
        project = new
    }

    fun beginEdit() { if (editBase == null) editBase = project }

    fun live(new: Project) {
        beginEdit()
        project = new
    }

    fun endEdit() {
        val base = editBase ?: return
        editBase = null
        if (base != project) {
            pushUndo(base)
        }
    }

    fun updateClip(ti: Int, ci: Int, f: (TClip) -> TClip) {
        val tr = project.tracks.getOrNull(ti) ?: return
        val c = tr.clips.getOrNull(ci) ?: return
        val n = f(c)
        val tr2 = tr.copy(clips = tr.clips.toMutableList().also { it[ci] = n })
        val list = project.tracks.toMutableList().also { it[ti] = tr2 }
        live(project.copy(tracks = list))
    }

    fun updateTrack(ti: Int, f: (TTrack) -> TTrack) {
        val tr = project.tracks.getOrNull(ti) ?: return
        val list = project.tracks.toMutableList().also { it[ti] = f(tr) }
        live(project.copy(tracks = list))
    }

    fun clampSel() {
        if (selTrack !in project.tracks.indices) { selTrack = -1; selClip = -1; return }
        val n = project.tracks[selTrack].clips.size
        if (selClip !in 0 until n) { selClip = -1 }
    }

    fun splitAtPlayhead() {
        if (selClipObj == null) return
        val t = playhead
        val local = t - selClipObj.at
        if (local <= 0.05 || local >= selClipObj.len - 0.05) {
            err = "把播放头放在片段中间再分割"
            return
        }
        if (project.tracks[selTrack].clips.size >= MAX_CLIPS) {
            err = "每轨最多 $MAX_CLIPS 个片段"
            return
        }
        err = ""
        val a = TClip(selClipObj.srcStart, selClipObj.srcStart + local, selClipObj.at,
            selClipObj.gainDb, selClipObj.fadeIn, 0.0).normalized()
        val b = TClip(selClipObj.srcStart + local, selClipObj.srcEnd, t,
            selClipObj.gainDb, 0.0, selClipObj.fadeOut).normalized()
        val tr = project.tracks[selTrack]
        val clips = tr.clips.toMutableList().also { it.removeAt(selClip); it.add(selClip, b); it.add(selClip, a) }
        commit(project.copy(tracks = project.tracks.toMutableList().also { it[selTrack] = tr.copy(clips = clips) }))
    }

    fun deleteSelected() {
        if (selClipObj == null) return
        err = ""
        val tr = project.tracks[selTrack]
        val clips = tr.clips.toMutableList().also { it.removeAt(selClip) }
        val tracks = project.tracks.toMutableList().also { if (clips.isEmpty()) it.removeAt(selTrack) else it[selTrack] = tr.copy(clips = clips) }
        commit(project.copy(tracks = tracks))
        clampSel()
    }

    fun duplicateSelected() {
        if (selClipObj == null) return
        err = ""
        val c = selClipObj
        val tr = project.tracks[selTrack]
        if (tr.clips.size >= MAX_CLIPS) {
            err = "每轨最多 $MAX_CLIPS 个片段"
            return
        }
        // 放到本轨最后，绝不压住下一段（以前放 at+len，拆完片段后正好叠在下一段上，看起来「没变化」）
        val endAt = tr.clips.maxOfOrNull { it.at + it.len } ?: 0.0
        val copy = c.copy(at = maxOf(endAt, c.at + c.len))
        val clips = (tr.clips + copy).sortedBy { it.at }
        commit(project.copy(tracks = project.tracks.toMutableList().also { it[selTrack] = tr.copy(clips = clips) }))
        selClip = clips.indexOf(copy).coerceAtLeast(0)
    }

    /** 整条声轨复制一份，排到原声轨后面，自动选中新声轨。 */
    fun duplicateTrack() {
        val tr = selTrackObj ?: return
        if (project.tracks.size >= MAX_TRACKS) { err = "声轨太多了，最多 $MAX_TRACKS 条"; return }
        err = ""
        // 复制声轨与原轨参数完全一致（音量/方位/片段都继承）；多声源余量由引擎按数量自动留
        val copy = tr
        val tracks = project.tracks.toMutableList().also { it.add(selTrack + 1, copy) }
        commit(project.copy(tracks = tracks))
        selTrack += 1
        selClip = -1
    }

    /** 拖动结束后把音轨里的片段按时间排好，并把选中索引跟到被拖的片段上。 */
    fun finishClipDrag(ti: Int, ci: Int) {
        val tr = project.tracks.getOrNull(ti) ?: return
        val moved = tr.clips.getOrNull(ci) ?: return
        val sorted = tr.clips.sortedBy { it.at }
        val newIdx = sorted.indexOf(moved)
        if (sorted != tr.clips) {
            project = project.copy(tracks = project.tracks.toMutableList().also { it[ti] = tr.copy(clips = sorted) })
        }
        if (selTrack == ti) selClip = newIdx
        endEdit()
    }

    fun addTrack() {
        if (duration <= 0.05) return
        if (project.tracks.size >= MAX_TRACKS) { err = "声轨太多了，最多 $MAX_TRACKS 条"; return }
        err = ""
        val tr = TTrack(clips = listOf(TClip(0.0, duration, 0.0)), gainDb = -6.0)
        commit(project.copy(tracks = project.tracks + tr))
        selTrack = project.tracks.size - 1
        selClip = 0
    }

    fun splitChannels() {
        val tr = selTrackObj ?: return
        if (tr.channel != SpatialSpec.Channel.BOTH) return
        if (project.tracks.size + 1 > MAX_TRACKS) {
            err = "声轨太多了，最多 $MAX_TRACKS 条"
            return
        }
        err = ""
        val g = tr.gainDb
        val left = tr.copy(channel = SpatialSpec.Channel.LEFT, gainDb = g, az = 270.0)
        val right = tr.copy(channel = SpatialSpec.Channel.RIGHT, gainDb = g, az = 90.0)
        val tracks = project.tracks.toMutableList().also { it.removeAt(selTrack); it.add(selTrack, right); it.add(selTrack, left) }
        commit(project.copy(tracks = tracks))
        selClip = -1
    }

    fun buildSpec(outPath: String): Spec {
        val s = Spec.audio(path, outPath)
        s.audioCodec = when (fmt) { 0 -> "aac"; 1 -> "libmp3lame"; 2 -> "flac"; else -> "pcm_s24le" }
        s.bitrateKbps = when (fmt) { 0 -> 256; 1 -> 320; else -> 0 }
        s.spatial = project.toPlaybackSpatial()
        s.hrtfDir = Hrtf.dir(ctx)
        s.gainDb = project.gainDb
        s.bassDb = project.bassDb
        s.trebleDb = project.trebleDb
        s.denoise = project.denoise
        s.denoiseStrength = prefs.denoiseNr()
        s.loudnorm = project.loudnorm
        s.targetLufs = prefs.lufs()
        s.truePeak = prefs.peak()
        s.info = info
        s.threads = Prefs(ctx).threads()
        return s
    }

    fun doPlay() {
        if (playState == 1) return
        if (playState == 2) {
            stopPlayback()
            return
        }
        if (project.tracks.isEmpty() || total <= 0.05) { err = "时间轴是空的"; return }
        if (project.tracks.none { it.enabled }) { err = "所有声轨都已静音"; return }
        var startMs = (playhead * 1000).toLong()
        if (playhead >= total - 0.05) {
            playhead = 0.0
            startMs = 0L
        }
        val abStart = rangeA
        val abEnd = rangeB
        if (abStart != null && abEnd != null && abEnd > abStart + 0.03
            && (playhead < abStart || playhead >= abEnd - 0.01)) {
            playhead = abStart
            startMs = (abStart * 1000).toLong()
        }
        val specNow = project.toPlaybackSpatial()
        val gainNow = project.gainDb.toFloat()
        val bassNow = project.bassDb.toFloat()
        val trebleNow = project.trebleDb.toFloat()
        val denoiseNow = project.denoise
        val denoiseStrengthNow = prefs.denoiseNr()
        val loudnormNow = project.loudnorm
        val targetNow = prefs.lufs()
        val peakNow = prefs.peak()
        val token = playToken.incrementAndGet()
        playState = 1; err = ""; fallback = false; modeHint = ""
        Thread {
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            val loudGain = if (loudnormNow) {
                Loudness.previewGainDb(ctx, path, denoiseNow, denoiseStrengthNow, targetNow, peakNow,
                    project.gainDb)
            } else 0.0
            val live = Realtime.start(ctx, path, specNow, (gainNow + loudGain).toFloat(), startMs, bassNow, trebleNow,
                denoiseNow, denoiseStrengthNow)
            if (live) {
                handler.post {
                    if (!alive.get() || playToken.get() != token) return@post
                    loudPreviewGain = loudGain
                    playState = 2
                    modeHint = ""
                }
            } else {
                if (!alive.get() || playToken.get() != token) return@Thread
                val reason = Realtime.lastError
                if (reason.startsWith("源音频解码失败") || reason.contains("PCM")
                    || reason.contains("HRIR") || reason.contains("没有可播放")
                    || reason == "已取消") {
                    handler.post {
                        if (alive.get() && playToken.get() == token) {
                            playState = 0
                            err = "试听失败：$reason"
                        }
                    }
                    return@Thread
                }
                // 回退：整条渲染试听（没有时长上限，可能慢）
                handler.post {
                    if (alive.get() && playToken.get() == token) {
                        err = "实时播放不可用（${reason.ifEmpty { "未知原因" }}），正在整段渲染试听…"
                    }
                }
                val spec = buildSpec("")
                val f = Preview.renderSpec(ctx, spec, seconds = 0)
                handler.post {
                    if (!alive.get() || playToken.get() != token) {
                        f?.delete()
                        return@post
                    }
                    if (f == null) {
                        playState = 0; err = "试听失败"
                    } else {
                        fallback = true
                        modeHint = "渲染试听（非实时）：改动后请重新点播放"
                        err = ""
                        val ok = Preview.play(f) {
                            if (playToken.get() == token) {
                                playState = 0; fallback = false; modeHint = ""
                            }
                        }
                        if (ok) playState = 2 else {
                            playState = 0; fallback = false; modeHint = ""; err = "播放失败"
                        }
                    }
                }
            }
        }.start()
    }

    // 播放时让播放头跟着实时引擎走
    LaunchedEffect(playState, fallback) {
        if (playState == 2) {
            var started = false
            var idle = 0
            while (true) {
                if (playState != 2) break
                val ms = if (fallback) Preview.positionMs().toLong() else Realtime.positionMs()
                playhead = (ms / 1000.0).coerceIn(0.0, max(totalNow, 0.01))
                val a = rangeA
                val b = rangeB
                if (a != null && b != null && b > a + 0.03 && playhead >= b - 0.02) {
                    if (loopRange) {
                        if (fallback) Preview.seekTo((a * 1000).toLong()) else Realtime.seek((a * 1000).toLong())
                        playhead = a
                        delay(40)
                        continue
                    } else {
                        if (fallback) Preview.stop() else Realtime.pause()
                        playState = 0
                        playhead = b.coerceIn(0.0, max(totalNow, 0.01))
                        break
                    }
                }
                if (!fallback) {
                    if (Realtime.isPlaying()) {
                        started = true
                        idle = 0
                    } else {
                        if (ms > 0) started = true
                        idle++
                        if (started || idle > 12) {
                            val code = Realtime.lastErrorCode()
                            if (code != 0) err = "音频流中断（$code）"
                            playState = 0
                            break
                        }
                    }
                }
                delay(40)
            }
        }
    }

    // 播放中改工程（片段/音量/3D/音色）立刻生效
    LaunchedEffect(playState, fallback, project) {
        if (playState == 2 && !fallback) {
            delay(16)
            Realtime.update(project.toPlaybackSpatial(), (project.gainDb + loudPreviewGain).toFloat(),
                project.bassDb.toFloat(), project.trebleDb.toFloat())
        }
    }

    // 试听时若播放头走出屏幕，把时间轴滚过去
    LaunchedEffect(playState, playhead) {
        if (playState == 2) {
            val px = with(density) { (playhead * pps).toFloat().dp.toPx() }
            val target = (px - with(density) { 100.dp.toPx() }).toInt().coerceIn(0, hScroll.maxValue)
            if (abs(hScroll.value - target) > with(density) { 80.dp.toPx() }) hScroll.scrollTo(target)
        }
    }

    fun doExport() {
        if (project.tracks.isEmpty() || total <= 0.05) { err = "时间轴是空的"; return }
        stopPlayback()
        val prefs = Prefs(ctx)
        val dir = prefs.resolvedOutDir(ctx)
        if (!dir.exists()) dir.mkdirs()
        val ext = when (fmt) { 0 -> ".m4a"; 1 -> ".mp3"; 2 -> ".flac"; else -> ".wav" }
        val base = displayName.substringBeforeLast('.').ifEmpty { "audio" } + "-编辑"
        val out = Fs.unique(dir, base + ext, false)
        val spec = buildSpec(out.absolutePath)
        try {
            FfmpegArgs.build(spec)
        } catch (e: IllegalArgumentException) {
            err = e.message ?: "导出参数不合法"
            return
        }
        val task = Task(System.currentTimeMillis(), Item.ofFile(File(path)), out.name, out, spec, "编辑器")
        Queue.get(ctx).addAll(listOf(task))
        onExported()
    }

    BackHandler(enabled = !showSpatial && !showExit) { requestClose() }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 0.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { requestClose() }) {
                    AppIcon(R.drawable.ic_arrow_left, "返回", size = 22.dp)
                }
                Text(
                    displayName, style = T15.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    if (undoStack.isNotEmpty()) {
                        stopPlayback()
                        redoStack.add(project)
                        project = undoStack.removeAt(undoStack.size - 1)
                        clampSel()
                    }
                }, enabled = undoStack.isNotEmpty()) {
                    AppIcon(R.drawable.ic_undo_2, "撤销", tint = if (undoStack.isNotEmpty()) TextHi else TextLow, size = 20.dp)
                }
                IconButton(onClick = {
                    if (redoStack.isNotEmpty()) {
                        stopPlayback()
                        undoStack.add(project)
                        project = redoStack.removeAt(redoStack.size - 1)
                        clampSel()
                    }
                }, enabled = redoStack.isNotEmpty()) {
                    AppIcon(R.drawable.ic_redo_2, "重做", tint = if (redoStack.isNotEmpty()) TextHi else TextLow, size = 20.dp)
                }
            }

            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("读取音频…", style = T13)
                }
            } else if (info == null || duration <= 0.0) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("读不了这个音频文件", style = T13.copy(color = Bad))
                }
            } else {
                // 走带：播放 + 时间 + 缩放
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { doPlay() }, enabled = playState != 1) {
                        Box(
                            Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).background(Accent),
                            contentAlignment = Alignment.Center
                        ) {
                            AppIcon(
                                if (playState == 2) R.drawable.ic_pause else R.drawable.ic_play,
                                if (playState == 2) "暂停" else "播放", tint = OnAccent, size = 18.dp
                            )
                        }
                    }
                    Text(
                        "${fmtTime(playhead)} / ${fmtTime(total)}",
                        style = T13.copy(fontWeight = FontWeight.Medium), modifier = Modifier.width(112.dp)
                    )
                    if (playState == 1) {
                        Text("准备实时试听…", style = T11, modifier = Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    IconButton(onClick = { pps = (pps * 0.75f).coerceAtLeast(16f) }, enabled = pps > 16f) {
                        AppIcon(R.drawable.ic_zoom_out, "缩小", tint = TextMid, size = 20.dp)
                    }
                    IconButton(onClick = { pps = (pps * 1.33f).coerceAtMost(160f) }, enabled = pps < 160f) {
                        AppIcon(R.drawable.ic_zoom_in, "放大", tint = TextMid, size = 20.dp)
                    }
                }

                // 整段波形 + 试听段 A/B（0.9.2 轻量走带条；0.10.0 再做完整时间轴重做）
                WaveformBar(
                    peaks = peaks,
                    duration = total,
                    position = playhead,
                    onSeek = { seekToSec(it) },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    rangeA = rangeA,
                    rangeB = rangeB
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("试听段", style = T11)
                    ToolChip("A ${rangeA?.let { fmtTime(it) } ?: "--"}", false) { markRangeA() }
                    ToolChip("B ${rangeB?.let { fmtTime(it) } ?: "--"}", false) { markRangeB() }
                    ToolChip("循环", loopRange) { v ->
                        if (rangeA != null && rangeB != null) loopRange = v
                        else err = "先在播放头位置设 A 和 B"
                    }
                    if (rangeA != null || rangeB != null) {
                        ToolChip("清除", false) {
                            rangeA = null; rangeB = null; loopRange = false; err = ""
                        }
                    }
                }

                // 时间轴：左边固定轨头（轨号 + 声道），右边横向滚动
                val vScroll = rememberScrollState()
                Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(vScroll)) {
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.width(66.dp)) {
                            Spacer(Modifier.height(24.dp))
                            project.tracks.forEachIndexed { ti, tr ->
                                TrackHeader(ti, tr, ti == selTrack) {
                                    selTrack = ti; selClip = -1
                                }
                            }
                        }
                        Box(Modifier.weight(1f).horizontalScroll(hScroll)) {
                            val contentW = (max(total, 1.0) * pps).toFloat()
                            val rowH = 64
                            val contentH = 24 + project.tracks.size * rowH
                            Box(Modifier.width(contentW.dp).height(contentH.dp)) {
                                Column {
                                    Ruler(total, pps) { t ->
                                        seekToSec(t)
                                    }
                                    project.tracks.forEachIndexed { ti, tr ->
                                        TrackRow(
                                            ti, tr, total, pps, duration, peaks, snapPoints, selTrack, selClip,
                                            onSelect = { ci -> selTrack = ti; selClip = ci },
                                            onDragStart = { beginEdit() },
                                            onClipDrag = { ci, nc -> updateClip(ti, ci, { nc }) },
                                            onDragEnd = { ci -> finishClipDrag(ti, ci) }
                                        )
                                    }
                                }
                                // 播放头
                                Box(
                                    Modifier.offset(x = (playhead * pps).toFloat().dp).width(2.dp).fillMaxHeight()
                                        .background(Accent)
                                )
                            }
                        }
                    }
                }

                // 底部：选中 + 工具 + 效果 + 导出
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    if (err.isNotEmpty()) Text(err, style = T11.copy(color = Bad), modifier = Modifier.padding(bottom = 4.dp))

                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selClipObj != null) {
                            ToolBtn("分割", R.drawable.ic_scissors) { splitAtPlayhead() }
                            ToolBtn("复制", R.drawable.ic_copy) { duplicateSelected() }
                            ToolBtn("删除", R.drawable.ic_trash) { deleteSelected() }
                        }
                        if (selTrackObj != null) {
                            ToolBtn(
                                if (selTrackObj?.enabled == true) "静音" else "取消静音",
                                if (selTrackObj?.enabled == true) R.drawable.ic_volume_2 else R.drawable.ic_volume_x
                            ) {
                                val newEnabled = selTrackObj?.enabled == true
                                beginEdit()
                                updateTrack(selTrack) { it.copy(enabled = !newEnabled) }
                                endEdit()
                            }
                            if (selTrackObj?.channel == SpatialSpec.Channel.BOTH) {
                                ToolBtn("拆左右", R.drawable.ic_split) { splitChannels() }
                            }
                        }
                        ToolBtn("加声轨", R.drawable.ic_plus) { addTrack() }
                        if (selTrackObj != null) {
                            ToolBtn("复制声轨", R.drawable.ic_copy) { duplicateTrack() }
                        }
                        ToolBtn("3D", R.drawable.ic_rotate_3d) {
                            stopPlayback()
                            showSpatial = true
                        }
                        ToolBtn(if (showFx) "收起效果" else "效果", R.drawable.ic_sliders_horizontal) { showFx = !showFx }
                    }

                    AnimatedVisibility(visible = showFx) {
                        Column(Modifier.padding(top = 4.dp)) {
                            EdSlider("整体音量", project.gainDb.toFloat(), -24f..12f, "%+.1f dB".format(project.gainDb),
                                onChange = { v -> live(project.copy(gainDb = (Math.round(v * 10.0) / 10.0))) },
                                onChangeFinished = { endEdit() })
                            EdSlider("低音", project.bassDb.toFloat(), -12f..12f, "%+d dB".format(project.bassDb),
                                onChange = { v -> live(project.copy(bassDb = v.roundToInt())) },
                                onChangeFinished = { endEdit() })
                            EdSlider("高音", project.trebleDb.toFloat(), -12f..12f, "%+d dB".format(project.trebleDb),
                                onChange = { v -> live(project.copy(trebleDb = v.roundToInt())) },
                                onChangeFinished = { endEdit() })
                            Text(
                                "低音/高音/整体音量/降噪/响度实时生效（降噪/响度测量会稍慢，关掉更快）",
                                style = T11, modifier = Modifier.padding(vertical = 2.dp)
                            )
                            Row(Modifier.padding(top = 2.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ToolChip("3D 声场", project.spatialOn) { v ->
                                    commit(project.copy(spatialOn = v))
                                }
                                ToolChip("降噪", project.denoise) { v ->
                                    val wasPlaying = playState == 2
                                    commit(project.copy(denoise = v))
                                    if (wasPlaying) {
                                        stopPlayback()
                                        modeHint = "降噪已改，点播放重新试听（需要重新准备 PCM）"
                                    }
                                }
                                ToolChip("响度归一", project.loudnorm) { v ->
                                    val wasPlaying = playState == 2
                                    commit(project.copy(loudnorm = v))
                                    if (wasPlaying) {
                                        stopPlayback()
                                        modeHint = "响度归一已改，点播放重新试听"
                                    }
                                }
                            }
                        }
                    }

                    if (selTrackObj != null) {
                        val tr = selTrackObj
                        EdSlider("轨音量", tr.gainDb.toFloat(), -24f..6f, "%+.1f dB".format(tr.gainDb),
                            onChange = { v ->
                                live(project.copy(tracks = project.tracks.toMutableList().also {
                                    it[selTrack] = tr.copy(gainDb = (Math.round(v * 10.0) / 10.0))
                                }))
                            },
                            onChangeFinished = { endEdit() })
                        if (tr.channel == SpatialSpec.Channel.BOTH) {
                            Text(
                                "双声道会先合并为单声道（反相素材会抵消）；需要左右独立请点「拆左右」",
                                style = T11, modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                    }

                    if (selClipObj != null) {
                        val c = selClipObj
                        val fadeMax = maxOf(0.01f, min(2.0, c.len).toFloat(), c.fadeIn.toFloat(), c.fadeOut.toFloat())
                        EdSlider("片段音量", c.gainDb.toFloat(), -24f..6f, "%+.1f dB".format(c.gainDb),
                            onChange = { v ->
                                updateClip(selTrack, selClip) {
                                    it.copy(gainDb = (Math.round(v * 10.0) / 10.0))
                                }
                            },
                            onChangeFinished = { endEdit() })
                        EdSlider("淡入", c.fadeIn.toFloat(), 0f..fadeMax, "%.2fs".format(c.fadeIn),
                            onChange = { v ->
                                updateClip(selTrack, selClip) {
                                    it.copy(fadeIn = (Math.round(v * 100.0) / 100.0)).normalized()
                                }
                            },
                            onChangeFinished = { endEdit() })
                        EdSlider("淡出", c.fadeOut.toFloat(), 0f..fadeMax, "%.2fs".format(c.fadeOut),
                            onChange = { v ->
                                updateClip(selTrack, selClip) {
                                    it.copy(fadeOut = (Math.round(v * 100.0) / 100.0)).normalized()
                                }
                            },
                            onChangeFinished = { endEdit() })
                    }

                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("导出格式", style = T11)
                        listOf("M4A", "MP3", "FLAC", "WAV").forEachIndexed { i, n ->
                            ToolChip(n, fmt == i) { _ -> fmt = i }
                        }
                        Text("总长 ${fmtTime(total)}", style = T11, modifier = Modifier.padding(start = 4.dp))
                    }
                    Text(
                        "M4A/MP3 有损；FLAC（默认）/WAV 无损",
                        style = T11, modifier = Modifier.padding(top = 2.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SecondaryButton(
                            text = when (playState) {
                                1 -> "准备中…"
                                2 -> "暂停"
                                else -> "播放（实时）"
                            },
                            onClick = { doPlay() },
                            enabled = playState != 1,
                            modifier = Modifier.weight(1f),
                            icon = if (playState == 2) R.drawable.ic_pause else R.drawable.ic_play
                        )
                        PrimaryButton(
                            text = "导出",
                            onClick = { doExport() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        modeHint.ifEmpty { "实时试听：整条时间轴；改片段/音量/3D/低音高音 立即生效；导出仍是整条" },
                        style = T11, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
            }
        }

        if (showSpatial) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                SpatialEditor(
                    initial = project.toSpatial(),
                    previewPath = path,
                    masterGainDb = project.gainDb.toFloat(),
                    bassDb = project.bassDb.toFloat(),
                    trebleDb = project.trebleDb.toFloat(),
                    denoise = project.denoise,
                    denoiseStrength = prefs.denoiseNr(),
                    loudnorm = project.loudnorm,
                    targetLufs = prefs.lufs(),
                    truePeak = prefs.peak(),
                    onApply = { sp ->
                        if (sp != null) {
                            val next = spatialToProject(sp, project, duration).copy(spatialOn = true)
                            if (next != project) { pushUndo(project); project = next; clampSel() }
                        }
                        showSpatial = false
                    },
                    onClose = { showSpatial = false }
                )
            }
        }

        if (showExit) {
            AlertDialog(
                onDismissRequest = { showExit = false },
                title = { Text("放弃修改？") },
                text = { Text("返回后当前时间轴编辑会丢失。") },
                confirmButton = {
                    TextButton(onClick = { showExit = false; onClose() }) { Text("退出") }
                },
                dismissButton = {
                    TextButton(onClick = { showExit = false }) { Text("继续编辑") }
                }
            )
        }
    }
}

// ---------------- 时间轴组件 ----------------

@Composable
private fun Ruler(total: Double, pps: Float, onSeek: (Double) -> Unit) {
    val colors = LocalXingColors.current
    val density = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    val labelStyle = T11.copy(color = TextLow)
    val latestOnSeek by rememberUpdatedState(onSeek)
    Canvas(
        Modifier.width((max(total, 1.0) * pps).toFloat().dp).height(24.dp)
            .pointerInput(pps) {
                detectDragGestures(
                    onDragStart = { pos ->
                        latestOnSeek((pos.x / (pps * density)).toDouble())
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        latestOnSeek((change.position.x / (pps * density)).toDouble())
                    }
                )
            }
            .pointerInput(pps) {
                detectTapGestures { pos ->
                    latestOnSeek((pos.x / (pps * density)).toDouble())
                }
            }
    ) {
        val step = when {
            pps >= 80f -> 0.5
            pps >= 40f -> 1.0
            pps >= 20f -> 5.0
            else -> 10.0
        }
        val w = size.width
        val labelStep = if (step < 1.0) 1.0 else step
        var t = 0.0
        while (t <= total + 1e-6) {
            val x = (t * pps * density).toFloat()
            drawLine(
                colors.line,
                Offset(x, size.height * 0.45f), Offset(x, size.height),
                strokeWidth = 1.dp.toPx()
            )
            if (abs(t % labelStep) < 1e-6) {
                val layout = measurer.measure(fmtRuler(t), labelStyle)
                if (x + layout.size.width < w + 2f) {
                    drawText(layout, topLeft = Offset(x + 3.dp.toPx(), 0f))
                }
            }
            t += step
        }
    }
}

@Composable
private fun TrackHeader(ti: Int, track: TTrack, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalXingColors.current
    Column(
        Modifier.height(64.dp).fillMaxWidth()
            .padding(end = 4.dp, top = 2.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.surface2 else colors.surface.copy(alpha = 0.4f))
            .border(1.dp, if (selected) colors.accent.copy(alpha = 0.5f) else colors.line.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "轨 ${ti + 1}",
            style = T13.copy(
                fontWeight = FontWeight.SemiBold,
                color = if (selected) colors.accent else colors.textHi
            )
        )
        Text(
            when (track.channel) {
                SpatialSpec.Channel.LEFT -> "左声道"
                SpatialSpec.Channel.RIGHT -> "右声道"
                else -> "立体声"
            },
            style = T11.copy(color = colors.textMid)
        )
        if (!track.enabled) {
            Text("已静音", style = T11.copy(color = colors.bad, fontSize = 10.sp))
        }
    }
}

@Composable
private fun TrackRow(
    ti: Int, track: TTrack, total: Double, pps: Float, duration: Double, peaks: FloatArray?,
    snapPoints: List<Double>,
    selTrack: Int, selClip: Int,
    onSelect: (Int) -> Unit,
    onDragStart: () -> Unit,
    onClipDrag: (Int, TClip) -> Unit,
    onDragEnd: (Int) -> Unit
) {
    val colors = LocalXingColors.current
    Box(
        Modifier.width((max(total, 1.0) * pps).toFloat().dp).height(64.dp)
    ) {
        Box(
            Modifier.matchParentSize().padding(vertical = 2.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(
                    if (ti == selTrack) colors.surface2.copy(alpha = 0.55f)
                    else colors.surface.copy(alpha = 0.55f)
                )
                .clickable { onSelect(-1) }
        )
        track.clips.forEachIndexed { ci, c ->
            val others = track.clips.mapIndexedNotNull { j, x ->
                if (j == ci) null else (x.at to (x.at + x.len))
            }
            ClipBox(
                clip = c,
                label = "${ti + 1}-${ci + 1}",
                selected = ti == selTrack && ci == selClip,
                pps = pps, duration = duration, peaks = peaks, snapPoints = snapPoints,
                otherClips = others,
                onSelect = { onSelect(ci) },
                onDragStart = onDragStart,
                onDrag = { nc -> onClipDrag(ci, nc) },
                onDragEnd = { onDragEnd(ci) },
                modifier = Modifier.offset(x = (c.at * pps).toFloat().dp).width(max(6.0, c.len * pps).toFloat().dp)
            )
        }
    }
}

private fun snapTo(v: Double, points: List<Double>, tol: Double): Double {
    var best = v
    var bestD = tol
    for (p in points) {
        val d = abs(p - v)
        if (d < bestD) { bestD = d; best = p }
    }
    return best
}

/** 同轨不允许重叠：在别的片段之间找离 want 最近的空位放下 len 长的片段。 */
private fun freeAt(others: List<Pair<Double, Double>>, len: Double, want: Double): Double {
    val sorted = others.sortedBy { it.first }
    var cursor = 0.0
    val gaps = ArrayList<Pair<Double, Double>>()
    for ((s, e) in sorted) {
        if (s > cursor + 1e-6) gaps.add(cursor to s)
        if (e > cursor) cursor = e
    }
    var best = want.coerceAtLeast(cursor)
    var bestD = abs(best - want)
    for ((gs, ge) in gaps) {
        if (ge - gs + 1e-6 < len) continue
        val cand = want.coerceIn(gs, ge - len)
        val d = abs(cand - want)
        if (d < bestD) { best = cand; bestD = d }
    }
    return best.coerceAtLeast(0.0)
}

@Composable
private fun ClipBox(
    clip: TClip,
    label: String,
    selected: Boolean,
    pps: Float,
    duration: Double,
    peaks: FloatArray?,
    snapPoints: List<Double>,
    otherClips: List<Pair<Double, Double>>,
    onSelect: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (TClip) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalXingColors.current
    val view = LocalView.current
    val latestClip by rememberUpdatedState(clip)
    val latestSnap by rememberUpdatedState(snapPoints)
    val latestOthers by rememberUpdatedState(otherClips)
    val latestSelect by rememberUpdatedState(onSelect)
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragEnd by rememberUpdatedState(onDragEnd)

    Box(
        modifier
            .height(60.dp)
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.16f) else colors.surface2)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.line, RoundedCornerShape(8.dp))
            .pointerInput(pps, duration) {
                val boxWidth = size.width
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val pointerId = down.id
                    var dragging = false
                    var mode = 0 // 1=左边裁剪 2=右边裁剪 3=移动
                    var base = latestClip
                    var others: List<Pair<Double, Double>> = latestOthers
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - downPos.x
                        val dy = change.position.y - downPos.y
                        if (!dragging) {
                            if (abs(dx) > slop || abs(dy) > slop) {
                                dragging = true
                                base = latestClip
                                others = latestOthers
                                val edge = min(20.dp.toPx(), boxWidth / 3f)
                                mode = when {
                                    downPos.x <= edge -> 1
                                    downPos.x >= boxWidth - edge -> 2
                                    else -> 3
                                }
                                latestDragStart()
                                Haptics.light(view)
                            }
                        }
                        if (dragging) {
                            change.consume()
                            val d = (dx / (pps * density)).toDouble()
                            val c = base
                            val tol = (8f / (pps * density)).toDouble()
                            val pts = latestSnap.filter {
                                abs(it - c.at) > 1e-3 && abs(it - (c.at + c.len)) > 1e-3
                            }
                            val nc = when (mode) {
                                1 -> {
                                    // 拖左边：片段起点和源起点一起动，不能压到前一段或源头
                                    val leftLimit = others.filter { it.second <= c.at + 1e-6 }
                                        .maxOfOrNull { it.second } ?: 0.0
                                    val minD = maxOf(-c.srcStart, leftLimit - c.at)
                                    var dd = d.coerceAtLeast(minD).coerceAtMost(c.len - 0.1)
                                    val snappedAt = snapTo(c.at + dd, pts, tol)
                                    dd += snappedAt - (c.at + dd)
                                    dd = dd.coerceAtLeast(minD).coerceAtMost(c.len - 0.1)
                                    c.copy(srcStart = c.srcStart + dd,
                                        at = (c.at + dd).coerceAtLeast(0.0)).normalized()
                                }
                                2 -> {
                                    // 拖右边：只改源终点，不能压到后一段或超出源长度
                                    val rightLimit = others.filter { it.first >= c.at + c.len - 1e-6 }
                                        .minOfOrNull { it.first }
                                    val lower = c.srcStart + 0.1
                                    val upperRaw = if (rightLimit != null)
                                        c.srcStart + (rightLimit - c.at) else max(duration, lower)
                                    val upper = maxOf(lower, min(upperRaw, max(duration, lower)))
                                    var end = (c.srcEnd + d).coerceIn(lower, upper)
                                    val snappedEdge = snapTo(c.at + (end - c.srcStart), pts, tol)
                                    end = (c.srcStart + (snappedEdge - c.at)).coerceIn(lower, upper)
                                    c.copy(srcEnd = end).normalized()
                                }
                                else -> {
                                    val raw = (c.at + d).coerceAtLeast(0.0)
                                    val ls = snapTo(raw, pts, tol)
                                    val rs = snapTo(raw + c.len, pts, tol) - c.len
                                    val dl = abs(ls - raw)
                                    val dr = abs(rs - raw)
                                    val snapped = when {
                                        dl <= tol && dl <= dr -> ls
                                        dr <= tol -> rs
                                        else -> raw
                                    }
                                    c.copy(at = freeAt(others, c.len, snapped.coerceAtLeast(0.0))).normalized()
                                }
                            }
                            latestDrag(nc)
                        }
                    }
                    if (dragging) {
                        latestDragEnd()
                        Haptics.medium(view)
                    } else {
                        latestSelect()
                    }
                }
            }
    ) {
        val waveColor = if (selected) colors.accent else colors.accent.copy(alpha = 0.8f)
        Canvas(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 8.dp)) {
            val pk = peaks
            val w = size.width
            val h = size.height
            val cy = h / 2f
            if (pk != null && pk.isNotEmpty() && duration > 0.05) {
                var x = 0f
                val bucketLen = pk.size / duration
                while (x < w) {
                    val t = clip.srcStart + (x / w) * clip.len
                    val idx = (t * bucketLen).toInt().coerceIn(0, pk.size - 1)
                    val a = pk[idx] * h * 0.48f
                    drawLine(
                        waveColor.copy(alpha = 0.75f),
                        Offset(x, cy - a), Offset(x, cy + a),
                        strokeWidth = 1.5f
                    )
                    x += 1.5f
                }
            }
            drawLine(waveColor.copy(alpha = 0.25f), Offset(0f, cy), Offset(w, cy), strokeWidth = 2f)
        }
        Text(
            label,
            style = T11.copy(fontSize = 10.sp, color = if (selected) colors.accent else colors.textMid),
            maxLines = 1,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 1.dp)
        )
        if (selected) {
            Box(
                Modifier.align(Alignment.CenterStart).width(9.dp).fillMaxHeight()
                    .background(colors.accent.copy(alpha = 0.85f))
            )
            Box(
                Modifier.align(Alignment.CenterEnd).width(9.dp).fillMaxHeight()
                    .background(colors.accent.copy(alpha = 0.85f))
            )
        }
    }
}

// ---------------- 小控件 ----------------

@Composable
private fun ToolBtn(label: String, icon: Int, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        AppIcon(icon, null, tint = TextHi, size = 16.dp)
        Text(label, style = T13)
    }
}

@Composable
private fun ToolChip(label: String, on: Boolean, onClick: (Boolean) -> Unit) {
    Text(
        label,
        style = T13.copy(color = if (on) OnAccent else TextMid),
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (on) Accent else Surface2)
            .border(1.dp, if (on) Accent else Line, RoundedCornerShape(10.dp))
            .clickable { onClick(!on) }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    )
}

@Composable
private fun EdSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = T13, modifier = Modifier.width(56.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            valueRange = range,
            modifier = Modifier.weight(1f).height(34.dp),
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Line)
        )
        Text(
            text, style = T13.copy(color = TextMid), modifier = Modifier.width(70.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}
