package io.github.wwlgter.xingbian.ui

import android.content.Context
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.engine.Spec
import io.github.wwlgter.xingbian.model.Item
import java.io.File

/** 按预设决定输出扩展名。 */
fun outExt(s: Spec): String = when (s.mode) {
    Spec.Mode.VIDEO -> ".mp4"
    Spec.Mode.IMAGE -> ".jpg"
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

/** 一个预设能接哪些文件。 */
fun accepts(preset: Presets.Preset, item: Item): Boolean = when (preset.mode) {
    Spec.Mode.IMAGE -> item.kind() == Item.Kind.IMAGE
    else -> item.kind() != Item.Kind.IMAGE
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

    val out = ArrayList<Task>()
    val seq = System.currentTimeMillis()
    items.forEachIndexed { i, it ->
        val spec = specFor(preset.mode, it.path())
        preset.apply(spec)
        if (spatial != null && spec.mode == Spec.Mode.AUDIO) {
            spec.spatial = spatial.copy()
            spec.hrtfDir = Hrtf.dir(ctx)
        }
        spec.threads = prefs.threads()
        spec.stripMetadata = prefs.stripMeta()

        val name = prefs.str(Prefs.K_PREFIX, "") + it.baseName() +
                prefs.str(Prefs.K_SUFFIX, "") + outExt(spec)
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
