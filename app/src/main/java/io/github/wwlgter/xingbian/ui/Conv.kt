package io.github.wwlgter.xingbian.ui

import android.content.Context
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.Probe
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.engine.Spec
import io.github.wwlgter.xingbian.model.Item
import java.io.File

/** 按预设决定输出扩展名。 */
fun outExt(s: Spec): String = when (s.mode) {
    Spec.Mode.VIDEO -> ".mp4"
    Spec.Mode.IMAGE -> when (s.imageCodec) {
        "png" -> ".png"
        "libwebp" -> ".webp"
        "gif" -> ".gif"
        else -> ".jpg"
    }
    Spec.Mode.REMUX -> ".mkv"
    else -> {
        val c = s.audioCodec ?: "libmp3lame"
        when {
            c.contains("mp3") -> ".mp3"
            c.contains("aac") -> ".m4a"
            c.contains("flac") -> ".flac"
            c.contains("opus") -> ".opus"
            c.contains("vorbis") -> ".ogg"
            c.contains("pcm") -> ".wav"
            c.contains("alac") -> ".m4a"
            else -> ".mp3"
        }
    }
}

/** 一个预设能接哪些文件。视频 / 只换容器只接视频；音频预设可接音频，也可从视频里抽音轨。 */
fun accepts(preset: Presets.Preset, item: Item): Boolean = when (preset.mode) {
    Spec.Mode.IMAGE -> item.kind() == Item.Kind.IMAGE
    Spec.Mode.VIDEO, Spec.Mode.REMUX -> item.kind() == Item.Kind.VIDEO
    else -> item.kind() == Item.Kind.AUDIO || item.kind() == Item.Kind.VIDEO
}

/** 按预设的模式建对应的 Spec。模式写错会导致 build() 报跨模式错误。 */
private fun specFor(mode: Spec.Mode, input: String): Spec = when (mode) {
    Spec.Mode.VIDEO -> Spec.video(input, "")
    Spec.Mode.IMAGE -> Spec.image(input, "")
    Spec.Mode.REMUX -> Spec.remux(input, "")
    else -> Spec.audio(input, "")
}

fun buildTasks(ctx: Context, items: List<Item>, preset: Presets.Preset, spatial: SpatialSpec?): Pair<List<Task>, String?> {
    val prefs = Prefs(ctx)
    val dir = prefs.resolvedOutDir(ctx)
    if (!dir.exists() && !dir.mkdirs()) return Pair(emptyList(), "输出目录建不了：$dir")

    // 先把不适用的文件挡掉，不能把音频塞给视频预设、或把图片塞给音频预设
    val valid = items.filter { accepts(preset, it) }
    if (valid.isEmpty()) return Pair(emptyList(), "这些文件不适用于「${preset.name}」")
    val sp = spatial?.takeIf { it.hasEnabledTaps() }
    val isBest = preset.id == "audio-best"

    val out = ArrayList<Task>()
    val seq = System.currentTimeMillis()
    valid.forEachIndexed { i, it ->
        val spec = specFor(preset.mode, it.path())
        preset.apply(spec)
        var ext = outExt(spec)

        if (isBest) {
            // 「最高音质（原样提取）」：按源音频编码决定「直接流复制」还是「无损转 FLAC」
            val info = Probe.probeInfo(Probe.rawInputFor(ctx, it) ?: it.path())
            if (info != null) spec.info = info
            val codec = info?.audioCodec?.lowercase() ?: ""
            val copyExt = when (codec) {
                "aac", "alac" -> ".m4a"
                "mp3" -> ".mp3"
                "flac" -> ".flac"
                "opus" -> ".opus"
                "vorbis" -> ".ogg"
                "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "pcm_f64le" -> ".wav"
                else -> null
            }
            if (copyExt != null) {
                spec.audioCodec = "copy"
                ext = copyExt
            } else {
                // 容器/编码不兼容或冷门编码：解码后无损存 FLAC，不二次有损压缩
                spec.audioCodec = "flac"
                ext = ".flac"
                spec.bitrateKbps = 0
            }
            spec.spatial = null
            spec.hrtfDir = null
        } else {
            if (sp != null && spec.mode == Spec.Mode.AUDIO) {
                spec.spatial = sp.copy()
            }
            if (spec.mode == Spec.Mode.AUDIO && spec.spatial != null) {
                spec.hrtfDir = Hrtf.dir(ctx)
            }
        }
        spec.threads = prefs.threads()
        spec.stripMetadata = prefs.stripMeta()

        val name = prefs.str(Prefs.K_PREFIX, "") + it.baseName() +
                prefs.str(Prefs.K_SUFFIX, "") + ext
        val file: File = Fs.unique(dir, name, prefs.b(Prefs.K_OVERWRITE, false))
        spec.input = it.path()
        spec.output = file.absolutePath
        out.add(Task(seq + i, it, file.name, file, spec, preset.name))
    }
    return Pair(out, null)
}

fun enqueue(ctx: Context, tasks: List<Task>) {
    Queue.get(ctx).addAll(tasks)
}
