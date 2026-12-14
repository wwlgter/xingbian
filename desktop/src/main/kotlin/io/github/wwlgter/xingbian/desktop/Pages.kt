package io.github.wwlgter.xingbian.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private val SURROUND_NAMES = listOf("关", "轻微", "加宽", "很宽")

@Composable
fun ConvertPage(
    jobs: List<Job>,
    fmt: OutputFormat,
    surround: Int,
    running: Boolean,
    onAdd: (List<Job>) -> Unit,
    onRemove: (Job) -> Unit,
    onFormat: (OutputFormat) -> Unit,
    onSurround: (Int) -> Unit,
    onStart: () -> Unit
) {
    var showFormats by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        // 左：文件
        Column(
            Modifier.weight(1f).fillMaxHeight()
                .clip(RoundedCornerShape(16.dp)).background(Surface).padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("文件", style = T15)
                Spacer(Modifier.width(10.dp))
                Text(if (jobs.isEmpty()) "" else "${jobs.size} 个", style = T11)
                Spacer(Modifier.weight(1f))
                Text("＋ 添加", style = T13.copy(color = Violet),
                    modifier = Modifier.clickable(enabled = !running) {
                        pickFiles()?.let { onAdd(it) }
                    }.padding(6.dp))
                if (jobs.isNotEmpty()) {
                    Text("清空", style = T11,
                        modifier = Modifier.clickable(enabled = !running) {
                            jobs.forEach(onRemove)
                        }.padding(6.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            if (jobs.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("把文件拖进来，或点右上角添加", style = T13)
                        Spacer(Modifier.height(6.dp))
                        Text("视频 · 音频 · 图片都行", style = T11)
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(jobs, key = { it.file.absolutePath }) { j ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp)).background(Surface2)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(j.name, style = T13.copy(color = TextHi), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text("${fmtSize(j.size)} · ${j.ext.uppercase()}", style = T11)
                            }
                            Text("移除", style = T11,
                                modifier = Modifier.clickable(enabled = !running) { onRemove(j) }.padding(6.dp))
                        }
                    }
                }
            }
        }

        // 右：设置
        Column(Modifier.width(320.dp).fillMaxHeight()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface).padding(18.dp)
            ) {
                Text("输出格式", style = T11)
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surface2)
                        .clickable { showFormats = !showFormats }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(fmt.name, style = T15)
                        Text(fmt.desc, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(if (showFormats) "▲" else "▼", style = T11)
                }

                if (showFormats) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.heightIn(max = 300.dp)) {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(Formats.all, key = { it.id }) { f ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (f.id == fmt.id) Surface2 else Color.Transparent)
                                        .clickable { onFormat(f); showFormats = false }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, style = T13.copy(color = TextHi))
                                        Text(f.desc, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (f.id == fmt.id) Text("✓", style = T13.copy(color = Violet))
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface).padding(18.dp)
            ) {
                Text("空间感", style = T11)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SURROUND_NAMES.forEachIndexed { i, n ->
                        val on = i == surround
                        Box(
                            Modifier.clip(RoundedCornerShape(16.dp))
                                .background(if (on) Violet else Surface2)
                                .clickable(enabled = !running) { onSurround(i) }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) { Text(n, style = if (on) T13.copy(color = Color(0xFF0C0A18)) else T13) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    when (surround) {
                        0 -> "不处理，保持原样"
                        1 -> "轻微张开，耳机上更自然"
                        2 -> "左右明显拉开，外放也听得出"
                        else -> "最宽，敲击、翻书这类素材最明显"
                    },
                    style = T11
                )
            }

            Spacer(Modifier.weight(1f))

            Box(
                Modifier.fillMaxWidth().height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(
                        if (jobs.isEmpty() || running) Brush.horizontalGradient(listOf(Surface2, Surface2))
                        else Brush.horizontalGradient(listOf(Violet, Cyan))
                    )
                    .clickable(enabled = jobs.isNotEmpty() && !running) { onStart() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        running -> "转换中…"
                        jobs.isEmpty() -> "添加文件后开始"
                        else -> "开始转换（${jobs.size} 个）"
                    },
                    style = T15.copy(color = if (jobs.isEmpty() || running) TextLow else Color(0xFF0C0A18))
                )
            }
        }
    }
}

@Composable
fun TasksPage(results: List<JobResult>, running: Boolean, onClear: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("任务", style = T20)
            Spacer(Modifier.width(12.dp))
            val done = results.count { it.state == JobState.DONE }
            val fail = results.count { it.state == JobState.FAILED }
            if (results.isNotEmpty()) {
                Text("完成 $done" + if (fail > 0) " · 失败 $fail" else "", style = T11)
            }
            Spacer(Modifier.weight(1f))
            if (results.isNotEmpty() && !running) {
                Text("清空", style = T13, modifier = Modifier.clickable { onClear() }.padding(8.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        if (results.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("还没有任务", style = T13)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results, key = { it.job.file.absolutePath }) { r ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(Surface).padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r.job.name, style = T13.copy(color = TextHi), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(
                                when (r.state) {
                                    JobState.RUNNING -> "${r.percent}%"
                                    JobState.DONE -> "完成"
                                    JobState.FAILED -> "失败"
                                    JobState.CANCELLED -> "已取消"
                                    else -> "排队"
                                },
                                style = T13.copy(
                                    color = when (r.state) {
                                        JobState.DONE -> Ok
                                        JobState.FAILED -> Bad
                                        else -> TextMid
                                    }
                                )
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            when (r.state) {
                                JobState.DONE -> r.outFile?.let { "${it.name} · ${fmtSize(it.length())}" } ?: ""
                                JobState.FAILED -> r.message.ifBlank { "出错了" }
                                else -> r.job.file.name
                            },
                            style = T11, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        if (r.state == JobState.RUNNING) {
                            Spacer(Modifier.height(8.dp))
                            Box(
                                Modifier.fillMaxWidth().height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)).background(Line)
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(r.percent / 100f).height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)).background(Violet)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsPage(outDir: String, onOutDir: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("设置", style = T20)
        Spacer(Modifier.height(16.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface).padding(18.dp)
        ) {
            Text("输出目录", style = T11)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(outDir, style = T13, modifier = Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text("选文件夹 ›", style = T13.copy(color = Violet),
                    modifier = Modifier.clickable { pickDir()?.let { onOutDir(it) } }.padding(6.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface).padding(18.dp)
        ) {
            Text("关于", style = T11)
            Spacer(Modifier.height(8.dp))
            Row {
                Text("版本", style = T13, modifier = Modifier.weight(1f))
                Text("1.0.0", style = T13)
            }
            Spacer(Modifier.height(6.dp))
            Row {
                Text("引擎", style = T13, modifier = Modifier.weight(1f))
                Text(ffmpegVersion(), style = T13)
            }
            Spacer(Modifier.height(6.dp))
            Row {
                Text("许可", style = T13, modifier = Modifier.weight(1f))
                Text("GPL-3.0", style = T13)
            }
        }
    }
}

private fun ffmpegVersion(): String = try {
    val p = ProcessBuilder(FfmpegRunner.resolve(), "-version").redirectErrorStream(true).start()
    val line = p.inputStream.bufferedReader().readLine() ?: ""
    p.waitFor()
    line.substringAfter("version ").substringBefore(" Copyright").ifBlank { "未找到" }
} catch (e: Exception) {
    "未找到"
}

private fun pickFiles(): List<Job>? {
    val d = FileDialog(null as Frame?, "选择文件", FileDialog.LOAD)
    d.isMultipleMode = true
    d.setFilenameFilter { _, name ->
        name.substringAfterLast('.', "").lowercase() in setOf(
            "mp4", "mkv", "mov", "avi", "webm", "flv", "ts", "m4v", "wmv", "3gp",
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "ape", "alac", "aiff",
            "jpg", "jpeg", "png", "bmp", "webp", "tif", "tiff", "gif"
        )
    }
    d.isVisible = true
    val fs = d.files
    if (fs.isNullOrEmpty()) return null
    return fs.map { Job(it) }
}

private fun pickDir(): String? {
    val prop = System.getProperty("apple.awt.fileDialogForDirectories")
    System.setProperty("apple.awt.fileDialogForDirectories", "true")
    val d = FileDialog(null as Frame?, "选择输出目录", FileDialog.LOAD)
    d.isVisible = true
    System.setProperty("apple.awt.fileDialogForDirectories", prop ?: "false")
    val f = d.file ?: return null
    val dir = File(d.directory ?: return null, f)
    return dir.absolutePath
}
