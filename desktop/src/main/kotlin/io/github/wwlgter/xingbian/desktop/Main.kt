package io.github.wwlgter.xingbian.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.wwlgter.xingbian.engine.Spec
import java.awt.Dimension
import java.io.File

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "形变 · 音视频格式转换",
        state = rememberWindowState(width = 1000.dp, height = 740.dp)
    ) {
        window.minimumSize = Dimension(840, 620)
        XingTheme {
            Surface(Modifier.fillMaxSize().background(Bg)) { App() }
        }
    }
}

@Composable
private fun App() {
    var jobs by remember { mutableStateOf<List<Job>>(emptyList()) }
    var fmt by remember { mutableStateOf(Formats.byId("asmr-voice")) }
    var surround by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<JobResult>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var outDir by remember { mutableStateOf(defaultOutDir()) }
    var page by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Text("形变", style = T20)
            Spacer(Modifier.width(30.dp))
            listOf("转换", "任务", "设置").forEachIndexed { i, n ->
                Text(
                    n,
                    style = if (i == page) T15.copy(color = Violet) else T13,
                    modifier = Modifier.clickable { page = i }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            if (message.isNotBlank()) {
                Text(message, style = T11, modifier = Modifier.padding(end = 14.dp))
            }
            Text(if (running) "转换中…" else "就绪", style = T11)
        }

        Box(Modifier.weight(1f)) {
            when (page) {
                0 -> ConvertPage(
                    jobs = jobs,
                    fmt = fmt,
                    surround = surround,
                    running = running,
                    onAdd = { picked ->
                        jobs = (jobs + picked).distinctBy { it.file.absolutePath }
                        message = ""
                    },
                    onRemove = { jobs = jobs - it },
                    onFormat = { fmt = it },
                    onSurround = { surround = it },
                    onStart = {
                        if (jobs.isEmpty()) {
                            message = "先添加文件"
                        } else {
                            running = true
                            results = jobs.map { JobResult(it) }
                            Thread {
                                runBatch(
                                    jobs = jobs,
                                    fmt = fmt,
                                    surround = surround,
                                    outDir = File(outDir),
                                    onUpdate = { list -> results = list }
                                )
                                running = false
                                page = 1
                            }.start()
                        }
                    }
                )
                1 -> TasksPage(results, running) { results = emptyList() }
                else -> SettingsPage(outDir) { outDir = it }
            }
        }
    }
}

/** 串行跑完整批。桌面端不需要排队机制，一个一个来就够。 */
private fun runBatch(
    jobs: List<Job>,
    fmt: OutputFormat,
    surround: Int,
    outDir: File,
    onUpdate: (List<JobResult>) -> Unit
) {
    outDir.mkdirs()
    val results = jobs.map { JobResult(it) }.toMutableList()

    jobs.forEachIndexed { index, job ->
        val r = results[index]
        r.state = JobState.RUNNING
        onUpdate(results.toList())

        // 没探过就探一次，拿到时长和编码信息，ffmpeg 才能算准淡出/响度收尾
        val meta = job.meta ?: FfmpegRunner.probeJson(job.file.absolutePath)
            ?.let { runCatching { io.github.wwlgter.xingbian.engine.MediaInfo.parse(it) }.getOrNull() }
        results[index] = r.copy(job = job.copy(meta = meta))
        val live = results[index]

        val spec = when {
            fmt.preset.mode == Spec.Mode.VIDEO -> Spec.video(job.file.absolutePath, "")
            fmt.preset.mode == Spec.Mode.IMAGE -> Spec.image(job.file.absolutePath, "")
            fmt.preset.mode == Spec.Mode.REMUX -> Spec.remux(job.file.absolutePath, "")
            else -> Spec.audio(job.file.absolutePath, "")
        }
        fmt.preset.apply(spec)
        if (spec.mode == Spec.Mode.AUDIO) spec.surround = surround
        spec.info = meta

        val base = job.file.nameWithoutExtension
        var out = File(outDir, "$base${fmt.ext}")
        var n = 1
        while (out.exists()) {
            out = File(outDir, "${base} ($n)${fmt.ext}")
            n++
        }
        spec.input = job.file.absolutePath
        spec.output = out.absolutePath

        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val res = FfmpegRunner.run(
            spec = spec,
            totalSeconds = live.job.durationSec,
            onProgress = { p ->
                if (p.percent >= 0) live.percent = p.percent
                if (p.speed > 0) live.speed = p.speed
                onUpdate(results.toList())
            },
            cancelled = cancelled
        )

        live.state = if (res.ok) JobState.DONE else JobState.FAILED
        live.outFile = if (res.ok) out else null
        live.message = res.message
        live.percent = if (res.ok) 100 else live.percent
        onUpdate(results.toList())
    }
}

private fun defaultOutDir(): String {
    val home = System.getProperty("user.home")
    return "$home/Xingbian/output"
}
