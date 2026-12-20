package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * 轻量波形走带条：显示整段波形、播放头、A-B 试听段；点按/拖动都能定位。
 * 0.9.2 给 3D 和普通编辑器共用；0.10.0 再做多分辨率/多轨时间轴大改。
 */
@Composable
internal fun WaveformBar(
    peaks: FloatArray?,
    duration: Double,
    position: Double,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
    rangeA: Double? = null,
    rangeB: Double? = null
) {
    val colors = LocalXingColors.current
    val dur = duration.coerceAtLeast(0.001)
    val pos = position.coerceIn(0.0, dur)
    val seek by rememberUpdatedState(onSeek)
    val surface = colors.surface2
    val accent = colors.accent
    val textMid = colors.textMid
    val line = colors.line

    Canvas(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(surface)
            .pointerInput(dur) {
                detectTapGestures { off ->
                    if (size.width > 0) {
                        seek((off.x / size.width.toFloat() * dur.toFloat()).toDouble().coerceIn(0.0, dur))
                    }
                }
            }
            .pointerInput(dur) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        if (size.width > 0) {
                            seek((off.x / size.width.toFloat() * dur.toFloat()).toDouble().coerceIn(0.0, dur))
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        if (size.width > 0) {
                            seek((change.position.x / size.width.toFloat() * dur.toFloat()).toDouble().coerceIn(0.0, dur))
                        }
                    }
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val mid = h * 0.5f
        val waveform = peaks
        if (waveform == null || waveform.isEmpty()) {
            drawLine(line, Offset(0f, mid), Offset(w, mid), strokeWidth = 1.dp.toPx())
        } else {
            val n = waveform.size
            val nF = n.toFloat()
            val bw = w / nF
            val pFrac = (pos / dur).toFloat()
            for (i in 0 until n) {
                val v = waveform[i].coerceIn(0f, 1f)
                val bh = (v * h * 0.42f).coerceAtLeast(0.5f)
                val played = (i + 0.5f) / nF <= pFrac
                drawRoundRect(
                    color = if (played) accent.copy(alpha = 0.9f) else textMid.copy(alpha = 0.55f),
                    topLeft = Offset(i.toFloat() * bw + bw * 0.12f, mid - bh),
                    size = Size((bw * 0.76f).coerceAtLeast(1f), bh * 2f),
                    cornerRadius = CornerRadius(1f, 1f)
                )
            }
        }
        val a = rangeA
        val b = rangeB
        if (a != null && b != null && b > a) {
            val x0 = (a.coerceIn(0.0, dur) / dur * w.toDouble()).toFloat()
            val x1 = (b.coerceIn(0.0, dur) / dur * w.toDouble()).toFloat()
            drawRect(accent.copy(alpha = 0.14f), topLeft = Offset(x0, 0f), size = Size((x1 - x0).coerceAtLeast(0f), h))
            drawLine(accent, Offset(x0, 0f), Offset(x0, h), strokeWidth = 1.5.dp.toPx())
            drawLine(accent, Offset(x1, 0f), Offset(x1, h), strokeWidth = 1.5.dp.toPx())
        }
        val px = (pos / dur * w.toDouble()).toFloat()
        drawLine(accent, Offset(px, 0f), Offset(px, h), strokeWidth = 2.dp.toPx())
    }
}
