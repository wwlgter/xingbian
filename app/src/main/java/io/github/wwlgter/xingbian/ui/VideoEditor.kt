package io.github.wwlgter.xingbian.ui

import androidx.activity.compose.BackHandler
import io.github.wwlgter.xingbian.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.Toast
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.engine.Probe
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.engine.MediaInfo
import io.github.wwlgter.xingbian.engine.Spec
import io.github.wwlgter.xingbian.model.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private fun vfmt(t: Double): String {
    val s = max(0.0, t)
    val m = (s / 60).toInt()
    val r = s - m * 60
    return if (m > 0) "%d:%04.1f".format(m, r) else "%.1fs".format(r)
}

/**
 * 视频编辑器：核心是裁剪。
 * 「无损」直接 copy 码流 —— 除文件变小外，编码/分辨率/帧率/码率/音频参数都不变。
 * 「精确」重编码，可以改分辨率、帧率、编码、质量，裁剪点精确到帧。
 */
@Composable
fun VideoEditor(
    path: String,
    displayName: String = File(path).name,
    onClose: () -> Unit,
    onExported: () -> Unit
) {
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<MediaInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    var lossless by remember { mutableStateOf(true) }
    var trimStart by remember { mutableDoubleStateOf(0.0) }
    var trimEnd by remember { mutableDoubleStateOf(0.0) }
    var scaleHeight by remember { mutableIntStateOf(0) }
    var fps by remember { mutableIntStateOf(0) }
    var codec by remember { mutableIntStateOf(0) }
    var crf by remember { mutableIntStateOf(23) }
    var mute by remember { mutableStateOf(false) }
    var gainDb by remember { mutableDoubleStateOf(0.0) }
    var rotate by remember { mutableIntStateOf(0) }
    var err by remember { mutableStateOf("") }
    var audioMenu by remember { mutableStateOf(false) }

    BackHandler(enabled = !audioMenu) { onClose() }

    val duration = info?.duration ?: 0.0

    LaunchedEffect(path) {
        loading = true
        val mi = withContext(Dispatchers.IO) {
            val json = runCatching { Probe.raw(path) }.getOrNull()
            json?.let { runCatching { MediaInfo.parse(it) }.getOrNull() }
        }
        info = mi
        trimEnd = mi?.duration ?: 0.0
        loading = false
    }

    fun buildSpec(): Spec? {
        val mi = info ?: return null
        val s = Spec.video(path, "")
        if (lossless) {
            s.videoCodec = "copy"
            s.audioCodec = null
            s.mute = mute
        } else {
            s.videoCodec = when (codec) { 0 -> "libx264"; 1 -> "libx265"; else -> "libvpx-vp9" }
            s.crf = crf
            s.scaleHeight = scaleHeight
            s.fps = fps
            s.rotate = rotate
            if (mute) s.mute = true
            else {
                // VP9 写 webm，只收 opus；MP4 优先复制源音轨（不重编码），
                // 调了音量或源音轨不适合 MP4 时才重编码。
                val srcAudio = mi.audioCodec?.lowercase() ?: ""
                val canCopyInMp4 = srcAudio == "aac" || srcAudio == "alac"
                        || srcAudio == "mp3" || srcAudio == "ac3" || srcAudio == "eac3"
                when {
                    codec == 2 -> { s.audioCodec = "libopus"; s.bitrateKbps = 192 }
                    abs(gainDb) > 0.01 -> { s.audioCodec = "aac"; s.bitrateKbps = 256 }
                    srcAudio.isEmpty() || canCopyInMp4 -> { s.audioCodec = "copy" }
                    else -> { s.audioCodec = "aac"; s.bitrateKbps = 256 }
                }
                if (abs(gainDb) > 0.01) s.gainDb = gainDb
            }
        }
        s.trimStart = trimStart
        s.trimEnd = trimEnd
        s.info = mi
        s.threads = Prefs(ctx).threads()
        s.faststart = true
        return s
    }

    fun extractAudio(mode: Int) {
        val mi = info ?: return
        if (!mi.hasAudio) {
            Toast.makeText(ctx, "这个视频没有音轨", Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = Prefs(ctx)
        val dir = prefs.resolvedOutDir(ctx)
        if (!dir.exists()) dir.mkdirs()
        val base = displayName.substringBeforeLast('.').ifEmpty { "video" } + "-音频"
        val srcCodec = mi.audioCodec?.lowercase() ?: ""
        val copyExt = when (srcCodec) {
            "aac", "alac" -> ".m4a"
            "mp3" -> ".mp3"
            "flac" -> ".flac"
            "opus" -> ".opus"
            "vorbis" -> ".ogg"
            "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "pcm_f64le" -> ".wav"
            else -> null
        }
        val ext = when (mode) {
            0 -> copyExt ?: ".flac"
            1 -> ".flac"
            else -> ".mp3"
        }
        val out = Fs.unique(dir, base + ext, false)
        val a = Spec.audio(path, out.absolutePath)
        a.audioCodec = when (mode) {
            0 -> if (copyExt != null) "copy" else "flac"
            1 -> "flac"
            else -> "libmp3lame"
        }
        a.bitrateKbps = if (mode == 2) 192 else 0
        a.trimStart = trimStart
        a.trimEnd = trimEnd
        a.info = info
        a.threads = prefs.threads()
        val src = File(path)
        val item = if (src.isFile) Item.ofFile(src) else Item.ofUri(android.net.Uri.parse(path), displayName, 0, 0)
        Queue.get(ctx).addAll(listOf(Task(System.currentTimeMillis(), item, out.name, out, a, "提取音频")))
        onExported()
    }

    fun snapFrame() {
        val prefs = Prefs(ctx)
        val dir = prefs.resolvedOutDir(ctx)
        if (!dir.exists()) dir.mkdirs()
        val base = displayName.substringBeforeLast('.').ifEmpty { "video" } + "-截帧"
        val out = Fs.unique(dir, base + ".jpg", false)
        val at = trimStart
        Thread {
            val args = arrayOf(
                "-hide_banner", "-nostdin", "-y", "-ss", at.toString(), "-i", path,
                "-frames:v", "1", "-q:v", "2", out.absolutePath
            )
            val session = try { FFmpegKit.executeWithArguments(args) } catch (e: Exception) { null }
            val ok = session != null && ReturnCode.isSuccess(session.returnCode)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(ctx, if (ok) "已保存：${out.name}" else "截帧失败", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    fun doExport() {
        val spec = buildSpec() ?: return
        if (trimEnd - trimStart < 0.1) { err = "裁剪后的时长太短"; return }
        val prefs = Prefs(ctx)
        val dir = prefs.resolvedOutDir(ctx)
        if (!dir.exists()) dir.mkdirs()
        val base = displayName.substringBeforeLast('.').ifEmpty { "video" } + "-裁剪"
        val inExt = File(path).extension.lowercase()
        val outExt = when {
            lossless -> if (inExt.isEmpty() || inExt == "m4v") ".mp4" else ".$inExt"
            codec == 2 -> ".webm"
            else -> ".mp4"
        }
        val out = Fs.unique(dir, base + outExt, false)
        spec.output = out.absolutePath
        val src = File(path)
        val item = if (src.isFile) Item.ofFile(src) else Item.ofUri(android.net.Uri.parse(path), displayName, 0, 0)
        val task = Task(System.currentTimeMillis(), item, out.name, out, spec, "视频编辑器")
        Queue.get(ctx).addAll(listOf(task))
        onExported()
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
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
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("读取视频…", style = T13) }
        } else if (info == null || duration <= 0.0) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("读不了这个视频文件", style = T13.copy(color = Bad))
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // 预览画面
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(190.dp)
                        .clip(RoundedCornerShape(14.dp)).background(Surface),
                    contentAlignment = Alignment.Center
                ) {
                    val f = File(path)
                    if (f.isFile) {
                        AsyncImage(
                            model = ImageRequest.Builder(ctx).data(f).videoFrameMillis(1000).crossfade(true).build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    AppIcon(R.drawable.ic_play, null, tint = Color.White.copy(alpha = 0.9f), size = 34.dp)
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${info!!.width}×${info!!.height} · ${"%.2f".format(info!!.fps)} fps · ${vfmt(duration)}",
                        style = T11, modifier = Modifier.weight(1f)
                    )
                    VToggle("提取音频", false) { audioMenu = true }
                    Spacer(Modifier.width(6.dp))
                    VToggle("截一帧", false) { snapFrame() }
                }

                // 裁剪
                Text("裁剪", style = T15, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("起点", style = T13, modifier = Modifier.width(36.dp))
                    Slider(
                        value = trimStart.toFloat().coerceIn(0f, max(0.05f, duration.toFloat() - 0.1f)),
                        onValueChange = { v -> trimStart = min(v.toDouble(), trimEnd - 0.05).coerceAtLeast(0.0) },
                        valueRange = 0f..duration.toFloat(),
                        modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Violet, inactiveTrackColor = Line)
                    )
                    Text(vfmt(trimStart), style = T11, modifier = Modifier.width(60.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("终点", style = T13, modifier = Modifier.width(36.dp))
                    Slider(
                        value = trimEnd.toFloat().coerceIn(trimStart.toFloat() + 0.05f, duration.toFloat()),
                        onValueChange = { v ->
                            trimEnd = v.toDouble().coerceAtMost(duration).coerceAtLeast(trimStart + 0.05)
                        },
                        valueRange = 0f..duration.toFloat(),
                        modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Violet, inactiveTrackColor = Line)
                    )
                    Text(vfmt(trimEnd), style = T11, modifier = Modifier.width(60.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                Text(
                    "保留 ${vfmt(trimStart)} – ${vfmt(trimEnd)}（${vfmt((trimEnd - trimStart).coerceAtLeast(0.0))}）",
                    style = T11, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )

                // 模式
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VToggle("无损裁剪", lossless) { lossless = true }
                    VToggle("精确裁剪", !lossless) { lossless = false }
                    Spacer(Modifier.weight(1f))
                    if (lossless) Text("不重编码，参数不变", style = T11)
                }

                if (!lossless) {
                    Text("画面", style = T11, modifier = Modifier.padding(start = 20.dp, top = 6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0 to "原分辨率", 1080 to "1080p", 720 to "720p", 480 to "480p").forEach { (h, n) ->
                            VToggle(n, scaleHeight == h) { scaleHeight = h }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0 to "原帧率", 60 to "60fps", 30 to "30fps", 24 to "24fps").forEach { (f, n) ->
                            VToggle(n, fps == f) { fps = f }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("H.264", "H.265", "VP9").forEachIndexed { i, n ->
                            VToggle(n, codec == i) { codec = i }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0 to "不旋转", 90 to "顺时针 90°", 180 to "旋转 180°", 270 to "逆时针 90°").forEach { (r, n) ->
                            VToggle(n, rotate == r) { rotate = r }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("质量", style = T13, modifier = Modifier.width(36.dp))
                        Slider(
                            value = crf.toFloat(), onValueChange = { crf = it.roundToInt() },
                            valueRange = 16f..32f, modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Violet, inactiveTrackColor = Line)
                        )
                        Text("crf $crf", style = T11, modifier = Modifier.width(60.dp))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VToggle("静音", mute) { mute = !mute }
                    }
                    if (!mute) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("音量", style = T13, modifier = Modifier.width(36.dp))
                            Slider(
                                value = gainDb.toFloat(), onValueChange = { gainDb = Math.round(it * 10.0) / 10.0 },
                                valueRange = -24f..12f, modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Violet, inactiveTrackColor = Line)
                            )
                            Text("%+.1f dB".format(gainDb), style = T11, modifier = Modifier.width(60.dp))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (err.isNotEmpty()) Text(err, style = T11.copy(color = Bad))
                Box(
                    Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
                        .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
                        .clickable { doExport() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("导出", style = T15.copy(color = OnAccent, fontWeight = FontWeight.Bold))
                }
            }
        }

        if (audioMenu) {
            AlertDialog(
                onDismissRequest = { audioMenu = false },
                title = { Text("提取音频") },
                text = {
                    Column {
                        listOf(
                            0 to "原样提取（最高质量，AAC/ALAC 仍是 .m4a）",
                            1 to "无损 FLAC",
                            2 to "MP3 192k（有损）"
                        ).forEach { (mode, label) ->
                            Text(
                                label,
                                style = T15,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { audioMenu = false; extractAudio(mode) }
                                    .padding(vertical = 10.dp)
                            )
                        }
                        Text(
                            "要 MP3 请选第三项；「原样提取」不会把 AAC 转成 MP3。",
                            style = T11, modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { audioMenu = false }) { Text("取消") }
                }
            )
        }
    }
}

@Composable
private fun VToggle(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = if (on) T13.copy(color = Color.White) else T13,
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (on) Violet.copy(alpha = 0.38f) else Surface2)
            .border(1.dp, if (on) Violet else Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    )
}
