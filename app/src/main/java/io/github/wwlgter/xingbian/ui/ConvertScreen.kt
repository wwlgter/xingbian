package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.Spec
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.model.Item

@Composable
fun ConvertScreen(
    picked: List<Item>,
    preset: Presets.Preset,
    spatial: SpatialSpec?,
    busy: Boolean,
    onBack: () -> Unit,
    onPick: () -> Unit,
    onRemove: (Item) -> Unit,
    onOpenPreset: () -> Unit,
    onOpenSpatial: () -> Unit,
    onStart: () -> Unit
) {
    BackHandler { onBack() }
    val compatible = picked.filter { accepts(preset, it) }
    val skipped = picked.size - compatible.size
    val total = picked.sumOf { it.size }
    val empty = picked.isEmpty()
    val idle = compatible.isEmpty() || busy

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                AppIcon(R.drawable.ic_arrow_left, "返回", size = 22.dp)
            }
            Text("转换", style = T20)
        }

        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 8.dp)) {
            Text(
                when {
                    busy -> "正在转换…"
                    empty -> "选一个文件开始"
                    else -> "${compatible.size} 个文件 · ${size(compatible.sumOf { it.size })}"
                },
                style = T28
            )
            Spacer(Modifier.height(4.dp))
            Text("当前预设：${preset.name}", style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        if (skipped > 0) {
            SurfaceCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(R.drawable.ic_info, null, tint = TextMid, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "这个预设只适合${modeLabel(preset.mode)}，有 $skipped 个文件会被跳过。",
                        style = T11
                    )
                }
            }
        }

        if (empty) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                SurfaceCard(
                    modifier = Modifier.fillMaxSize(),
                    onClick = { if (!busy) onPick() }
                ) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        IconTile(R.drawable.ic_plus, 64)
                        Spacer(Modifier.height(16.dp))
                        Text("选文件", style = T20)
                        Spacer(Modifier.height(6.dp))
                        Text("视频 · 音频 · 图片，可多选", style = T13)
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(picked, key = { it.path() }) { item ->
                    PickedRow(
                        item = item,
                        compatible = accepts(preset, item),
                        busy = busy,
                        onRemove = onRemove
                    )
                }
                item(key = "convert-add") {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, Line, RoundedCornerShape(14.dp))
                            .clickable(enabled = !busy) { onPick() }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIcon(R.drawable.ic_plus, null, tint = Accent, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("再加几个", style = T13.copy(color = Accent))
                    }
                }
                if (compatible.any { (it.meta?.duration ?: 0.0) > 0.0 }) {
                    item(key = "convert-duration") {
                        val dur = compatible.sumOf { it.meta?.duration ?: 0.0 }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                            Text("总时长 ${fmtDuration(dur)}", style = T11)
                            Spacer(Modifier.weight(1f))
                            val est = estimateBytes(compatible, preset)
                            if (est > 0) Text("预计输出 约 ${size(est)}", style = T11)
                        }
                    }
                }
                item(key = "convert-what") { WhatWillHappen(preset, spatial) }
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            SurfaceCard(
                modifier = Modifier.padding(bottom = 8.dp),
                onClick = { if (!busy) onOpenPreset() }
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconTile(presetIcon(preset.mode), 38)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("输出预设", style = T11)
                        Spacer(Modifier.height(2.dp))
                        Text(preset.name, style = T15)
                        Text(preset.desc, style = T11, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    AppIcon(R.drawable.ic_chevron_right, null, tint = TextLow, size = 18.dp)
                }
            }

            if (preset.mode == Spec.Mode.AUDIO && preset.id != "audio-best") {
                SurfaceCard(
                    modifier = Modifier.padding(bottom = 8.dp),
                    onClick = { if (!busy) onOpenSpatial() }
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconTile(R.drawable.ic_rotate_3d, 38)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("3D 声场", style = T11)
                            Spacer(Modifier.height(2.dp))
                            Text(if (spatial == null) "关" else spatialHint(spatial), style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        AppIcon(R.drawable.ic_chevron_right, null, tint = TextLow, size = 18.dp)
                    }
                }
            }

            PrimaryButton(
                text = when {
                    busy -> "转换中…"
                    empty -> "选文件后开始"
                    compatible.isEmpty() -> "没有适用文件"
                    else -> "开始转换"
                },
                onClick = onStart,
                enabled = !idle,
                modifier = Modifier.fillMaxWidth(),
                icon = R.drawable.ic_play
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun presetIcon(mode: Spec.Mode): Int = when (mode) {
    Spec.Mode.VIDEO -> R.drawable.ic_film
    Spec.Mode.IMAGE -> R.drawable.ic_image
    Spec.Mode.REMUX -> R.drawable.ic_box
    else -> R.drawable.ic_headphones
}

private fun modeLabel(mode: Spec.Mode): String = when (mode) {
    Spec.Mode.VIDEO -> "视频"
    Spec.Mode.IMAGE -> "图片"
    Spec.Mode.REMUX -> "视频"
    else -> "音频和视频"
}

private fun spatialHint(spatial: SpatialSpec): String {
    val n = spatial.taps.count { it.enabled }
    val rot = when {
        spatial.rotationDegPerSec > 0 -> " · 顺时针"
        spatial.rotationDegPerSec < 0 -> " · 逆时针"
        else -> ""
    }
    return "$n 条声轨$rot"
}

@Composable
private fun PickedRow(item: Item, compatible: Boolean, busy: Boolean, onRemove: (Item) -> Unit) {
    SurfaceCard {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            FileThumb(path = item.path(), ext = item.ext(), size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    style = T15.copy(color = if (compatible) TextHi else TextLow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KindDot(item.ext())
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (compatible) "${size(item.size)} · ${item.ext().uppercase()}"
                        else "当前预设不适用",
                        style = T11,
                        maxLines = 1
                    )
                }
            }
            IconButton(onClick = { if (!busy) onRemove(item) }, enabled = !busy) {
                AppIcon(R.drawable.ic_x, "移除", tint = TextLow, size = 18.dp)
            }
        }
    }
}

/** 估算输出体积：有码率按码率算，算不出来返回 0（界面就不显示）。 */
private fun estimateBytes(items: List<Item>, preset: Presets.Preset): Long {
    if (items.isEmpty()) return 0
    val spec = Spec.audio("", "")
    runCatching { preset.apply(spec) }.getOrElse { return 0 }
    if (spec.mode != Spec.Mode.AUDIO) return 0
    val kbps = spec.bitrateKbps
    if (kbps <= 0) return 0
    var secs = 0.0
    var unknown = 0
    for (it in items) {
        val d = it.meta?.duration ?: 0.0
        if (d > 0) secs += d else unknown++
    }
    if (secs <= 0) return 0
    if (unknown > 0) {
        val known = items.count { (it.meta?.duration ?: 0.0) > 0.0 }
        if (known > 0) secs = secs / known * items.size
    }
    return (kbps * 1000.0 / 8.0 * secs).toLong()
}

private fun fmtDuration(sec: Double): String {
    val s = sec.toLong()
    if (s >= 3600) return "${s / 3600} 小时 ${(s % 3600) / 60} 分"
    if (s >= 60) return "${s / 60} 分 ${s % 60} 秒"
    return "${s} 秒"
}

@Composable
private fun WhatWillHappen(preset: Presets.Preset, spatial: SpatialSpec?) {
    val steps = remember(preset.id, spatial) { describeSteps(preset, spatial) }
    if (steps.isEmpty()) return
    SurfaceCard(Modifier.padding(top = 6.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text("这次会做", style = T11)
            Spacer(Modifier.height(8.dp))
            steps.forEach { st ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                    Box(Modifier.size(4.dp).clip(RoundedCornerShape(2.dp)).background(TextLow))
                    Spacer(Modifier.width(9.dp))
                    Text(st, style = T13)
                }
            }
        }
    }
}

private fun describeSteps(preset: Presets.Preset, spatial: SpatialSpec?): List<String> {
    val spec = when (preset.mode) {
        Spec.Mode.VIDEO -> Spec.video("", "")
        Spec.Mode.IMAGE -> Spec.image("", "")
        Spec.Mode.REMUX -> Spec.remux("", "")
        else -> Spec.audio("", "")
    }
    runCatching { preset.apply(spec) }.getOrElse { return emptyList() }
    val out = ArrayList<String>(6)
    when (preset.mode) {
        Spec.Mode.AUDIO -> {
            if (preset.id == "audio-best") {
                out.add("能直接提取就流复制，不重编码；否则无损转 FLAC")
                out.add("AAC/ALAC 音轨会原样保存为 .m4a；要 .mp3 请选「MP3 高音质 320k」预设")
                out.add("保留元数据与封面（格式支持时）")
                out.add("不降噪、不改声道/采样率、不归一响度")
                if (spatial != null) out.add("原样提取不能叠加 3D 声场；要 3D 请换 MP3/FLAC 预设")
                return out
            }
            if (spec.sampleRate == 0) out.add("采样率跟源保持一致")
            if (spec.denoise) out.add("压掉底噪")
            if (spec.loudnorm) out.add("音量统一到 ${spec.targetLufs} LUFS")
            if (spec.channels == 1) out.add("转成单声道")
            if (spec.channels == 2) out.add("转成立体声")
            if ("copy".equals(spec.audioCodec)) out.add("直接提取音频流，不重编码")
            if (spatial != null) {
                val n = spatial.taps.count { it.enabled }
                out.add("3D 双耳渲染 · $n 条声轨（需耳机）")
                if (spatial.rotationDegPerSec > 0) out.add("整体顺时针旋转")
                if (spatial.rotationDegPerSec < 0) out.add("整体逆时针旋转")
            } else if (spec.spatial != null) {
                out.add("预设自带双耳 HRTF 环绕（需耳机）")
            }
            if (spec.bassDb != 0) out.add("低频 ${if (spec.bassDb > 0) "+" else ""}${spec.bassDb} dB")
            if (spec.trebleDb != 0) out.add("高频 ${if (spec.trebleDb > 0) "+" else ""}${spec.trebleDb} dB")
            if (spec.tempo != 1.0) out.add("速度 ${spec.tempo}x")
        }
        Spec.Mode.VIDEO -> {
            if ("copy".equals(spec.videoCodec)) out.add("画面不重编码，参数不变")
            else {
                out.add("重编码 ${codecLabel(spec.videoCodec)}" + if (spec.crf >= 0) " · CRF ${spec.crf}" else "")
                if (spec.scaleHeight > 0) out.add("高度 ${spec.scaleHeight}p")
                if (spec.fps > 0) out.add("${spec.fps} fps")
            }
            if (spec.audioCodec == null) out.add("音频原样保留")
            else if (!"copy".equals(spec.audioCodec)) out.add("音频转 ${codecLabel(spec.audioCodec)}")
            if (spec.mute) out.add("去掉音轨")
            if (spec.rotate != 0) out.add("旋转 ${spec.rotate}°")
        }
        Spec.Mode.IMAGE -> {
            out.add("输出 ${codecLabel(spec.imageCodec)}")
            out.add("质量 ${spec.quality}")
            if (spec.maxSide > 0) out.add("最长边 ${spec.maxSide}px")
        }
        Spec.Mode.REMUX -> out.add("只换容器，不重编码")
    }
    return out
}

private fun codecLabel(codec: String?): String = when (codec) {
    "libmp3lame" -> "MP3"
    "aac" -> "AAC"
    "flac" -> "FLAC"
    "libopus" -> "Opus"
    "pcm_s16le" -> "WAV 16bit"
    "pcm_s24le" -> "WAV 24bit"
    "pcm_s32le" -> "WAV 32bit"
    "copy" -> "原样"
    "libx264" -> "H.264"
    "libx265" -> "H.265"
    "libvpx-vp9" -> "VP9"
    "mpeg4" -> "MPEG-4"
    "mjpeg" -> "JPG"
    "png" -> "PNG"
    "libwebp" -> "WebP"
    "gif" -> "GIF"
    else -> codec ?: "原样"
}
