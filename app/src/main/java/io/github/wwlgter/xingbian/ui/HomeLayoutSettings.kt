package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private data class ModuleMeta(val title: String, val subtitle: String, val icon: Int)

private fun moduleMeta(id: String): ModuleMeta = when (id) {
    "quick" -> ModuleMeta("快速开始", "选文件、继续转换", R.drawable.ic_play)
    "tools" -> ModuleMeta("工具", "转换、音频编辑、视频编辑、3D 声场", R.drawable.ic_layout_grid)
    "recent" -> ModuleMeta("最近任务", "最近几条转换和导出", R.drawable.ic_clock)
    "presets" -> ModuleMeta("预设", "常用预设和更多预设", R.drawable.ic_audio_lines)
    else -> ModuleMeta(id, "", R.drawable.ic_box)
}

private data class ToolMeta(val title: String, val subtitle: String, val icon: Int)

private fun toolMeta(id: String): ToolMeta = when (id) {
    "convert" -> ToolMeta("转换", "按预设批量转换", R.drawable.ic_audio_lines)
    "audio" -> ToolMeta("音频编辑", "波形、多轨、3D 声场", R.drawable.ic_headphones)
    "video" -> ToolMeta("视频编辑", "无损裁剪、画面参数", R.drawable.ic_film)
    "spatial" -> ToolMeta("3D 声场", "人头、方位、环绕", R.drawable.ic_rotate_3d)
    else -> ToolMeta(id, "", R.drawable.ic_box)
}

/**
 * 主界面布局：模块显示/隐藏、拖动排序、工具入口开关、预设显示方式。
 *
 * 拖动只在右侧手柄上触发；列表固定行高、LazyColumn 稳定 key，
 * 拖动时只更新必要状态，落手后才持久化，避免每移动一像素都写盘。
 */
@Composable
fun HomeLayoutSettings(
    layout: HomeLayout,
    onLayoutChange: (HomeLayout) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val layoutState = remember { mutableStateOf(layout) }
    val onChange by rememberUpdatedState(onLayoutChange)
    val haptics = LocalHapticFeedback.current
    val rowStepPx = with(LocalDensity.current) { 80.dp.toPx() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    fun persist() {
        onChange(layoutState.value)
    }

    fun moveModule(from: Int, to: Int) {
        val list = layoutState.value.modules.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        layoutState.value = layoutState.value.copy(modules = list)
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                AppIcon(R.drawable.ic_arrow_left, "返回", size = 22.dp)
            }
            Text("主界面布局", style = T20, modifier = Modifier.weight(1f))
            Text(
                "恢复默认",
                style = T13.copy(color = Accent),
                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable {
                        val def = HomeLayout.default()
                        layoutState.value = def
                        persist()
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "hint") {
                Text(
                    "拖动右侧手柄调整顺序，开关控制显示。改动会立即保存。",
                    style = T11,
                    modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
                )
            }
            item(key = "modules-title") {
                Text("首页模块", style = T15.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 8.dp))
            }
            itemsIndexed(layoutState.value.modules, key = { _, m -> "module-${m.id}" }) { index, module ->
                val meta = moduleMeta(module.id)
                val isDragging = draggingId == module.id
                val rowModifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .graphicsLayer { translationY = if (isDragging) dragOffset else 0f }
                    .then(if (isDragging) Modifier else Modifier.animateItem())
                Row(
                    rowModifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconTile(meta.icon, 38)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(meta.title, style = T15, maxLines = 1)
                        Spacer(Modifier.height(2.dp))
                        Text(meta.subtitle, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(
                        checked = module.enabled,
                        onCheckedChange = { on ->
                            val list = layoutState.value.modules.toMutableList()
                            list[index] = module.copy(enabled = on)
                            layoutState.value = layoutState.value.copy(modules = list)
                            persist()
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnAccent, checkedTrackColor = Accent,
                            uncheckedThumbColor = TextLow, uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                    val handleModifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .pointerInput(module.id) {
                            detectDragGestures(
                                onDragStart = {
                                    draggingId = module.id
                                    dragOffset = 0f
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffset += amount.y
                                    val cur = layoutState.value.modules.indexOfFirst { it.id == draggingId }
                                    if (cur < 0) return@detectDragGestures
                                    if (dragOffset > rowStepPx / 2f && cur < layoutState.value.modules.lastIndex) {
                                        moveModule(cur, cur + 1)
                                        dragOffset -= rowStepPx
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        persist()
                                    } else if (dragOffset < -rowStepPx / 2f && cur > 0) {
                                        moveModule(cur, cur - 1)
                                        dragOffset += rowStepPx
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        persist()
                                    }
                                },
                                onDragEnd = {
                                    draggingId = null
                                    dragOffset = 0f
                                    persist()
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragCancel = {
                                    draggingId = null
                                    dragOffset = 0f
                                }
                            )
                        }
                    Box(handleModifier, contentAlignment = Alignment.Center) {
                        AppIcon(R.drawable.ic_grip_vertical, "拖动排序", tint = TextLow, size = 20.dp)
                    }
                }
            }

            item(key = "tools-title") {
                Text(
                    "工具入口",
                    style = T15.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(top = 14.dp)
                )
            }
            items(HomeLayout.TOOL_IDS, key = { "tool-$it" }) { id ->
                val meta = toolMeta(id)
                val enabled = id in layoutState.value.tools
                Row(
                    Modifier.fillMaxWidth().height(64.dp)
                        .clip(RoundedCornerShape(14.dp)).background(Surface)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconTile(meta.icon, 36)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(meta.title, style = T15, maxLines = 1)
                        Spacer(Modifier.height(1.dp))
                        Text(meta.subtitle, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { on ->
                            val tools = layoutState.value.tools.toMutableList()
                            if (on) { if (id !in tools) tools.add(id) } else tools.remove(id)
                            layoutState.value = layoutState.value.copy(tools = tools)
                            persist()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnAccent, checkedTrackColor = Accent,
                            uncheckedThumbColor = TextLow, uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                    Spacer(Modifier.width(12.dp))
                }
            }

            item(key = "presets-title") {
                Text(
                    "预设",
                    style = T15.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(top = 14.dp)
                )
            }
            item(key = "presets-show-all") {
                Row(
                    Modifier.fillMaxWidth().height(64.dp)
                        .clip(RoundedCornerShape(14.dp)).background(Surface)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconTile(R.drawable.ic_layout_list, 36)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("显示全部预设", style = T15, maxLines = 1)
                        Spacer(Modifier.height(1.dp))
                        Text(
                            if (layoutState.value.showAllPresets) "首页会显示全部预设" else "首页只显示常用预设",
                            style = T11,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Switch(
                        checked = layoutState.value.showAllPresets,
                        onCheckedChange = { on ->
                            layoutState.value = layoutState.value.copy(showAllPresets = on)
                            persist()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnAccent, checkedTrackColor = Accent,
                            uncheckedThumbColor = TextLow, uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                    Spacer(Modifier.width(12.dp))
                }
            }
        }
    }
}
