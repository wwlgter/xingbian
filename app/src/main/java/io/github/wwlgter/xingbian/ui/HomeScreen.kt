package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.model.Item

@Composable
fun HomeScreen(
    picked: List<Item>,
    preset: Presets.Preset,
    spatial: SpatialSpec?,
    busy: Boolean,
    onPick: () -> Unit,
    onRemove: (Item) -> Unit,
    onOpenPreset: () -> Unit,
    onOpenSpatial: () -> Unit,
    onStart: () -> Unit
) {
    val total = picked.sumOf { it.size }
    val empty = picked.isEmpty()
    val idle = empty || busy

    Column(Modifier.fillMaxSize().background(Bg)) {

        // ── 顶栏：标题小、状态大，一眼知道现在什么情况
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp)) {
            Text("形变", style = TextStyle18.copy(letterSpacing = 3.sp, color = TextLow))
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    busy -> "正在转换…"
                    empty -> "选一个文件开始"
                    else -> "${picked.size} 个文件 · ${size(total)}"
                },
                style = TextStyle26
            )
            Spacer(Modifier.height(14.dp))
            // 一条渐变的细线当分隔，比留白更有存在感
            Box(
                Modifier.fillMaxWidth().height(1.dp)
                    .background(Brush.horizontalGradient(listOf(Violet, Cyan, Color.Transparent)))
            )
        }

        // ── 中间：空状态是选文件大卡片，有文件时是列表。都吃掉剩余高度
        if (empty) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
                Column(
                    Modifier.fillMaxSize()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(Surface, Surface2)))
                        .border(1.dp, Line, RoundedCornerShape(24.dp))
                        .clickable(enabled = !busy) { onPick() },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // 渐变圆环 + 加号，比一个字符「＋」更有分量
                    Box(
                        Modifier.size(76.dp).clip(RoundedCornerShape(38.dp))
                            .background(Brush.linearGradient(listOf(Violet.copy(alpha = 0.22f), Cyan.copy(alpha = 0.16f))))
                            .border(1.5.dp, Brush.linearGradient(listOf(Violet, Cyan)), RoundedCornerShape(38.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("＋", fontSize = 34.sp, color = Violet, fontWeight = FontWeight.Light)
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("选文件", style = TextStyle20)
                    Spacer(Modifier.height(6.dp))
                    Text("视频 · 音频 · 图片，可多选", style = T13)
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(vertical = 10.dp)
            ) {
                items(picked, key = { it.path() }) { it ->
                    PickedRow(it, busy, onRemove)
                }
                if (picked.any { (it.meta?.duration ?: 0.0) > 0.0 }) {
                    item {
                        val dur = picked.sumOf { it.meta?.duration ?: 0.0 }
                        Row(
                            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
                        ) {
                            Text("总时长 ${fmtDuration(dur)}", style = T11)
                            Spacer(Modifier.weight(1f))
                            Text("预计输出 约 ${size(estimateBytes(picked, preset))}", style = T11)
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Line, RoundedCornerShape(12.dp))
                            .clickable(enabled = !busy) { onPick() }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("＋ 再加几个", style = T13.copy(color = Violet))
                    }
                }
                item { WhatWillHappen(preset, spatial) }
            }
        }

        // ── 底部：输出 + 空间感 + 主按钮，贴着底边走
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface)
                    .clickable(enabled = !busy) { onOpenPreset() }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.width(40.dp)) { Text("输出", style = T11) }
                Text(preset.name, style = T15, modifier = Modifier.weight(1f))
                val est = estimateBytes(picked, preset)
                if (est > 0) Text("约 ${size(est)}", style = T11.copy(color = Cyan))
                Text(" ›", style = T15, color = TextLow)
            }

            Spacer(Modifier.height(9.dp))

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface)
                    .clickable(enabled = !busy) { onOpenSpatial() }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.width(40.dp)) { Text("空间", style = T11) }
                SpatialDots(spatial)
                Spacer(Modifier.width(11.dp))
                Text(if (spatial == null) "关" else "3D 声场", style = T15, modifier = Modifier.weight(1f))
                Text(spatialHint(spatial), style = T11, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp))
                Text(" ›", style = T15, color = TextLow)
            }

            Spacer(Modifier.height(12.dp))

            val brush: Brush = if (idle) Brush.horizontalGradient(listOf(Surface2, Surface2))
                               else Brush.horizontalGradient(listOf(Violet, Cyan))
            Box(
                Modifier.fillMaxWidth().height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(brush)
                    .clickable(enabled = !idle) { onStart() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        busy -> "转换中…"
                        empty -> "选文件后开始"
                        else -> "开始转换"
                    },
                    style = TextStyle16.copy(
                        color = if (idle) TextLow else Color(0xFF08060F),
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun spatialHint(spatial: SpatialSpec?): String {
    if (spatial == null) return "保持原样"
    val n = spatial.taps.count { it.enabled }
    val rot = when {
        spatial.rotationDegPerSec > 0 -> " · 顺时针"
        spatial.rotationDegPerSec < 0 -> " · 逆时针"
        else -> ""
    }
    return "${n} 条声轨$rot"
}

@Composable
private fun SpatialDots(spatial: SpatialSpec?) {
    val cols = listOf(Violet, Cyan, Ok, Color(0xFFFFC46B))
    val dots = if (spatial == null) listOf(Violet.copy(alpha = 0.35f))
    else spatial.taps.filter { it.enabled }.take(4).mapIndexed { i, _ -> cols[i % cols.size] }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        dots.forEach { Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(it)) }
        if (dots.isEmpty()) Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(Line))
    }
}

@Composable
private fun PickedRow(it: Item, busy: Boolean, onRemove: (Item) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface)
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileThumb(path = it.path(), ext = it.ext(), size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(it.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KindDot(it.ext())
                Spacer(Modifier.width(6.dp))
                Text("${size(it.size)} · ${it.ext().uppercase()}", style = T11)
            }
        }
        Text(
            "✕", style = T13.copy(color = TextLow),
            modifier = Modifier.clickable(enabled = !busy) { onRemove(it) }.padding(10.dp)
        )
    }
}

// 本页专用字号，避免和全局 T 系列混用导致层级混乱
private val TextStyle18 = T13.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium)
private val TextStyle26 = T28.copy(fontSize = 26.sp)
private val TextStyle20 = T20.copy(fontSize = 19.sp)
private val TextStyle16 = T15.copy(fontSize = 16.sp)

/** 估算输出体积：有码率按码率算，算不出来返回 0（界面就不显示）。 */
private fun estimateBytes(picked: List<Item>, preset: Presets.Preset): Long {
    if (picked.isEmpty()) return 0
    val spec = io.github.wwlgter.xingbian.engine.Spec.audio("", "")
    runCatching { preset.apply(spec) }.getOrElse { return 0 }
    if (spec.mode != io.github.wwlgter.xingbian.engine.Spec.Mode.AUDIO) return 0
    val kbps = spec.bitrateKbps
    if (kbps <= 0) return 0
    var secs = 0.0
    var unknown = 0
    for (it in picked) {
        val d = it.meta?.duration ?: 0.0
        if (d > 0) secs += d else unknown++
    }
    if (secs <= 0) return 0
    // 未知时长的按「已知的平均值」估，误差不至于太离谱
    if (unknown > 0) {
        val known = picked.count { (it.meta?.duration ?: 0.0) > 0.0 }
        if (known > 0) secs = secs / known * picked.size
    }
    return (kbps * 1000.0 / 8.0 * secs).toLong()
}

private fun fmtDuration(sec: Double): String {
    val s = sec.toLong()
    if (s >= 3600) return "${s / 3600} 小时 ${(s % 3600) / 60} 分"
    if (s >= 60) return "${s / 60} 分 ${s % 60} 秒"
    return "${s} 秒"
}

/**
 * 「这次会做什么」：把预设实际会执行的步骤列出来。
 * 用户不用点开预设详情也能知道会发生什么，顺便把列表下方的空白填了。
 */
@Composable
private fun WhatWillHappen(preset: Presets.Preset, spatial: SpatialSpec?) {
    val steps = remember(preset.id, spatial) { describeSteps(preset, spatial) }
    if (steps.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(top = 14.dp)
            .clip(RoundedCornerShape(14.dp)).background(Surface.copy(alpha = 0.55f))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text("这次会做", style = T11.copy(color = TextLow))
        Spacer(Modifier.height(8.dp))
        steps.forEach { st ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Box(Modifier.size(4.dp).clip(RoundedCornerShape(2.dp)).background(Violet.copy(alpha = 0.7f)))
                Spacer(Modifier.width(9.dp))
                Text(st, style = T13)
            }
        }
    }
}

private fun describeSteps(preset: Presets.Preset, spatial: SpatialSpec?): List<String> {
    val spec = io.github.wwlgter.xingbian.engine.Spec.audio("", "")
    runCatching { preset.apply(spec) }.getOrElse { return emptyList() }
    val out = ArrayList<String>(5)
    if (spec.sampleRate == 0) out.add("采样率跟源保持一致")
    if (spec.denoise) out.add("压掉底噪")
    if (spec.loudnorm) out.add("音量统一到 ${spec.targetLufs} LUFS")
    if (spec.channels == 1) out.add("转成单声道")
    if (spec.channels == 2) out.add("转成立体声")
    if (spatial != null) {
        val n = spatial.taps.count { it.enabled }
        out.add("3D 双耳渲染 · $n 条声轨")
        if (spatial.rotationDegPerSec > 0) out.add("整体顺时针旋转")
        if (spatial.rotationDegPerSec < 0) out.add("整体逆时针旋转")
    }
    if (spec.bassDb != 0) out.add("低频 ${if (spec.bassDb > 0) "+" else ""}${spec.bassDb} dB")
    if (spec.trebleDb != 0) out.add("高频 ${if (spec.trebleDb > 0) "+" else ""}${spec.trebleDb} dB")
    if (spec.tempo != 1.0) out.add("速度 ${spec.tempo}x")
    return out
}
