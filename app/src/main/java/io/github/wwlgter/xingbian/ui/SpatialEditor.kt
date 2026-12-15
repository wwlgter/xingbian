package io.github.wwlgter.xingbian.ui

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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.engine.SpatialSpec
import kotlin.math.abs
import kotlin.math.roundToInt

private fun defaultSpatial(): SpatialSpec {
    val s = SpatialSpec()
    s.binaural = true
    s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0))
    return s
}

private fun quickSpatial(kind: Int): SpatialSpec {
    val s = SpatialSpec()
    s.binaural = true
    when (kind) {
        0 -> s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0))
        1 -> { // 顺时针绕圈
            s.rotationDegPerSec = 60.0
            for (i in 0 until 4) s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, i * 40, i * 90.0, 0.0, -3.0))
        }
        2 -> { // 逆时针绕圈
            s.rotationDegPerSec = -60.0
            for (i in 0 until 4) s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, i * 40, i * 90.0, 0.0, -3.0))
        }
        else -> { // 前后包围
            s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0.0, 0.0, 0.0))
            s.taps.add(SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 90, 180.0, 0.0, -6.0))
        }
    }
    return s
}

/**
 * 空间声场编辑器：半透明的人头麦（KU 100 那种假人头）＋ 多个可拖的声源点。
 * 横拖改方位，竖拖改仰角；下方可以设延迟、音量、声道来源，还能让整个声场转起来。
 */
@Composable
fun SpatialEditor(
    initial: SpatialSpec?,
    previewPath: String?,
    onApply: (SpatialSpec?) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val hrtfDir = remember { Hrtf.dir(ctx) }
    var spec by remember { mutableStateOf(initial?.copy() ?: defaultSpatial()) }
    var sel by remember { mutableIntStateOf(0) }
    var playState by remember { mutableIntStateOf(0) } // 0 空闲 1 渲染 2 播放
    var err by remember { mutableStateOf("") }

    DisposableEffect(Unit) { onDispose { Preview.stop(); Realtime.release() } }

    // 实时播放时，改参数立刻生效
    LaunchedEffect(spec) {
        if (playState == 3) Realtime.update(spec)
    }

    fun update(block: (SpatialSpec) -> Unit) {
        val c = spec.copy()
        block(c)
        spec = c
        if (sel >= c.taps.size) sel = maxOf(0, c.taps.size - 1)
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 14.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("空间声场", style = T20.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
            Text(
                "完成",
                style = T15.copy(color = Cyan),
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onApply(spec) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            // 快捷布局
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("试试", style = T11)
                listOf("单点", "顺时针", "逆时针", "前后").forEachIndexed { i, n ->
                    SmallChip(n, false) {
                        spec = quickSpatial(i)
                        sel = 0
                    }
                }
            }

            DummyHead(
                spec = spec, sel = sel,
                modifier = Modifier.fillMaxWidth().height(270.dp),
                onSelect = { sel = it },
                onMove = { i, dAz, dEl ->
                    update { c ->
                        if (i in c.taps.indices) {
                            val t = c.taps[i]
                            t.azimuth = ((t.azimuth + dAz) % 360.0 + 360.0) % 360.0
                            t.elevation = (t.elevation + dEl).coerceIn(-90.0, 90.0)
                        }
                    }
                }
            )

            Text(
                "拖光点左右 = 方位　上下 = 高低",
                style = T11, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            // 声轨列表 + 添加
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                spec.taps.forEachIndexed { i, t ->
                    val col = tapColors[i % tapColors.size]
                    val on = i == sel
                    Text(
                        "声轨 ${i + 1}",
                        style = if (on) T13.copy(color = Color.White) else T13,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) col.copy(alpha = 0.35f) else Surface2)
                            .border(1.dp, if (on) col else Line, RoundedCornerShape(10.dp))
                            .clickable { sel = i }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
                Text(
                    "加一条",
                    style = T13.copy(color = Violet),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Surface2)
                        .clickable {
                            update { c ->
                                val base = c.taps.getOrNull(sel) ?: SpatialSpec.Tap()
                                c.taps.add(
                                    SpatialSpec.Tap(
                                        base.channel, 0,
                                        (base.azimuth + 90.0) % 360.0, base.elevation, base.gainDb
                                    )
                                )
                            }
                            sel = spec.taps.size - 1
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            val tap = spec.taps.getOrNull(sel)
            if (tap != null) {
                // 声道来源
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("取自", style = T11)
                    listOf(
                        SpatialSpec.Channel.BOTH to "双声道",
                        SpatialSpec.Channel.LEFT to "左声道",
                        SpatialSpec.Channel.RIGHT to "右声道"
                    ).forEach { (ch, name) ->
                        SmallChip(name, tap.channel == ch) {
                            update { c -> c.taps[sel].channel = ch }
                        }
                    }
                }

                SliderRow("方位角", tap.azimuth.toFloat(), 0f..360f, "${tap.azimuth.roundToInt() % 360}°") { v ->
                    update { c -> c.taps[sel].azimuth = v.toDouble() }
                }
                SliderRow("仰角", tap.elevation.toFloat(), -90f..90f, "${tap.elevation.roundToInt()}°") { v ->
                    update { c -> c.taps[sel].elevation = v.toDouble() }
                }
                SliderRow("延迟", tap.delayMs.toFloat(), 0f..2000f, "${tap.delayMs} ms") { v ->
                    update { c -> c.taps[sel].delayMs = v.roundToInt() }
                }
                SliderRow("音量", tap.gainDb.toFloat(), -24f..6f, "${"%.1f".format(tap.gainDb)} dB") { v ->
                    update { c -> c.taps[sel].gainDb = (Math.round(v * 10) / 10.0) }
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlineBtn("复制这条") {
                        update { c ->
                            val base = c.taps[sel]
                            c.taps.add(SpatialSpec.Tap(base.channel, base.delayMs, (base.azimuth + 30.0) % 360.0, base.elevation, base.gainDb))
                        }
                        sel = spec.taps.size - 1
                    }
                    OutlineBtn(if (spec.taps.size > 1) "删除这条" else "重置") {
                        update { c -> if (c.taps.size > 1) c.taps.removeAt(sel) else { c.taps.clear(); c.taps.add(SpatialSpec.Tap()) } }
                        if (sel >= spec.taps.size) sel = maxOf(0, spec.taps.size - 1)
                    }
                }
            }

            // 旋转
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("环绕旋转", style = T15, modifier = Modifier.weight(1f))
                SmallChip("关", spec.rotationDegPerSec == 0.0) { update { c -> c.rotationDegPerSec = 0.0 } }
                SmallChip("顺时针", spec.rotationDegPerSec > 0) {
                    update { c -> c.rotationDegPerSec = kotlin.math.abs(c.rotationDegPerSec).let { if (it < 1.0) 60.0 else it } }
                }
                SmallChip("逆时针", spec.rotationDegPerSec < 0) {
                    update { c -> c.rotationDegPerSec = -kotlin.math.abs(c.rotationDegPerSec).let { if (it < 1.0) 60.0 else it } }
                }
            }
            if (spec.rotationDegPerSec != 0.0) {
                SliderRow(
                    "速度", kotlin.math.abs(spec.rotationDegPerSec).toFloat(), 10f..180f,
                    "${kotlin.math.abs(spec.rotationDegPerSec).roundToInt()}°/秒"
                ) { v ->
                    val sign = if (spec.rotationDegPerSec < 0) -1.0 else 1.0
                    update { c -> c.rotationDegPerSec = sign * v.toDouble() }
                }
            }

            Spacer(Modifier.height(12.dp))
        }

        // 底部
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            if (err.isNotEmpty()) Text(err, style = T11.copy(color = Bad))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp)).background(Surface2)
                        .clickable(enabled = previewPath != null && playState != 1) {
                            val path = previewPath ?: return@clickable
                            if (playState == 2) { Preview.stop(); playState = 0; return@clickable }
                            if (playState == 3) { Realtime.stop(); playState = 0; return@clickable }
                            playState = 1; err = ""
                            Thread {
                                // 先用 C++ 实时引擎，听不到就退回「渲染 20 秒再播」
                                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                                val live = Realtime.start(ctx, path, spec)
                                if (live) {
                                    handler.post { playState = 3 }
                                } else {
                                    val f = Preview.renderSpatial(ctx, path, spec, hrtfDir)
                                    handler.post {
                                        if (f == null) {
                                            playState = 0; err = "试听失败"
                                        } else {
                                            val ok = Preview.play(f) { playState = 0 }
                                            if (ok) playState = 2 else { playState = 0; err = "播放失败" }
                                        }
                                    }
                                }
                            }.start()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        when {
                            previewPath == null -> "先选文件才能试听"
                            playState == 1 -> "正在准备…"
                            playState == 2 -> "停止试听"
                            playState == 3 -> "停止实时试听"
                            else -> "实时试听"
                        },
                        style = T15.copy(color = if (previewPath == null) TextLow else TextHi)
                    )
                }
                Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp))
                        .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
                        .clickable { onApply(spec) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("应用这个声场", style = T15.copy(color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
                }
            }
        }
    }
}

@Composable
private fun SmallChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = if (on) T13.copy(color = Color.White) else T13,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) Violet.copy(alpha = 0.38f) else Surface2)
            .border(1.dp, if (on) Violet else Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    )
}

@Composable
private fun OutlineBtn(label: String, onClick: () -> Unit) {
    Text(
        label, style = T13,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

@Composable
private fun SliderRow(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, text: String,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = T13, modifier = Modifier.width(52.dp))
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onChange,
                valueRange = range,
                modifier = Modifier.weight(1f).height(34.dp),
                colors = SliderDefaults.colors(
                    thumbColor = Cyan, activeTrackColor = Violet, inactiveTrackColor = Line
                )
            )
            Text(text, style = T13.copy(color = TextMid), modifier = Modifier.width(76.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

/** 半透明人头麦：椭圆头 + 两只耳朵 + 脖子 + 底座；声源点用带光晕的圆点表示。 */
@Composable
private fun DummyHead(
    spec: SpatialSpec,
    sel: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
    onMove: (Int, Float, Float) -> Unit
) {
    val colors = LocalXingColors.current
    val tapColors = listOf(colors.accent, colors.textMid, colors.textLow, colors.ok, colors.textHi, colors.line)
    Canvas(modifier.pointerInput(spec, sel) {
        var active = -1
        detectDragGestures(
            onDragStart = { pos ->
                active = nearestTap(spec, sel, pos.x, pos.y, size.width.toFloat(), size.height.toFloat())
                if (active >= 0) onSelect(active)
            },
            onDragEnd = { active = -1 },
            onDragCancel = { active = -1 },
            onDrag = { change, drag ->
                change.consume()
                if (active >= 0) onMove(active, drag.x * 0.65f, -drag.y * 0.45f)
            }
        )
    }) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.50f
        val rx = w * 0.39f
        val ry = h * 0.125f

        // 背景柔光
        drawCircle(
            brush = Brush.radialGradient(
                listOf(colors.accent.copy(alpha = 0.20f), Color.Transparent),
                center = Offset(cx, cy), radius = h * 0.55f
            ),
            radius = h * 0.55f, center = Offset(cx, cy)
        )

        // 声场轨道（虚线椭圆）
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 7.dp.toPx()), 0f)
        drawOval(
            color = colors.textMid.copy(alpha = 0.28f),
            topLeft = Offset(cx - rx, cy - ry),
            size = Size(rx * 2, ry * 2),
            style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash)
        )

        // ---- 人头麦主体 ----
        val headW = h * 0.30f
        val headH = h * 0.44f
        val headTop = h * 0.17f
        val face = colors.accent

        // 底座 + 脖子
        drawRoundRect(
            color = colors.textMid.copy(alpha = 0.15f),
            topLeft = Offset(cx - headW * 1.05f, h * 0.88f),
            size = Size(headW * 2.1f, h * 0.075f),
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
        )
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(colors.textMid.copy(alpha = 0.35f), colors.textLow.copy(alpha = 0.1f))),
            topLeft = Offset(cx - headW * 0.26f, headTop + headH * 0.86f),
            size = Size(headW * 0.52f, h * 0.16f),
            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        )

        // 耳朵
        val earW = headW * 0.16f
        val earH = headH * 0.26f
        val earY = headTop + headH * 0.42f
        drawOval(
            brush = Brush.verticalGradient(listOf(colors.textMid.copy(alpha = 0.45f), colors.textMid.copy(alpha = 0.2f))),
            topLeft = Offset(cx - headW * 0.5f - earW * 0.55f, earY),
            size = Size(earW, earH)
        )
        drawOval(
            brush = Brush.verticalGradient(listOf(colors.textMid.copy(alpha = 0.45f), colors.textMid.copy(alpha = 0.2f))),
            topLeft = Offset(cx + headW * 0.5f - earW * 0.45f, earY),
            size = Size(earW, earH)
        )

        // 半透明的头（alpha 0.28）
        val headGrad = Brush.verticalGradient(
            listOf(colors.textMid.copy(alpha = 0.35f), colors.textMid.copy(alpha = 0.2f), colors.textLow.copy(alpha = 0.12f)),
            startY = headTop, endY = headTop + headH
        )
        drawOval(brush = headGrad, topLeft = Offset(cx - headW / 2, headTop), size = Size(headW, headH))
        drawOval(
            color = colors.textHi.copy(alpha = 0.6f),
            topLeft = Offset(cx - headW / 2, headTop), size = Size(headW, headH),
            style = Stroke(width = 1.2.dp.toPx())
        )
        // 高光弧
        drawArc(
            color = Color.White.copy(alpha = 0.18f),
            startAngle = 200f, sweepAngle = 70f, useCenter = false,
            topLeft = Offset(cx - headW * 0.42f, headTop + headH * 0.10f),
            size = Size(headW * 0.84f, headH * 0.80f),
            style = Stroke(width = 3.dp.toPx())
        )

        // 声源点
        spec.taps.forEachIndexed { i, t ->
            if (!t.enabled) return@forEachIndexed
            val p = dotPosition(t.azimuth, t.elevation, w, h)
            val col = tapColors[i % tapColors.size]
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(col.copy(alpha = 0.45f), Color.Transparent),
                    center = p, radius = 22.dp.toPx()
                ),
                radius = 22.dp.toPx(), center = p
            )
            drawCircle(color = col, radius = 6.5.dp.toPx(), center = p)
            if (i == sel) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.9f), radius = 10.5.dp.toPx(), center = p,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
    }
}

private fun dotPosition(az: Double, el: Double, w: Float, h: Float): Offset {
    val cx = w * 0.5f
    val cy = h * 0.50f
    val rx = w * 0.39f
    val ry = h * 0.125f
    val a = Math.toRadians(az)
    val x = cx + (Math.sin(a) * rx).toFloat()
    val y = cy + (Math.cos(a) * ry).toFloat() - (el / 90.0 * h * 0.20).toFloat()
    return Offset(x, y)
}

private fun nearestTap(spec: SpatialSpec, sel: Int, x: Float, y: Float, w: Float, h: Float): Int {
    var best = -1
    var bestD = Float.MAX_VALUE
    spec.taps.forEachIndexed { i, t ->
        if (!t.enabled) return@forEachIndexed
        val p = dotPosition(t.azimuth, t.elevation, w, h)
        val dx = p.x - x
        val dy = p.y - y
        val d = dx * dx + dy * dy
        if (d < bestD) { bestD = d; best = i }
    }
    if (best >= 0 && bestD <= 90f * 90f) return best
    return best // 没有很靠近的点也选最近的（拖动更顺手）
}
