package io.github.wwlgter.xingbian.desktop

import io.github.wwlgter.xingbian.engine.MediaInfo
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.Spec
import java.io.File

/** 桌面端的一个待转文件。 */
data class Job(
    val file: File,
    val meta: MediaInfo? = null
) {
    val name: String get() = file.name
    val size: Long get() = file.length()
    val ext: String get() = file.extension.lowercase()
    val durationSec: Double get() = meta?.duration ?: 0.0
}

enum class JobState { WAITING, RUNNING, DONE, FAILED, CANCELLED }

data class JobResult(
    val job: Job,
    var state: JobState = JobState.WAITING,
    var percent: Int = 0,
    var speed: Double = 0.0,
    var outFile: File? = null,
    var message: String = ""
)

/** 输出格式 = 预设 + 扩展名。桌面上可以自由组合。 */
data class OutputFormat(
    val id: String,
    val name: String,
    val desc: String,
    val ext: String,
    val preset: Presets.Preset
)

object Formats {
    /** 一个预设配什么扩展名，跟手机端 outExt 的规则一致。 */
    fun extFor(p: Presets.Preset): String {
        val probe = Spec.audio("", "")
        p.apply(probe)
        return when (probe.mode) {
            Spec.Mode.VIDEO -> ".mp4"
            Spec.Mode.IMAGE -> if (probe.imageCodec == "png") ".png" else ".jpg"
            Spec.Mode.REMUX -> ".mkv"
            else -> when {
                probe.audioCodec == null -> ".mp3"
                probe.audioCodec.contains("mp3") -> ".mp3"
                probe.audioCodec.contains("aac") -> ".m4a"
                probe.audioCodec.contains("flac") -> ".flac"
                probe.audioCodec.contains("opus") -> ".opus"
                probe.audioCodec.contains("vorbis") -> ".ogg"
                probe.audioCodec.contains("pcm") -> ".wav"
                probe.audioCodec.contains("alac") -> ".m4a"
                else -> ".mp3"
            }
        }
    }

    val all: List<OutputFormat> by lazy {
        Presets.all().map { p ->
            OutputFormat(p.id, p.name, p.desc, extFor(p), p)
        }
    }

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all.first()

    /** 这个格式能不能处理这个文件。 */
    fun accepts(fmt: OutputFormat, job: Job): Boolean {
        val probe = Spec.audio("", "")
        fmt.preset.apply(probe)
        return when (probe.mode) {
            Spec.Mode.IMAGE -> job.ext in setOf("jpg", "jpeg", "png", "bmp", "webp", "tif", "tiff", "gif")
            else -> job.ext !in setOf("jpg", "jpeg", "png", "bmp", "webp", "tif", "tiff")
        }
    }
}
