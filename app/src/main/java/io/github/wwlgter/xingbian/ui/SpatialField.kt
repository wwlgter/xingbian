package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.engine.SpatialSpec
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 3D 声场：Filament 真头模 + 用 3D 投影画出来的场线、球壳、粒子。
 *
 * 前/后两层 Canvas 夹着透明头模：背面的场线在头后面，前面的场线和声源在头前面。
 * 声源位置、旋转、延迟、音量都来自真实的 SpatialSpec，不是纯装饰。
 */
@Composable
fun SpatialField(
    spec: SpatialSpec,
    selected: Int,
    playing: Boolean,
    onSelect: (Int) -> Unit,
    onMove: (Int, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalXingColors.current
    val time = remember { mutableFloatStateOf(0f) }
    val latestSpec by rememberUpdatedState(spec)
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnMove by rememberUpdatedState(onMove)

    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> time.floatValue = (now - start).toFloat() / 1_000_000_000f }
        }
    }

    Box(modifier) {
        FieldLayer(spec, selected, playing, time, colors, front = false, modifier = Modifier.fillMaxSize())
        FilamentHead(Modifier.fillMaxSize())
        FieldLayer(
            spec, selected, playing, time, colors, front = true,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                var active = -1
                detectDragGestures(
                    onDragStart = { pos ->
                        active = nearestTap(latestSpec, pos.x, pos.y, size.width.toFloat(), size.height.toFloat(), 64.dp.toPx())
                        if (active >= 0) latestOnSelect(active)
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        if (active >= 0) {
                            val s = min(size.width.toFloat(), size.height.toFloat()) * 0.37f
                            latestOnMove(active, drag.x / s * 57.2958f, -drag.y / s * 57.2958f)
                        }
                    },
                    onDragEnd = { active = -1 },
                    onDragCancel = { active = -1 }
                )
            }
        )
    }
}

@Composable
private fun FieldLayer(
    spec: SpatialSpec,
    selected: Int,
    playing: Boolean,
    time: State<Float>,
    colors: XingColors,
    front: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val t = time.value
        val pulse = if (playing) 0.86f + 0.14f * sin(t * 4.2f) else 1f

        // ---- 球壳：纬线 + 经线，只画当前层（前/后）----
        val shell = colors.textMid
        val shellAlpha = (if (front) 0.13f else 0.10f) * pulse
        val stroke = Stroke(width = 1.dp.toPx())
        for (y in listOf(-0.48f, 0f, 0.48f)) {
            val path = Path()
            var started = false
            val n = 64
            for (i in 0..n) {
                val a = i.toFloat() / n * 6.2831855f
                val x = cos(a)
                val z = sin(a)
                val visible = if (front) z >= 0f else z < 0f
                if (!visible) { started = false; continue }
                val p = project3(x, y, z, w, h)
                if (!started) { path.moveTo(p.x, p.y); started = true } else path.lineTo(p.x, p.y)
            }
            drawPath(path, color = shell.copy(alpha = shellAlpha), style = stroke)
        }
        for (phi in listOf(0f, 0.7853982f, 1.5707963f, 2.3561945f)) {
            val path = Path()
            var started = false
            val n = 48
            for (i in 0..n) {
                val lat = -1.5707963f + i.toFloat() / n * 3.1415927f
                val x = sin(phi) * cos(lat)
                val y = sin(lat)
                val z = cos(phi) * cos(lat)
                val visible = if (front) z >= 0f else z < 0f
                if (!visible) { started = false; continue }
                val p = project3(x, y, z, w, h)
                if (!started) { path.moveTo(p.x, p.y); started = true } else path.lineTo(p.x, p.y)
            }
            drawPath(path, color = shell.copy(alpha = shellAlpha), style = stroke)
        }

        // ---- 声源场线 + 粒子 ----
        spec.taps.forEachIndexed { index, tap ->
            if (!tap.enabled) return@forEachIndexed
            val sp = spherePoint(tap.azimuth, tap.elevation)
            val isFront = sp[2] >= 0f
            if (isFront != front) return@forEachIndexed
            val src = project3(sp[0], sp[1], sp[2], w, h)
            val earL = project3(-0.42f, 0f, 0.08f, w, h)
            val earR = project3(0.42f, 0f, 0.08f, w, h)
            val on = index == selected
            val depth = ((sp[2] + 1f) / 2f).coerceIn(0f, 1f)
            val alpha = (if (on) 0.65f else 0.22f) * (0.55f + 0.45f * depth) * pulse
            val col = if (on) colors.accent else colors.textMid
            val width = (if (on) 1.7f else 1.1f).dp.toPx()
            drawFieldLine(src, earL, col, alpha, width, t, index, playing, w, h)
            drawFieldLine(src, earR, col, alpha, width, t, index + 3, playing, w, h)

            // 声源光点（前层统一画，后层只画场线；后方的点用低透明度，仍可点选）
            if (front) {
                val radius = (if (on) 7f else 5.5f).dp.toPx() * (0.82f + 0.3f * depth)
                val a = if (on) 1f else (0.4f + 0.45f * depth)
                drawCircle(
                    color = col.copy(alpha = 0.10f * a),
                    radius = radius * 3.2f,
                    center = src
                )
                drawCircle(color = col.copy(alpha = 0.9f * a), radius = radius, center = src)
                if (on) {
                    val r = radius + (5f + 2f * sin(t * 3.2f)).dp.toPx()
                    drawCircle(
                        color = col.copy(alpha = 0.8f),
                        radius = r,
                        center = src,
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                }
            }
        }

        // ---- 旋转：绕头转的场弧 ----
        val rot = spec.rotationDegPerSec
        if (rot != 0.0) {
            val dir = if (rot > 0) 1f else -1f
            val speed = (kotlin.math.abs(rot) / 360.0).toFloat()
            val base = t * speed * 360f * dir
            for (i in 0 until 3) {
                val start = base + i * 120f
                drawArc(
                    color = colors.accent.copy(alpha = if (front) 0.16f * pulse else 0.08f),
                    startAngle = start,
                    sweepAngle = 46f,
                    useCenter = false,
                    topLeft = Offset(w / 2f - min(w, h) * 0.40f, h * 0.52f - min(w, h) * 0.24f),
                    size = androidx.compose.ui.geometry.Size(min(w, h) * 0.80f, min(w, h) * 0.48f),
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
        }
    }
}

private fun spherePoint(azimuth: Double, elevation: Double): FloatArray {
    val az = Math.toRadians(azimuth)
    val el = Math.toRadians(elevation)
    val ce = cos(el).toFloat()
    return floatArrayOf(
        (sin(az) * ce).toFloat(),
        sin(el).toFloat(),
        (cos(az) * ce).toFloat()
    )
}

private fun project3(x: Float, y: Float, z: Float, w: Float, h: Float): Offset {
    val scale = min(w, h) * 0.37f
    val cx = w * 0.5f
    val cy = h * 0.52f
    val persp = 1f / (1f - z * 0.14f)
    return Offset(cx + x * scale * persp, cy - y * scale * persp)
}

private fun nearestTap(spec: SpatialSpec, x: Float, y: Float, w: Float, h: Float, maxDist: Float): Int {
    var best = -1
    var bestD = maxDist * maxDist
    spec.taps.forEachIndexed { i, tap ->
        if (!tap.enabled) return@forEachIndexed
        val sp = spherePoint(tap.azimuth, tap.elevation)
        val p = project3(sp[0], sp[1], sp[2], w, h)
        val dx = p.x - x
        val dy = p.y - y
        val d = dx * dx + dy * dy
        if (d < bestD) { bestD = d; best = i }
    }
    return best
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFieldLine(
    src: Offset,
    ear: Offset,
    color: Color,
    alpha: Float,
    width: Float,
    time: Float,
    seed: Int,
    playing: Boolean,
    w: Float,
    h: Float
) {
    // 场线：从声源弯向耳朵，像磁场线一样绕开头部
    val dx = src.x - ear.x
    val dy = src.y - ear.y
    val ctrl = Offset(
        (src.x + ear.x) / 2f + dy * 0.16f,
        (src.y + ear.y) / 2f - dx * 0.16f
    )
    val path = Path()
    path.moveTo(src.x, src.y)
    path.quadraticBezierTo(ctrl.x, ctrl.y, ear.x, ear.y)
    drawPath(path, color = color.copy(alpha = alpha * 0.22f), style = Stroke(width = width * 4f))
    drawPath(path, color = color.copy(alpha = alpha), style = Stroke(width = width))

    if (playing) {
        val count = 3
        val speed = 0.18f + 0.06f * (seed % 3)
        for (j in 0 until count) {
            val u = ((time * speed + j / count.toFloat() + seed * 0.13f) % 1f + 1f) % 1f
            val p = quad(src, ctrl, ear, u)
            drawCircle(color = color.copy(alpha = alpha * 0.85f), radius = 1.8.dp.toPx(), center = p)
        }
    }
}

private fun quad(a: Offset, b: Offset, c: Offset, t: Float): Offset {
    val u = 1f - t
    return Offset(
        u * u * a.x + 2f * u * t * b.x + t * t * c.x,
        u * u * a.y + 2f * u * t * b.y + t * t * c.y
    )
}
