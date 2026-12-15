package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.engine.Probe
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.engine.MediaInfo
import io.github.wwlgter.xingbian.engine.Segment
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.engine.Spec
import io.github.wwlgter.xingbian.model.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 音频编辑器里可撤销的一套编辑状态。 */
private data class Edits(
    val segments: List<Pair<Double, Double>> = emptyList(),
    val fadeIn: Double = 0.0,
    val fadeOut: Double = 0.0,
    val gainDb: Double = 0.0,
    val tempo: Double = 1.0,
    val bassDb: Int = 0,
    val trebleDb: Int = 0,
    val denoise: Boolean = false,
    val loudnorm: Boolean = false,
    val spatial: SpatialSpec? = null
)

private fun removeRange(segs: List<Pair<Double, Double>>, a: Double, b: Double): List<Pair<Double, Double>> {
    val out = ArrayList<Pair<Double, Double>>()
    for ((s, e) in segs) {
        if (e <= a || s >= b) { out.add(s to e); continue }
        if (s < a) out.add(s to a)
        if (e > b) out.add(b to e)
    }
    return out.filter { it.second - it.first > 0.02 }
}

/** 距 0 最近的零点（避免删剪辑点爆音）。 */
private fun snapZero(segs: List<Pair<Double, Double>>, dur: Double): List<Pair<Double, Double>> =
    segs.map { (a, b) -> a.coerceIn(0.0, dur) to b.coerceIn(0.0, dur) }
        .filter { it.second - it.first > 0.02 }

private fun computePeaks(ctx: android.content.Context, path: String, buckets: Int): FloatArray? {
    val raw = File(ctx.cacheDir, "waveform_${System.currentTimeMillis()}.raw")
    val args = arrayOf(
        "-hide_banner", "-nostdin", "-y", "-i", path, "-vn",
        "-ac", "1", "-ar", "4000", "-f", "s16le", raw.absolutePath
    )
    val s = try { FFmpegKit.executeWithArguments(args) } catch (e: Exception) { return null }
    if (!ReturnCode.isSuccess(s.returnCode) || !raw.isFile) { raw.delete(); return null }
    val bytes = runCatching { raw.readBytes() }.getOrNull()
    raw.delete()
    if (bytes == null) return null
    val n = bytes.size / 2
    if (n <= 0) return null
    val out = FloatArray(buckets)
    for (b in 0 until buckets) {
        val from = (n.toLong() * b / buckets).toInt()
        val to = max(from + 1, (n.toLong() * (b + 1) / buckets).toInt())
        var mx = 0
        var i = from
        while (i < to && i < n) {
            val lo = bytes[i * 2].toInt() and 0xff
            val hi = bytes[i * 2 + 1].toInt()
            val sv = ((hi shl 8) or lo).toShort().toInt()
            val av = if (sv < 0) -sv else sv
            if (av > mx) mx = av
            i++
        }
        out[b] = (mx / 32767f).coerceIn(0f, 1f)
    }
    return out
}

@Composable
fun AudioEditor(
    path: String,
    displayName: String = File(path).name,
    onClose: () -> Unit,
    onExported: () -> Unit
) {
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<MediaInfo?>(null) }
    var peaks by remember { mutableStateOf<FloatArray?>(null) }
    var loading by remember { mutableStateOf(true) }
    var state by remember { mutableStateOf(Edits()) }
    val undoStack = remember { mutableStateListOf<Edits>() }
    val redoStack = remember { mutableStateListOf<Edits>() }
    var selA by remember { mutableDoubleStateOf(0.0) }
    var selB by remember { mutableDoubleStateOf(0.0) }
    var clip by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var showSpatial by remember { mutableStateOf(false) }
    var fmt by remember { mutableIntStateOf(0) }
    var playState by remember { mutableIntStateOf(0) }
    var editBase by remember { mutableStateOf<Edits?>(null) }
    var err by remember { mutableStateOf("") }

    val duration = info?.duration ?: 0.0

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
        state = Edits(segments = if (res.first != null && res.first!!.duration > 0)
            listOf(0.0 to res.first!!.duration) else emptyList())
        loading = false
    }

    DisposableEffect(Unit) { onDispose { Preview.stop() } }

    fun commit(new: Edits) {
        editBase = null
        if (new == state) return
        undoStack.add(state)
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
        state = new
    }

    // 拖动滑杆时实时改声音，松手才记一步撤销，避免每一像素都进撤销栈
    fun beginEdit() {
        if (editBase == null) editBase = state
    }

    fun liveEdit(new: Edits) {
        beginEdit()
        state = new
    }

    fun endEdit() {
        val base = editBase ?: return
        editBase = null
        if (base != state) {
            undoStack.add(base)
            if (undoStack.size > 40) undoStack.removeAt(0)
            redoStack.clear()
        }
    }

    fun buildSpec(): Spec? {
        val mi = info ?: return null
        val s = Spec.audio(path, "")
        s.audioCodec = when (fmt) { 0 -> "aac"; 1 -> "libmp3lame"; 2 -> "flac"; else -> "pcm_s16le" }
        if (fmt == 0 || fmt == 1) s.bitrateKbps = 192
        s.segments = state.segments.map { Segment(it.first, it.second) }
        s.fadeIn = state.fadeIn
        s.fadeOut = state.fadeOut
        s.gainDb = state.gainDb
        s.tempo = state.tempo
        s.bassDb = state.bassDb
        s.trebleDb = state.trebleDb
        s.denoise = state.denoise
        s.loudnorm = state.loudnorm
        s.spatial = state.spatial
        s.hrtfDir = if (state.spatial != null) Hrtf.dir(ctx) else null
        s.info = mi
        s.threads = Prefs(ctx).threads()
        return s
    }

    fun doPreview() {
        if (playState == 2) { Preview.stop(); playState = 0; return }
        if (state.segments.isEmpty()) { err = "没有保留任何片段"; return }
        val spec = buildSpec() ?: return
        playState = 1; err = ""
        Thread {
            val f = Preview.renderSpec(ctx, spec)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (f == null) {
                    playState = 0; err = "试听渲染失败"
                } else {
                    val ok = Preview.play(f) { playState = 0 }
                    if (ok) playState = 2 else { playState = 0; err = "播放失败" }
                }
            }
        }.start()
    }

    fun doExport() {
        if (state.segments.isEmpty()) { err = "没有保留任何片段"; return }
        val spec = buildSpec() ?: return
        val prefs = Prefs(ctx)
        val dir = prefs.resolvedOutDir(ctx)
        if (!dir.exists()) dir.mkdirs()
        val ext = when (fmt) { 0 -> ".m4a"; 1 -> ".mp3"; 2 -> ".flac"; else -> ".wav" }
        val base = displayName.substringBeforeLast('.').ifEmpty { "audio" } + "-编辑"
        val out = Fs.unique(dir, base + ext, false)
        spec.output = out.absolutePath
        val task = Task(System.currentTimeMillis(), Item.ofFile(File(path)), out.name, out, spec, "编辑器")
        Queue.get(ctx).addAll(listOf(task))
        onExported()
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.IconButton(onClick = onClose) {
                    AppIcon(R.drawable.ic_arrow_left, "返回", size = 22.dp)
                }
                Spacer(Modifier.width(2.dp))
                Text(
                    displayName, style = T15.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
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
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    // 波形
                    Waveform(
                        peaks = peaks,
                        duration = duration,
                        segments = state.segments,
                        selA = selA, selB = selB,
                        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(130.dp),
                        onSelStart = { t -> selA = t; selB = t },
                        onSelMove = { t -> selB = t },
                        onSelEnd = { if (selA > selB) { val x = selA; selA = selB; selB = x } }
                    )
                    val selLen = abs(selB - selA)
                    Text(
                        if (selLen > 0.05) "选中 ${fmtTime(min(selA, selB))} – ${fmtTime(max(selA, selB))}（${fmtTime(selLen)}）"
                        else "在波形上拖动，选一段",
                        style = T11, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )

                    // 剪辑按钮
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EditBtn("保留选中", enabled = selLen > 0.05) {
                            commit(state.copy(segments = snapZero(listOf(min(selA, selB) to max(selA, selB)), duration)))
                        }
                        EditBtn("删除选中", enabled = selLen > 0.05) {
                            commit(state.copy(segments = removeRange(state.segments, min(selA, selB), max(selA, selB))))
                        }
                        EditBtn("复制", enabled = selLen > 0.05) {
                            clip = min(selA, selB) to max(selA, selB)
                        }
                        EditBtn("粘贴到末尾", enabled = clip != null) {
                            val c = clip ?: return@EditBtn
                            commit(state.copy(segments = state.segments + (c.first to c.second)))
                        }
                        EditBtn("全选", enabled = duration > 0.05) {
                            selA = 0.0; selB = duration
                        }
                        EditBtn("撤销", enabled = undoStack.isNotEmpty()) {
                            if (undoStack.isNotEmpty()) {
                                redoStack.add(state)
                                state = undoStack.removeAt(undoStack.size - 1)
                            }
                        }
                        EditBtn("重做", enabled = redoStack.isNotEmpty()) {
                            if (redoStack.isNotEmpty()) {
                                undoStack.add(state)
                                state = redoStack.removeAt(redoStack.size - 1)
                            }
                        }
                        EditBtn(
                            "还原",
                            enabled = state != Edits(segments = listOf(0.0 to duration))
                        ) {
                            commit(Edits(segments = listOf(0.0 to duration)))
                            selA = 0.0; selB = 0.0
                        }
                    }

                    // 效果
                    Text(
                        "效果",
                        style = T11, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp)
                    )
                    EdSlider("淡入", state.fadeIn.toFloat(), 0f..min(5.0, duration).toFloat(), "%.1fs".format(state.fadeIn),
                        onChange = { v -> liveEdit(state.copy(fadeIn = v.toDouble())) },
                        onChangeFinished = { endEdit() })
                    EdSlider("淡出", state.fadeOut.toFloat(), 0f..min(5.0, duration).toFloat(), "%.1fs".format(state.fadeOut),
                        onChange = { v -> liveEdit(state.copy(fadeOut = v.toDouble())) },
                        onChangeFinished = { endEdit() })
                    EdSlider("音量", state.gainDb.toFloat(), -24f..12f, "%+.1f dB".format(state.gainDb),
                        onChange = { v -> liveEdit(state.copy(gainDb = (Math.round(v * 10.0) / 10.0))) },
                        onChangeFinished = { endEdit() })
                    EdSlider("速度", state.tempo.toFloat(), 0.5f..2.0f, "%.2fx".format(state.tempo),
                        onChange = { v -> liveEdit(state.copy(tempo = (Math.round(v *100.0) / 100.0))) },
                        onChangeFinished = { endEdit() })
                    EdSlider("低音", state.bassDb.toFloat(), -12f..12f, "%+d dB".format(state.bassDb),
                        onChange = { v -> liveEdit(state.copy(bassDb = v.roundToInt())) },
                        onChangeFinished = { endEdit() })
                    EdSlider("高音", state.trebleDb.toFloat(), -12f..12f, "%+d dB".format(state.trebleDb),
                        onChange = { v -> liveEdit(state.copy(trebleDb = v.roundToInt())) },
                        onChangeFinished = { endEdit() })
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Toggle("降噪", state.denoise) { commit(state.copy(denoise = it)) }
                        Toggle("响度归一", state.loudnorm) { commit(state.copy(loudnorm = it)) }
                    }

                    // 空间声场 + 试听
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("空间声场", style = T15)
                            Text(spatialSummary(state.spatial), style = T11)
                        }
                        EditBtn(if (state.spatial == null) "设置 3D" else "调整") { showSpatial = true }
                        Spacer(Modifier.width(8.dp))
                        EditBtn(when (playState) { 1 -> "渲染中…"; 2 -> "停止"; else -> "试听" },
                            enabled = playState != 1) { doPreview() }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // 底部：格式 + 导出
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (err.isNotEmpty()) Text(err, style = T11.copy(color = Bad))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("导出", style = T11)
                        listOf("M4A", "MP3", "FLAC", "WAV").forEachIndexed { i, n ->
                            Toggle(n, fmt == i) { fmt = i }
                        }
                        val outDur = state.segments.sumOf { it.second - it.first } / state.tempo
                        Text("约 ${fmtTime(outDur)}", style = T11, modifier = Modifier.padding(start = 6.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
                            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Violet, Cyan)))
                            .clickable { doExport() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("导出", style = T15.copy(color = OnAccent, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        if (showSpatial) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                SpatialEditor(
                    initial = state.spatial,
                    previewPath = path,
                    onApply = { sp -> commit(state.copy(spatial = sp)); showSpatial = false },
                    onClose = { showSpatial = false }
                )
            }
        }
    }
}

private fun spatialSummary(sp: SpatialSpec?): String {
    if (sp == null) return "关"
    val n = sp.taps.count { it.enabled }
    val rot = when {
        sp.rotationDegPerSec > 0 -> " · 顺时针"
        sp.rotationDegPerSec < 0 -> " · 逆时针"
        else -> ""
    }
    return "$n 条声轨$rot"
}

private fun fmtTime(sec: Double): String {
    val s = max(0.0, sec)
    val m = (s / 60).toInt()
    val r = s - m * 60
    return if (m > 0) "%d:%04.1f".format(m, r) else "%.1fs".format(r)
}

@Composable
private fun Waveform(
    peaks: FloatArray?,
    duration: Double,
    segments: List<Pair<Double, Double>>,
    selA: Double, selB: Double,
    modifier: Modifier = Modifier,
    onSelStart: (Double) -> Unit,
    onSelMove: (Double) -> Unit,
    onSelEnd: () -> Unit
) {
    val colors = LocalXingColors.current
    Canvas(
        modifier.clip(RoundedCornerShape(14.dp)).background(Surface)
            .pointerInput(duration) {
                detectDragGestures(
                    onDragStart = { p ->
                        val t = ((p.x / size.width.toFloat()).coerceIn(0f, 1f) * duration).toDouble()
                        onSelStart(t)
                    },
                    onDrag = { change, _ ->
                        val t = ((change.position.x / size.width.toFloat()).coerceIn(0f, 1f) * duration).toDouble()
                        change.consume(); onSelMove(t)
                    },
                    onDragEnd = { onSelEnd() },
                    onDragCancel = { onSelEnd() }
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val cy = h / 2f

        val pk = peaks
        if (pk != null && pk.isNotEmpty()) {
            val n = pk.size
            var x = 0f
            while (x < w) {
                val i = min((x / w * n).toInt(), n - 1)
                val a = pk[i] * (h * 0.42f)
                drawLine(
                    color = colors.accent.copy(alpha = 0.85f),
                    start = Offset(x, cy - a), end = Offset(x, cy + a),
                    strokeWidth = 2f
                )
                x += 2f
            }
        } else {
            drawLine(colors.accent.copy(alpha = 0.25f), Offset(0f, cy), Offset(w, cy), strokeWidth = 2f)
        }

        // 被删掉的区域（不在保留片段里的）压暗
        if (duration > 0 && segments.isNotEmpty()) {
            val segs = segments.sortedBy { it.first }
            var cur = 0.0
            val gaps = ArrayList<Pair<Double, Double>>()
            for ((a, b) in segs) {
                if (a > cur + 0.001) gaps.add(cur to a)
                cur = max(cur, b)
            }
            if (cur < duration - 0.001) gaps.add(cur to duration)
            for ((a, b) in gaps) {
                val x1 = (a / duration * w).toFloat()
                val x2 = (b / duration * w).toFloat()
                drawRect(colors.scrim, Offset(x1, 0f), androidx.compose.ui.geometry.Size(x2 - x1, h))
            }
        }

        // 选区
        if (duration > 0 && abs(selB - selA) > 0.01) {
            val a = min(selA, selB)
            val b = max(selA, selB)
            val x1 = (a / duration * w).toFloat()
            val x2 = (b / duration * w).toFloat()
            drawRect(colors.accent.copy(alpha = 0.12f), Offset(x1, 0f), androidx.compose.ui.geometry.Size(x2 - x1, h))
            drawLine(colors.accent, Offset(x1, 0f), Offset(x1, h), strokeWidth = 2f)
            drawLine(colors.accent, Offset(x2, 0f), Offset(x2, h), strokeWidth = 2f)
        }
    }
}

@Composable
private fun EditBtn(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        style = T13.copy(color = if (enabled) TextHi else TextLow),
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .background(Surface2)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp)
    )
}

@Composable
private fun Toggle(label: String, on: Boolean, onClick: (Boolean) -> Unit) {
    Text(
        label,
        style = if (on) T13.copy(color = Color.White) else T13,
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (on) Violet.copy(alpha = 0.38f) else Surface2)
            .border(1.dp, if (on) Violet else Line, RoundedCornerShape(10.dp))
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
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = T13, modifier = Modifier.width(44.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            valueRange = range,
            modifier = Modifier.weight(1f).height(34.dp),
            colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Violet, inactiveTrackColor = Line)
        )
        Text(text, style = T13.copy(color = TextMid), modifier = Modifier.width(78.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}
