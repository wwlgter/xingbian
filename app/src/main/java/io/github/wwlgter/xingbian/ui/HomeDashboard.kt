package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.model.Item

private data class ToolDef(
    val id: String,
    val title: String,
    val subtitle: String,
    @DrawableRes val icon: Int,
    val onClick: () -> Unit
)

@Composable
fun HomeDashboard(
    picked: List<Item>,
    tasks: List<Task>,
    layout: HomeLayout,
    onPickFile: () -> Unit,
    onOpenConvert: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenSpatial: () -> Unit,
    onOpenPreset: (Presets.Preset) -> Unit,
    onOpenTasks: () -> Unit,
    onOpenLayout: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Bg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "home-header") {
            Column(Modifier.padding(bottom = 4.dp)) {
                Text("形变", style = T28)
                Spacer(Modifier.height(3.dp))
                Text("转换 · 剪辑 · 3D 声场", style = T13)
            }
        }

        if (layout.modules.none { it.enabled }) {
            item(key = "home-empty-layout") {
                SurfaceCard {
                    Column(Modifier.padding(16.dp)) {
                        Text("首页模块都被隐藏了", style = T15)
                        Spacer(Modifier.height(4.dp))
                        Text("去设置里打开想要的模块。", style = T11)
                        Spacer(Modifier.height(12.dp))
                        SecondaryButton("主界面布局", onOpenLayout, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        layout.modules.filter { it.enabled }.forEach { module ->
            when (module.id) {
                "quick" -> item(key = "module-quick") {
                    QuickStartCard(
                        pickedCount = picked.size,
                        onPickFile = onPickFile,
                        onOpenConvert = onOpenConvert
                    )
                }
                "tools" -> item(key = "module-tools") {
                    ToolsSection(layout, onOpenConvert, onOpenAudio, onOpenVideo, onOpenSpatial)
                }
                "recent" -> item(key = "module-recent") {
                    RecentSection(tasks, onOpenTasks)
                }
                "presets" -> {
                    item(key = "module-presets-header") {
                        SectionTitle(
                            "预设",
                            "点一个预设，带着文件进入转换"
                        )
                    }
                    val all = Presets.all()
                    val common = all.take(4)
                    val rest = all.drop(4)
                    items(common, key = { "preset-${it.id}" }) { p ->
                        PresetRow(p, onOpenPreset)
                    }
                    if (layout.showAllPresets && rest.isNotEmpty()) {
                        item(key = "module-presets-more") {
                            Text(
                                "更多预设",
                                style = T11,
                                modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 2.dp)
                            )
                        }
                        items(rest, key = { "preset-${it.id}" }) { p ->
                            PresetRow(p, onOpenPreset)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickStartCard(pickedCount: Int, onPickFile: () -> Unit, onOpenConvert: () -> Unit) {
    SurfaceCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(R.drawable.ic_audio_waveform, 44)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("开始创作", style = T15.copy(fontWeight = FontWeight.SemiBold))
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (pickedCount > 0) "已选 $pickedCount 个文件，可以继续转换" else "选一个文件，转换或进入编辑器",
                        style = T11
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pickedCount > 0) {
                    PrimaryButton("继续转换", onOpenConvert, modifier = Modifier.weight(1f), icon = R.drawable.ic_play)
                    SecondaryButton("再加文件", onPickFile, modifier = Modifier.weight(1f), icon = R.drawable.ic_plus)
                } else {
                    PrimaryButton("选择文件", onPickFile, modifier = Modifier.fillMaxWidth(), icon = R.drawable.ic_plus)
                }
            }
        }
    }
}

@Composable
private fun ToolsSection(
    layout: HomeLayout,
    onOpenConvert: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenSpatial: () -> Unit
) {
    val all = listOf(
        ToolDef("convert", "转换", "按预设批量转换", R.drawable.ic_audio_lines, onOpenConvert),
        ToolDef("audio", "音频编辑", "波形 · 多轨 · 3D", R.drawable.ic_headphones, onOpenAudio),
        ToolDef("video", "视频编辑", "无损裁剪 · 画面", R.drawable.ic_film, onOpenVideo),
        ToolDef("spatial", "3D 声场", "人头 · 方位 · 环绕", R.drawable.ic_rotate_3d, onOpenSpatial)
    ).filter { it.id in layout.tools }

    Column {
        SectionTitle("工具", if (all.isEmpty()) "工具入口都隐藏了" else "直接进入编辑")
        if (all.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                all.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { tool ->
                            ToolCard(tool, Modifier.weight(1f))
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(tool: ToolDef, modifier: Modifier = Modifier) {
    SurfaceCard(modifier = modifier, onClick = tool.onClick) {
        Column(Modifier.padding(14.dp)) {
            IconTile(tool.icon, 40)
            Spacer(Modifier.height(12.dp))
            Text(tool.title, style = T15.copy(fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(2.dp))
            Text(tool.subtitle, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RecentSection(tasks: List<Task>, onOpenTasks: () -> Unit) {
    val recent = tasks.sortedByDescending { it.id }.take(3)
    Column {
        SectionTitle(
            "最近任务",
            if (recent.isEmpty()) "还没有任务" else "点开查看全部",
            action = {
                Text(
                    "全部",
                    style = T13.copy(color = Accent),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenTasks() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        )
        if (recent.isEmpty()) {
            SurfaceCard {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconTile(R.drawable.ic_list_checks, 36, tint = TextLow)
                    Spacer(Modifier.width(12.dp))
                    Text("转换或导出后，任务会出现在这里", style = T11)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.forEach { t ->
                    ListRow(onClick = onOpenTasks) {
                        IconTile(
                            when (t.state) {
                                Task.State.DONE -> R.drawable.ic_circle_check
                                Task.State.FAILED -> R.drawable.ic_circle_x
                                Task.State.RUNNING -> R.drawable.ic_audio_waveform
                                else -> R.drawable.ic_clock
                            },
                            36,
                            tint = when (t.state) {
                                Task.State.DONE -> Ok
                                Task.State.FAILED -> Bad
                                else -> TextMid
                            }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.item.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                when (t.state) {
                                    Task.State.RUNNING -> "${t.percent}% · ${t.presetName}"
                                    Task.State.DONE -> "完成 · ${t.presetName}"
                                    Task.State.FAILED -> "失败 · ${t.presetName}"
                                    Task.State.CANCELLED -> "已取消"
                                    else -> "排队中 · ${t.presetName}"
                                },
                                style = T11,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetRow(preset: Presets.Preset, onOpenPreset: (Presets.Preset) -> Unit) {
    ListRow(onClick = { onOpenPreset(preset) }) {
        IconTile(
            when (preset.mode) {
                io.github.wwlgter.xingbian.engine.Spec.Mode.VIDEO -> R.drawable.ic_film
                io.github.wwlgter.xingbian.engine.Spec.Mode.IMAGE -> R.drawable.ic_image
                io.github.wwlgter.xingbian.engine.Spec.Mode.REMUX -> R.drawable.ic_box
                else -> R.drawable.ic_headphones
            },
            38
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(preset.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(preset.desc, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AppIcon(R.drawable.ic_chevron_right, null, tint = TextLow, size = 18.dp)
    }
}
