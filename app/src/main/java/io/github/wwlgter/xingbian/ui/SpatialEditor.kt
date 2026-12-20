package io.github.wwlgter.xingbian.ui

import androidx.activity.compose.BackHandler
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.R
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.engine.MediaInfo
import io.github.wwlgter.xingbian.engine.Probe
import io.github.wwlgter.xingbian.engine.SpatialSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private fun defaultSpatial(): SpatialSpec {
    val s = SpatialSpec()
    s.binaural = true
    s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0))
    return s
}

/**
 * 3D 声场编辑器：真 3D 半透明人头 + 磁场/气场；在头上直接拖声源。
 * 参数只显示当前声源的「晚多久出现 / 声音大小 / 环绕旋转」，
 * 方位和仰角默认靠拖，精确数值收进「精确方向」。
 */
@Composable
fun SpatialEditor(
    initial: SpatialSpec?,
    previewPath: String?,
    masterGainDb: Float = 0f,
    bassDb: Float = 0f,
    trebleDb: Float = 0f,
    denoise: Boolean = false,
    denoiseStrength: Int = 12,
    loudnorm: Boolean = false,
    targetLufs: Int = -16,
    truePeak: Double = -1.5,
    onApply: (SpatialSpec?) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val hrtfDir = remember { Hrtf.dir(ctx) }
    var spec by remember { mutableStateOf(initial?.copy() ?: defaultSpatial()) }
    var sel by remember { mutableIntStateOf(0) }
    var playState by remember { mutableIntStateOf(0) }
    var err by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    var fallback by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var pendingPreset by remember { mutableIntStateOf(-1) }
    var focusAz by remember { mutableStateOf<Double?>(null) }
    var focusToken by remember { mutableIntStateOf(0) }
    var sourceDur by remember { mutableDoubleStateOf(0.0) }
    var peaks by remember { mutableStateOf<FloatArray?>(null) }
    var playheadSec by remember { mutableDoubleStateOf(0.0) }
    var rangeA by remember { mutableStateOf<Double?>(null) }
    var rangeB by remember { mutableStateOf<Double?>(null) }
    var loopRange by remember { mutableStateOf(false) }
    var pendingSeekMs by remember { mutableLongStateOf(0L) }
    var loudGain by remember { mutableDoubleStateOf(0.0) }
    var dirty by remember { mutableStateOf(false) }
    var showDiscard by remember { mutableStateOf(false) }
    val playToken = remember { AtomicInteger(0) }
    val active = remember { AtomicBoolean(true) }
    BackHandler { if (dirty) showDiscard = true else onClose() }

    val totalSec = remember(spec, sourceDur) {
        var end = 0.0
        for (t in spec.taps) {
            if (!t.enabled) continue
            val clips = t.clips
            if (clips != null && clips.isNotEmpty()) {
                for (c in clips) end = maxOf(end, c.at + (c.srcEnd - c.srcStart))
            } else if (sourceDur > 0.0) {
                end = maxOf(end, sourceDur + t.delayMs / 1000.0)
            }
        }
        if (end <= 0.0) sourceDur else end
    }
    val totalNow by rememberUpdatedState(totalSec)

    LaunchedEffect(previewPath) {
        if (previewPath != null) {
            Realtime.prewarm(ctx, previewPath, denoise, denoiseStrength)
            val res = withContext(Dispatchers.IO) {
                val mi = runCatching { Probe.raw(previewPath) }.getOrNull()
                    ?.let { runCatching { MediaInfo.parse(it) }.getOrNull() }
                val dur = mi?.duration ?: 0.0
                val pk = if (dur > 0.05) computePeaks(ctx, previewPath, 600) else null
                dur to pk
            }
            sourceDur = res.first
            peaks = res.second
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            active.set(false)
            Preview.stop()
            Realtime.release()
        }
    }

    // 实时播放时，改参数立刻生效
    LaunchedEffect(playState, fallback, spec, masterGainDb, bassDb, trebleDb) {
        if (playState == 2) {
            if (fallback) {
                hint = "渲染试听（非实时）：点「重新渲染试听」应用当前参数"
            } else {
                delay(16)
                Realtime.update(spec, (masterGainDb + loudGain).toFloat(), bassDb, trebleDb)
            }
        }
    }

    // 整段播完自动回到「试听」状态；同时更新播放头、处理 A-B 试听段
    LaunchedEffect(playState, fallback) {
        if (playState == 2) {
            var started = false
            var idle = 0
            while (playState == 2) {
                if (fallback) {
                    if (pendingSeekMs > 0L && Preview.durationMs() > 0) {
                        Preview.seekTo(pendingSeekMs)
                        playheadSec = (pendingSeekMs / 1000.0).coerceIn(0.0, max(0.01, totalNow))
                        pendingSeekMs = 0L
                    }
                } else if (Realtime.isPlaying()) {
                    started = true
                    idle = 0
                } else {
                    if (Realtime.positionMs() > 0) started = true
                    idle++
                    if (started || idle > 8) {
                        val code = Realtime.lastErrorCode()
                        if (code != 0) err = "音频流中断（$code）"
                        playState = 0
                        break
                    }
                }
                val ms = if (fallback) Preview.positionMs().toLong() else Realtime.positionMs()
                playheadSec = (ms / 1000.0).coerceIn(0.0, max(0.01, totalNow))
                val a = rangeA
                val b = rangeB
                if (a != null && b != null && b > a + 0.03 && playheadSec >= b - 0.02) {
                    if (loopRange) {
                        if (fallback) Preview.seekTo((a * 1000).toLong()) else Realtime.seek((a * 1000).toLong())
                        playheadSec = a
                        delay(80)
                        continue
                    } else {
                        if (fallback) Preview.stop() else Realtime.pause()
                        playState = 0
                        playheadSec = b
                        break
                    }
                }
                if (fallback && playState == 2) {
                    delay(80)
                    continue
                }
                delay(80)
            }
        }
    }

    fun update(block: (SpatialSpec) -> Unit) {
        val c = spec.copy()
        block(c)
        spec = c
        dirty = true
        if (sel >= c.taps.size) sel = maxOf(0, c.taps.size - 1)
    }

    /** 快捷模板：保留第 1 个声源（及其全部参数/片段），单点=1 个，前后=再复制一个到正对面。 */
    fun applyPreset(kind: Int) {
        update { c ->
            val first = c.taps.getOrNull(0)?.copy()
                ?: SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0)
            val out = ArrayList<SpatialSpec.Tap>()
            out.add(first)
            if (kind == 3) {
                val back = first.copy()
                back.azimuth = (first.azimuth + 180.0) % 360.0
                out.add(back)
            }
            c.taps.clear()
            c.taps.addAll(out)
            c.rotationDegPerSec = 0.0
        }
        sel = 0
    }

    fun seekSec(tt: Double) {
        val t = tt.coerceIn(0.0, max(totalSec, 0.0))
        playheadSec = t
        if (playState == 2) {
            if (fallback) {
                if (!Preview.seekTo((t * 1000).toLong())) hint = "渲染试听还没准备好，稍后再拖"
            } else {
                Realtime.seek((t * 1000).toLong())
            }
        }
    }

    fun markRangeA() {
        val b = rangeB
        if (b != null && playheadSec >= b - 0.02) rangeB = null
        rangeA = playheadSec
        if (rangeB == null) loopRange = false
        err = ""
    }

    fun markRangeB() {
        val a = rangeA
        if (a == null) {
            err = "先点 A 设试听起点"
            return
        }
        if (playheadSec <= a + 0.03) {
            err = "B 要设在 A 后面"
            return
        }
        rangeB = playheadSec
        err = ""
    }

    fun toggleTrial() {
        val path = previewPath
        if (path == null) return
        if (playState == 2) {
            playToken.incrementAndGet()
            Realtime.pause(); Preview.stop(); playState = 0
            fallback = false; hint = ""; pendingSeekMs = 0L
        } else if (playState != 1) {
            val token = playToken.incrementAndGet()
            playState = 1; err = ""; hint = ""; fallback = false
            var startMs = (playheadSec * 1000).toLong()
            if (playheadSec >= totalSec - 0.05) {
                playheadSec = 0.0
                startMs = 0L
            }
            val abStart = rangeA
            val abEnd = rangeB
            if (abStart != null && abEnd != null && abEnd > abStart + 0.03
                && (playheadSec < abStart || playheadSec >= abEnd - 0.01)) {
                playheadSec = abStart
                startMs = (abStart * 1000).toLong()
            }
            val snap = spec.copy()
            Thread {
                val handler = Handler(Looper.getMainLooper())
                val g = if (loudnorm) {
                    Loudness.previewGainDb(ctx, path, denoise, denoiseStrength, targetLufs, truePeak,
                        masterGainDb.toDouble())
                } else 0.0
                val live = Realtime.start(ctx, path, snap, (masterGainDb + g).toFloat(), startMs, bassDb, trebleDb,
                    denoise, denoiseStrength)
                handler.post {
                    if (!active.get() || token != playToken.get()) return@post
                    if (live) {
                        loudGain = g
                        playState = 2
                    } else {
                        val reason = Realtime.lastError
                        if (reason.startsWith("源音频解码失败") || reason.contains("PCM")
                            || reason.contains("HRIR") || reason.contains("没有可播放")
                            || reason == "已取消") {
                            playState = 0
                            err = "试听失败：$reason"
                            return@post
                        }
                        Thread {
                            val f = Preview.renderSpatial(ctx, path, snap, hrtfDir,
                                seconds = 0, masterGainDb = masterGainDb,
                                bassDb = bassDb.roundToInt(),
                                trebleDb = trebleDb.roundToInt(),
                                denoise = denoise, denoiseStrength = denoiseStrength,
                                loudnorm = loudnorm, targetLufs = targetLufs, truePeak = truePeak)
                            handler.post {
                                if (!active.get() || token != playToken.get()) return@post
                                if (f == null) {
                                    playState = 0; err = "试听失败"
                                } else {
                                    fallback = true
                                    hint = "渲染试听（非实时）：点「重新渲染试听」应用当前参数"
                                    err = ""
                                    val ok = Preview.play(f) {
                                        if (active.get() && token == playToken.get()) {
                                            playState = 0; fallback = false; hint = ""
                                        }
                                    }
                                    if (ok) {
                                        pendingSeekMs = startMs
                                        playState = 2
                                    } else {
                                        playState = 0; fallback = false; hint = ""
                                        err = "播放失败"
                                    }
                                }
                            }
                        }.start()
                    }
                }
            }.start()
        }
    }

    /** fallback 渲染播完后，用当前参数重新渲染并播放。 */
    fun rerenderFallback() {
        playToken.incrementAndGet()
        Preview.stop()
        playState = 0
        fallback = false
        hint = ""
        pendingSeekMs = 0L
        toggleTrial()
    }

    val safeSel = sel.coerceIn(0, maxOf(0, spec.taps.size - 1))
    val tap = spec.taps.getOrNull(safeSel)
    val playing = playState == 2 || playState == 3

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { if (dirty) showDiscard = true else onClose() }) {
                AppIcon(R.drawable.ic_arrow_left, "返回", size = 22.dp)
            }
            Text("3D 声场", style = T20, modifier = Modifier.weight(1f))
            Text(
                "完成",
                style = T15.copy(color = Accent, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.clip(RoundedCornerShape(10.dp))
                    .clickable { onApply(spec) }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }

        Box(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(286.dp)
        ) {
            SpatialScene(
                spec = spec,
                selected = safeSel,
                playing = playing,
                focusAz = focusAz,
                focusToken = focusToken,
                onSelect = { sel = it },
                onMove = { i, dAz, dEl ->
                    update { c ->
                        if (i in c.taps.indices) {
                            val t = c.taps[i]
                            t.azimuth = ((t.azimuth + dAz) % 360.0 + 360.0) % 360.0
                            t.elevation = (t.elevation + dEl).coerceIn(-90.0, 90.0)
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        Text(
            "按住光点拖：左右方向 · 上下高低；空白处拖：转视角；双指：缩放",
            style = T11.copy(color = TextLow),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
        )

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("快捷", style = T11)
            listOf("单点" to 0, "顺时针" to 1, "逆时针" to 2, "前后" to 3).forEach { (name, kind) ->
                val on = when (kind) {
                    0 -> spec.taps.size == 1 && spec.rotationDegPerSec == 0.0
                    1 -> spec.rotationDegPerSec > 0
                    2 -> spec.rotationDegPerSec < 0
                    else -> spec.taps.size == 2
                }
                SmallChip(name, on) {
                    err = ""
                    if (kind == 1 || kind == 2) {
                        val c = spec.copy()
                        c.rotationDegPerSec = if (kind == 1) 60.0 else -60.0
                        spec = c
                        dirty = true
                    } else {
                        // 只保留第 1 个声源（及其全部参数/片段）；只有会丢掉后续声源的片段时才确认
                        if (spec.taps.drop(1).any { it.clips?.isNotEmpty() == true }) {
                            pendingPreset = kind
                        } else {
                            applyPreset(kind)
                        }
                    }
                }
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                spec.taps.forEachIndexed { i, _ ->
                    SmallChip("声源 ${i + 1}", i == safeSel) { sel = i }
                }
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Surface2)
                        .border(1.dp, Line, RoundedCornerShape(10.dp))
                        .clickable {
                            if (spec.taps.size >= 24) {
                                err = "最多 24 个声源"
                            } else {
                                err = ""
                                val base = spec.taps.getOrNull(safeSel) ?: SpatialSpec.Tap()
                                val nAz = (base.azimuth + 15.0) % 360.0
                                update { c ->
                                    val b = c.taps.getOrNull(safeSel) ?: SpatialSpec.Tap()
                                    val n = b.copy()
                                    n.azimuth = nAz
                                    c.taps.add(n)
                                }
                                sel = spec.taps.size - 1
                                focusAz = nAz
                                focusToken++
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon(R.drawable.ic_plus, null, tint = Accent, size = 15.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("添加", style = T13.copy(color = Accent))
                }
            }

            if (tap != null) {
                SurfaceCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("声源 ${safeSel + 1}", style = T15.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                if (spec.taps.size >= 24) {
                                    err = "最多 24 个声源"
                                } else {
                                    err = ""
                                    val nAz = (tap.azimuth + 15.0) % 360.0
                                    update { c ->
                                        val base = c.taps[safeSel]
                                        val n = base.copy()
                                        n.azimuth = nAz
                                        c.taps.add(n)
                                    }
                                    sel = spec.taps.size - 1
                                    focusAz = nAz
                                    focusToken++
                                }
                            }) { AppIcon(R.drawable.ic_copy, "复制这条", tint = TextMid, size = 18.dp) }
                            IconButton(onClick = {
                                update { c ->
                                    if (c.taps.size > 1) c.taps.removeAt(safeSel)
                                    else { c.taps.clear(); c.taps.add(SpatialSpec.Tap()) }
                                }
                                sel = sel.coerceIn(0, maxOf(0, spec.taps.size - 1))
                            }) { AppIcon(R.drawable.ic_trash, "删除这条", tint = TextMid, size = 18.dp) }
                        }

                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("取自", style = T11, modifier = Modifier.width(38.dp))
                            SmallChip("双声道", tap.channel == SpatialSpec.Channel.BOTH) { update { c -> c.taps[safeSel].channel = SpatialSpec.Channel.BOTH } }
                            SmallChip("左声道", tap.channel == SpatialSpec.Channel.LEFT) { update { c -> c.taps[safeSel].channel = SpatialSpec.Channel.LEFT } }
                            SmallChip("右声道", tap.channel == SpatialSpec.Channel.RIGHT) { update { c -> c.taps[safeSel].channel = SpatialSpec.Channel.RIGHT } }
                        }

                        val clips = tap.clips
                        if (clips == null) {
                            LabeledSlider(
                                "晚多久出现",
                                tap.delayMs.toFloat(), 0f..2000f, "${tap.delayMs} ms"
                            ) { v -> update { c -> c.taps[safeSel].delayMs = v.roundToInt() } }
                        } else {
                            val startAt = clips.minOfOrNull { it.at } ?: 0.0
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("晚多久出现", style = T13, modifier = Modifier.width(78.dp))
                                Text(
                                    "片段模式 · 起始 ${"%.1f".format(startAt)}s（在时间轴调整）",
                                    style = T11
                                )
                            }
                        }

                        LabeledSlider(
                            "声音大小",
                            tap.gainDb.toFloat(), -24f..6f, "%+.1f dB".format(tap.gainDb)
                        ) { v -> update { c -> c.taps[safeSel].gainDb = Math.round(v * 10.0) / 10.0 } }

                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { advanced = !advanced }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("精确方向", style = T13)
                            Spacer(Modifier.weight(1f))
                            Text(
                                "方位 ${tap.azimuth.roundToInt() % 360}° · 高低 ${tap.elevation.roundToInt()}°",
                                style = T11
                            )
                            Spacer(Modifier.width(4.dp))
                            AppIcon(
                                if (advanced) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                                null, tint = TextLow, size = 16.dp
                            )
                        }
                        if (advanced) {
                            LabeledSlider("方位", tap.azimuth.toFloat(), 0f..360f, "${tap.azimuth.roundToInt() % 360}°") { v ->
                                update { c -> c.taps[safeSel].azimuth = v.toDouble() }
                            }
                            LabeledSlider("高低", tap.elevation.toFloat(), -90f..90f, "${tap.elevation.roundToInt()}°") { v ->
                                update { c -> c.taps[safeSel].elevation = v.toDouble() }
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        Text("这个声源的运动（只影响声源 ${safeSel + 1}）", style = T11)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val mode = tap.motion
                            SmallChip("静止", mode == SpatialSpec.Motion.NONE) {
                                update { c -> c.taps[safeSel].motion = SpatialSpec.Motion.NONE }
                            }
                            SmallChip("顺时针", mode == SpatialSpec.Motion.CW) {
                                update { c -> c.taps[safeSel].motion = SpatialSpec.Motion.CW }
                            }
                            SmallChip("逆时针", mode == SpatialSpec.Motion.CCW) {
                                update { c -> c.taps[safeSel].motion = SpatialSpec.Motion.CCW }
                            }
                            SmallChip("左右摆", mode == SpatialSpec.Motion.SWING_LR) {
                                update { c -> c.taps[safeSel].motion = SpatialSpec.Motion.SWING_LR }
                            }
                            SmallChip("前后摆", mode == SpatialSpec.Motion.SWING_FB) {
                                update { c -> c.taps[safeSel].motion = SpatialSpec.Motion.SWING_FB }
                            }
                        }
                        if (tap.motion == SpatialSpec.Motion.CW || tap.motion == SpatialSpec.Motion.CCW) {
                            val seconds = (360.0 / tap.motionSpeed.coerceAtLeast(1.0)).coerceIn(2.0, 30.0)
                            LabeledSlider("转一圈", seconds.toFloat(), 2f..30f, "${seconds.roundToInt()} 秒") { v ->
                                update { c -> c.taps[safeSel].motionSpeed = 360.0 / v.toDouble() }
                            }
                        } else if (tap.motion == SpatialSpec.Motion.SWING_LR || tap.motion == SpatialSpec.Motion.SWING_FB) {
                            val period = tap.motionPeriod.coerceIn(0.5, 12.0).toFloat()
                            LabeledSlider("一次来回", period, 0.5f..12f, "%.1f 秒".format(period)) { v ->
                                update { c -> c.taps[safeSel].motionPeriod = v.toDouble() }
                            }
                            val range = tap.motionRange.coerceIn(10.0, 180.0).toFloat()
                            LabeledSlider("摆幅", range, 10f..180f, "${range.roundToInt()}°") { v ->
                                update { c -> c.taps[safeSel].motionRange = v.toDouble() }
                            }
                        }
                    }
                }
            }

            // 全局参数：影响所有声源，和上面的“这个声源”明确分开
            SurfaceCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("整体旋转（所有声源一起）", style = T11, modifier = Modifier.weight(1f))
                        SmallChip("关", spec.rotationDegPerSec == 0.0) { update { c -> c.rotationDegPerSec = 0.0 } }
                        Spacer(Modifier.width(6.dp))
                        SmallChip("顺时针", spec.rotationDegPerSec > 0) {
                            update { c -> c.rotationDegPerSec = abs(c.rotationDegPerSec).let { if (it < 1.0) 60.0 else it } }
                        }
                        Spacer(Modifier.width(6.dp))
                        SmallChip("逆时针", spec.rotationDegPerSec < 0) {
                            update { c -> c.rotationDegPerSec = -abs(c.rotationDegPerSec).let { if (it < 1.0) 60.0 else it } }
                        }
                    }
                    if (spec.rotationDegPerSec != 0.0) {
                        val seconds = (360.0 / abs(spec.rotationDegPerSec)).coerceIn(4.0, 30.0)
                        LabeledSlider("整体转一圈", seconds.toFloat(), 4f..30f, "${seconds.roundToInt()} 秒") { v ->
                            val sign = if (spec.rotationDegPerSec < 0) -1.0 else 1.0
                            update { c -> c.rotationDegPerSec = sign * 360.0 / v.toDouble() }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("空间模式", style = T11, modifier = Modifier.width(64.dp))
                        SmallChip("双耳 3D", spec.binaural) { update { c -> c.binaural = true } }
                        SmallChip("普通声像", !spec.binaural) { update { c -> c.binaural = false } }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${fmtTime(playheadSec)} / ${fmtTime(totalSec)}", style = T11, modifier = Modifier.width(86.dp))
                WaveformBar(
                    peaks = peaks,
                    duration = totalSec,
                    position = playheadSec,
                    onSeek = { seekSec(it) },
                    modifier = Modifier.weight(1f),
                    rangeA = rangeA,
                    rangeB = rangeB
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("试听段", style = T11)
                SmallChip("A ${rangeA?.let { fmtTime(it) } ?: "--"}", false) { markRangeA() }
                SmallChip("B ${rangeB?.let { fmtTime(it) } ?: "--"}", false) { markRangeB() }
                SmallChip("循环", loopRange) {
                    if (rangeA != null && rangeB != null) loopRange = !loopRange
                    else err = "先在播放头位置设 A 和 B"
                }
                if (rangeA != null || rangeB != null) {
                    SmallChip("清除", false) {
                        rangeA = null; rangeB = null; loopRange = false; err = ""
                    }
                }
            }
            if (err.isNotEmpty()) Text(err, style = T11.copy(color = Bad), modifier = Modifier.padding(bottom = 4.dp))
            if (hint.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(hint, style = T11, modifier = Modifier.weight(1f))
                    if (fallback) {
                        Text(
                            "重新渲染试听",
                            style = T11.copy(color = Accent),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { rerenderFallback() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            if (previewPath == null) {
                Text("先选一个音频文件才能试听", style = T11, modifier = Modifier.padding(bottom = 6.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SecondaryButton(
                    text = when (playState) {
                        1 -> "准备中…"
                        2 -> "停止试听"
                        else -> "试听（整段实时）"
                    },
                    onClick = { toggleTrial() },
                    enabled = previewPath != null && playState != 1,
                    modifier = Modifier.weight(1f),
                    icon = if (playState == 2) R.drawable.ic_square else R.drawable.ic_play
                )
                PrimaryButton(
                    text = "应用这个声场",
                    onClick = { onApply(spec) },
                    modifier = Modifier.weight(1f),
                    icon = R.drawable.ic_check
                )
            }
        }

        if (pendingPreset >= 0) {
            AlertDialog(
                onDismissRequest = { pendingPreset = -1 },
                title = { Text("替换声源？") },
                text = { Text("这个快捷模板会以第 1 个声源为准，后面声源上的时间轴片段会被删掉。") },
                confirmButton = {
                    TextButton(onClick = {
                        val kind = pendingPreset
                        pendingPreset = -1
                        applyPreset(kind)
                    }) { Text("替换") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingPreset = -1 }) { Text("取消") }
                }
            )
        }

        if (showDiscard) {
            AlertDialog(
                onDismissRequest = { showDiscard = false },
                title = { Text("放弃 3D 修改？") },
                text = { Text("返回后这次在 3D 声场里做的修改不会应用。") },
                confirmButton = {
                    TextButton(onClick = { showDiscard = false; onClose() }) { Text("放弃") }
                },
                dismissButton = {
                    TextButton(onClick = { showDiscard = false }) { Text("继续编辑") }
                }
            )
        }
    }
}

@Composable
private fun SmallChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = T13.copy(color = if (on) OnAccent else TextMid),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) Accent else Surface2)
            .border(1.dp, if (on) Accent else Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    onChange: (Float) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = T13, modifier = Modifier.width(78.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f).height(36.dp),
            colors = SliderDefaults.colors(
                thumbColor = Accent,
                activeTrackColor = Accent,
                inactiveTrackColor = Line
            )
        )
        Text(
            text,
            style = T13.copy(color = TextMid),
            modifier = Modifier.width(64.dp),
            textAlign = TextAlign.End
        )
    }
}
