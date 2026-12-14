package io.github.wwlgter.xingbian.desktop

import io.github.wwlgter.xingbian.engine.FfmpegArgs
import io.github.wwlgter.xingbian.engine.Spec
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 桌面端跑 ffmpeg 的方式：起子进程。
 *
 * 手机上是用 ffmpeg-kit 的 .so 在进程内跑；桌面上直接调 ffmpeg.exe，
 * 参数完全一样 —— 两边共用 [FfmpegArgs.build]，所以转出来的结果也是一致的。
 */
object FfmpegRunner {

    /** ffmpeg 可执行文件的路径：优先用随包附带的，找不到再退回系统 PATH。 */
    fun resolve(): String {
        val bundled = File(binDir(), if (isWindows()) "ffmpeg.exe" else "ffmpeg")
        if (bundled.isFile && bundled.canExecute()) return bundled.absolutePath
        return "ffmpeg"
    }

    fun ffprobe(): String {
        val bundled = File(binDir(), if (isWindows()) "ffprobe.exe" else "ffprobe")
        if (bundled.isFile) return bundled.absolutePath
        return "ffprobe"
    }

    private fun binDir(): File {
        val base = System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home")
        return File(base, "Xingbian/bin")
    }

    private fun isWindows() = System.getProperty("os.name").lowercase().contains("win")

    /**
     * 首次运行时把打包在 jar 里的 ffmpeg 解到用户目录，之后直接用。
     * 解压 80MB 每次启动都做太浪费，所以只解一次。
     */
    fun ensureBundled(): Boolean {
        val dir = binDir()
        val name = if (isWindows()) "ffmpeg.exe" else "ffmpeg"
        val target = File(dir, name)
        if (target.isFile && target.length() > 1_000_000) return true

        dir.mkdirs()
        val res = FfmpegRunner::class.java.getResourceAsStream("/ffmpeg/$name") ?: return false
        return try {
            val tmp = File(dir, "$name.part")
            res.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (tmp.renameTo(target)) {
                target.setExecutable(true)
                true
            } else false
        } catch (e: Exception) {
            false
        }
    }

    class Progress(val percent: Int, val speed: Double, val elapsedMs: Long)

    class Result(val ok: Boolean, val message: String)

    /**
     * 跑一次转换。进度靠 ffmpeg 的 `-progress` 输出解析，取消靠 destroy 进程。
     */
    fun run(
        spec: Spec,
        totalSeconds: Double,
        onProgress: (Progress) -> Unit,
        cancelled: AtomicBoolean
    ): Result {
        val args = ArrayList<String>()
        args.add(resolve())
        args.addAll(FfmpegArgs.build(spec))
        args.add("-progress")
        args.add("pipe:1")
        args.add("-nostats")

        val pb = ProcessBuilder(args)
        pb.redirectErrorStream(false)
        val started = System.currentTimeMillis()
        val proc = try {
            pb.start()
        } catch (e: Exception) {
            return Result(false, "起不了 ffmpeg：${e.message}")
        }

        val errBuf = StringBuilder()
        val errThread = Thread {
            try {
                BufferedReader(InputStreamReader(proc.errorStream)).use { r ->
                    r.forEachLine { if (errBuf.length < 8000) errBuf.appendLine(it) }
                }
            } catch (_: Exception) {}
        }
        errThread.isDaemon = true
        errThread.start()

        try {
            BufferedReader(InputStreamReader(proc.inputStream)).use { r ->
                r.forEachLine { line ->
                    if (cancelled.get()) {
                        proc.destroyForcibly()
                        return@forEachLine
                    }
                    when {
                        line.startsWith("out_time_ms=") -> {
                            val us = line.substringAfter('=').toLongOrNull() ?: 0L
                            val done = us / 1_000_000.0
                            if (totalSeconds > 0) {
                                val p = ((done / totalSeconds) * 100).toInt().coerceIn(0, 100)
                                onProgress(Progress(p, 0.0, System.currentTimeMillis() - started))
                            }
                        }
                        line.startsWith("speed=") -> {
                            val v = line.substringAfter('=').removeSuffix("x").trim().toDoubleOrNull() ?: 0.0
                            onProgress(Progress(-1, v, System.currentTimeMillis() - started))
                        }
                    }
                }
            }
            val finished = proc.waitFor(10, TimeUnit.SECONDS)
            if (!finished) proc.destroyForcibly()
        } catch (e: Exception) {
            proc.destroyForcibly()
            return Result(false, "转换中断：${e.message}")
        }

        return if (proc.exitValue() == 0) Result(true, "")
        else Result(false, errBuf.toString().trim().takeLast(600).ifBlank { "ffmpeg 退出码 ${proc.exitValue()}" })
    }

    /** 探测媒体信息，返回原始 JSON。 */
    fun probeJson(path: String): String? {
        return try {
            val pb = ProcessBuilder(
                ffprobe(), "-v", "error", "-show_format", "-show_streams", "-of", "json", path
            )
            pb.redirectErrorStream(false)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(20, TimeUnit.SECONDS)
            if (p.exitValue() == 0) out else null
        } catch (e: Exception) {
            null
        }
    }
}
