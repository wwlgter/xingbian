package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.min

private val LEVELS = listOf("关", "轻微", "加宽", "很宽")
private val HINTS = listOf(
    "不处理，保持原样",
    "轻微张开，耳机上更自然",
    "左右明显拉开，外放也听得出",
    "最宽，敲击、翻书这类素材最明显"
)

/**
 * 空间声场调节。
 *
 * 画一个俯视的人头，声音用左右两个光点表示 —— 两点之间的距离就是「宽」。
 * 手指往外拖 = 张开，往里拖 = 收拢。不需要任何文字解释，图形自己会说话。
 *
 * 上下方向代表「深」，现在引擎还没做，所以这里只让水平方向可拖，
 * 免得画了能拖却没效果，让人以为坏了。
 */
@Composable
fun SpatialSheet(
    current: Int,
    onPick: (Int) -> Unit,
    onClose: () -> Unit
) {
    var level by remember { mutableFloatStateOf(current.toFloat().coerceIn(0f, 3f)) }

    Column(
        Modifier.fillMaxHeight(0.78f).fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(Surface)
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 11.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Line))
        }
        Row(
            Modifier.fillMaxWidth().padding(22.dp, 16.dp, 22.dp, 0.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Text("空间感", style = T20.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
            Text(LEVELS[level.toInt().coerceIn(0, 3)], style = T15.copy(color = Violet, fontWeight = FontWeight.SemiBold))
        }

        // 人头 + 声源
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            HeadCanvas(level) { l ->
                val r = l.coerceIn(0f, 3f)
                val rounded = r.toInt()
                if (rounded != level.toInt()) level = r
                onPick(rounded)
                level = r
            }
        }

        Text(HINTS[level.toInt().coerceIn(0, 3)], style = T13,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp).wrapContentPadding())

        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp).height(52.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
                .clickable { onPick(level.toInt().coerceIn(0, 3)); onClose() },
            contentAlignment = Alignment.Center
        ) {
            Text("就这个", style = T15.copy(color = Color(0xFF08060F), fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(14.dp))
    }
}

private fun Modifier.wrapContentPadding(): Modifier = this

@Composable
private fun HeadCanvas(level: Float, onChange: (Float) -> Unit) {
    val density = LocalDensity.current
    var canvasW by remember { mutableFloatStateOf(0f) }
    val sizeDp = 300.dp

    // 用像素算，避免 dp 换算误差让拖动手感漂
    val maxOffsetPx = remember(canvasW, density) { with(density) { (sizeDp / 2).toPx() } * 0.54f }

    Canvas(
        Modifier.size(sizeDp)
            .pointerInput(canvasW, maxOffsetPx) {
                detectDragGestures(
                    onDragStart = { off ->
                        val half = canvasW / 2f
                        val d = abs(off.x - half)
                        if (maxOffsetPx > 0) onChange(min(3f, d / maxOffsetPx * 3f))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val half = canvasW / 2f
                        val d = abs(change.position.x - half)
                        if (maxOffsetPx > 0) onChange(min(3f, d / maxOffsetPx * 3f))
                    }
                )
            }
    ) {
        canvasW = size.width
        val cx = size.width / 2f
        val cy = size.height / 2f
        val R = min(size.width, size.height) * 0.34f

        // 一圈很淡的空间暗示
        for (i in 1..3) {
            drawCircle(
                color = Violet.copy(alpha = 0.05f + 0.03f * (4 - i)),
                radius = R * (1.15f + i * 0.26f),
                center = Offset(cx, cy)
            )
        }

        // 头
        drawCircle(color = Surface2, radius = R, center = Offset(cx, cy))
        drawCircle(
            color = Line, radius = R, center = Offset(cx, cy),
            style = Stroke(width = size.width * 0.006f)
        )

        // 两只耳朵
        val earW = R * 0.20f
        val earH = R * 0.42f
        drawRoundRect(
            color = Line, topLeft = Offset(cx - R - earW * 0.35f, cy - earH / 2),
            size = androidx.compose.ui.geometry.Size(earW, earH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(earW / 2)
        )
        drawRoundRect(
            color = Line, topLeft = Offset(cx + R - earW * 0.65f, cy - earH / 2),
            size = androidx.compose.ui.geometry.Size(earW, earH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(earW / 2)
        )

        // 朝向标记：鼻尖朝上，让人知道这是俯视视角
        drawCircle(color = Violet.copy(alpha = 0.5f), radius = R * 0.045f, center = Offset(cx, cy - R * 0.86f))

        // 两个声源点，距离 = 宽度
        val off = maxOffsetPx.coerceAtMost(R * 0.92f) * (level / 3f)
        val dotR = R * 0.105f
        listOf(-off to Violet, off to Cyan).forEach { (dx, c) ->
            val p = Offset(cx + dx, cy)
            // 光晕
            drawCircle(color = c.copy(alpha = 0.16f), radius = dotR * 2.6f, center = p)
            drawCircle(color = c.copy(alpha = 0.35f), radius = dotR * 1.7f, center = p)
            drawCircle(color = c, radius = dotR, center = p)
        }

        // 两点之间的连线，直观表示「张开的距离」
        if (off > 0.5f) {
            drawLine(
                color = Color.White.copy(alpha = 0.18f),
                start = Offset(cx - off, cy), end = Offset(cx + off, cy),
                strokeWidth = size.width * 0.004f
            )
        }
    }
}
