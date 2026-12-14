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
import androidx.compose.ui.geometry.Size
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
import kotlin.math.roundToInt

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
 * 俯视的人头，声音用左右两个光点表示 —— 两点之间的距离就是「宽」。
 * 手指往外拖 = 张开，往里拖 = 收拢。图形自己会说话，不用看文字。
 *
 * 只开放水平方向：上下代表「深」，引擎目前还没做，画了能拖却没效果会让人以为坏了。
 */
@Composable
fun SpatialSheet(
    current: Int,
    previewPath: String? = null,
    onPick: (Int) -> Unit,
    onClose: () -> Unit
) {
    var level by remember { mutableFloatStateOf(current.toFloat().coerceIn(0f, 3f)) }

    fun commit(v: Float) {
        level = v.coerceIn(0f, 3f)
        onPick(level.roundToInt().coerceIn(0, 3))
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    // 0 空闲 1 渲染中 2 播放中
    var playState by remember { mutableIntStateOf(0) }
    var err by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose { Preview.stop() }
    }

    Column(
        Modifier.fillMaxHeight(0.8f).fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(Surface)
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 11.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Line))
        }
        Row(
            Modifier.fillMaxWidth().padding(24.dp, 16.dp, 24.dp, 0.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Text("空间感", style = T20.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
            Text(
                LEVELS[level.roundToInt().coerceIn(0, 3)],
                style = T15.copy(color = Violet, fontWeight = FontWeight.SemiBold)
            )
        }

        Box(
            Modifier.fillMaxWidth().height(300.dp),
            contentAlignment = Alignment.Center
        ) {
            HeadCanvas(level) { commit(it) }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LEVELS.forEachIndexed { i, name ->
                val on = level.roundToInt() == i
                Box(
                    Modifier.weight(1f).height(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (on) Brush.verticalGradient(
                                listOf(Violet.copy(alpha = 0.80f), Violet.copy(alpha = 0.50f))
                            ) else Brush.verticalGradient(listOf(Surface2, Surface2))
                        )
                        .clickable { commit(i.toFloat()) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        name,
                        style = if (on) T13.copy(color = Color.White, fontWeight = FontWeight.SemiBold) else T13
                    )
                }
            }
        }

        Text(
            HINTS[level.roundToInt().coerceIn(0, 3)],
            style = T13,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 12.dp)
        )

        Spacer(Modifier.weight(1f))

        // 试听：真的渲染前 20 秒出来播，听到的就是成品效果
        val canPreview = !previewPath.isNullOrBlank()
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (canPreview) Surface2 else Surface2.copy(alpha = 0.4f))
                .clickable(enabled = canPreview) {
                    if (playState == 2) { Preview.stop(); playState = 0; return@clickable }
                    err = ""
                    playState = 1
                    Thread {
                        val f = Preview.render(ctx, previewPath!!, level.roundToInt())
                        if (f == null) {
                            err = "试听渲染失败"
                            playState = 0
                        } else {
                            val ok = Preview.play(f) { playState = 0 }
                            if (ok) playState = 2 else { err = "播放失败"; playState = 0 }
                        }
                    }.start()
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                when {
                    !canPreview -> "先选一个文件才能试听"
                    playState == 1 -> "正在渲染前 20 秒…"
                    playState == 2 -> "■ 停止试听"
                    else -> "▶  试听这个空间感"
                },
                style = T15.copy(color = if (canPreview) Violet else TextLow)
            )
        }
        if (err.isNotBlank()) {
            Text(err, style = T11.copy(color = Bad),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp))
        }

        Box(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(52.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
                .clickable { onPick(level.roundToInt().coerceIn(0, 3)); onClose() },
            contentAlignment = Alignment.Center
        ) {
            Text("就这个", style = T15.copy(color = Color(0xFF08060F), fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HeadCanvas(level: Float, onChange: (Float) -> Unit) {
    val density = LocalDensity.current
    var w by remember { mutableFloatStateOf(1f) }
    val canvasDp = 300.dp
    val maxOffsetPx = with(density) { (canvasDp / 2).toPx() } * 0.46f

    Canvas(
        Modifier.size(canvasDp)
            .pointerInput(maxOffsetPx) {
                detectDragGestures(
                    onDragStart = { off ->
                        val d = abs(off.x - w / 2f)
                        onChange(min(3f, d / maxOffsetPx * 3f))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val d = abs(change.position.x - w / 2f)
                        onChange(min(3f, d / maxOffsetPx * 3f))
                    }
                )
            }
    ) {
        w = size.width
        val cx = size.width / 2f
        val cy = size.height / 2f
        val R = min(size.width, size.height) * 0.27f

        // 声场光晕
        for (i in 1..3) {
            drawCircle(
                color = Violet.copy(alpha = 0.030f + 0.022f * (4 - i)),
                radius = R * (1.25f + i * 0.32f),
                center = Offset(cx, cy)
            )
        }

        // 耳朵：先画，被头部压住一部分，看起来是长在侧面
        val earW = R * 0.30f
        val earH = R * 0.44f
        for (side in listOf(-1, 1)) {
            val tl = Offset(cx + side * R * 0.98f - earW / 2, cy - earH / 2)
            drawOval(color = Surface2, topLeft = tl, size = Size(earW, earH))
            drawOval(
                color = Line, topLeft = tl, size = Size(earW, earH),
                style = Stroke(width = size.width * 0.005f)
            )
        }

        // 头
        drawCircle(color = Surface2, radius = R, center = Offset(cx, cy))
        drawCircle(
            color = Line, radius = R, center = Offset(cx, cy),
            style = Stroke(width = size.width * 0.006f)
        )
        // 鼻尖朝上
        drawCircle(
            color = Violet.copy(alpha = 0.38f),
            radius = R * 0.05f, center = Offset(cx, cy - R * 0.80f)
        )

        val off = maxOffsetPx.coerceAtMost(R * 0.86f) * (level / 3f)
        if (off > 0.5f) {
            drawLine(
                color = Color.White.copy(alpha = 0.15f),
                start = Offset(cx - off, cy), end = Offset(cx + off, cy),
                strokeWidth = size.width * 0.005f
            )
        }
        val dotR = R * 0.115f
        for ((dx, c) in listOf(-off to Violet, off to Cyan)) {
            val p = Offset(cx + dx, cy)
            drawCircle(color = c.copy(alpha = 0.11f), radius = dotR * 3.0f, center = p)
            drawCircle(color = c.copy(alpha = 0.26f), radius = dotR * 1.9f, center = p)
            drawCircle(color = c, radius = dotR, center = p)
        }
    }
}
