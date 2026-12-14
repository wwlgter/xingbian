package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.model.Item

private val SURROUND_NAMES = listOf("关", "轻微", "加宽", "很宽")

@Composable
fun HomeScreen(
    picked: List<Item>,
    preset: Presets.Preset,
    surround: Int,
    busy: Boolean,
    onPick: () -> Unit,
    onRemove: (Item) -> Unit,
    onOpenPreset: () -> Unit,
    onSurround: (Int) -> Unit,
    onStart: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp)) {
            Spacer(Modifier.height(18.dp))
            Text("形变", style = T28)
            Spacer(Modifier.height(16.dp))

            if (picked.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().height(220.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Surface)
                        .border(1.dp, Line, RoundedCornerShape(20.dp))
                        .clickable { onPick() },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("＋", style = T28, color = Violet)
                        Spacer(Modifier.height(8.dp))
                        Text("选文件", style = T15)
                        Spacer(Modifier.height(4.dp))
                        Text("视频 · 音频 · 图片", style = T11)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(picked, key = { it.path() }) { it ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp)
                                .clip(RoundedCornerShape(12.dp)).background(Surface)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(it.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${size(it.size)} · ${it.ext().uppercase()}", style = T11)
                            }
                            Text("移除", style = T11, color = TextLow,
                                modifier = Modifier.clickable { onRemove(it) }.padding(6.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("继续加文件", style = T13, color = Violet,
                    modifier = Modifier.clickable { onPick() }.padding(vertical = 6.dp))
            }

            Spacer(Modifier.height(16.dp))

            // 输出
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface)
                    .clickable { onOpenPreset() }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("输出", style = T11)
                    Spacer(Modifier.height(2.dp))
                    Text(preset.name, style = T15)
                }
                Text("›", style = T20, color = TextLow)
            }

            Spacer(Modifier.height(10.dp))

            // 空间感
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("空间感", style = T13, modifier = Modifier.width(58.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SURROUND_NAMES.forEachIndexed { i, n ->
                        val on = i == surround
                        Box(
                            Modifier.clip(RoundedCornerShape(16.dp))
                                .background(if (on) Violet else Surface2)
                                .clickable { onSurround(i) }
                                .padding(horizontal = 13.dp, vertical = 7.dp)
                        ) { Text(n, style = if (on) T13.copy(color = androidx.compose.ui.graphics.Color.White) else T13) }
                    }
                }
            }
        }

        // 底部主按钮
        val idle = picked.isEmpty() || busy
        val btnBrush: Brush = if (idle) Brush.horizontalGradient(listOf(Surface2, Surface2))
                              else Brush.horizontalGradient(listOf(Violet, Cyan))
        Box(Modifier.fillMaxWidth().padding(18.dp)) {
            Box(
                Modifier.fillMaxWidth().height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(btnBrush)
                    .clickable(enabled = !idle) { onStart() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        busy -> "转换中…"
                        picked.isEmpty() -> "选文件后开始"
                        else -> "开始转换（${picked.size} 个）"
                    },
                    style = T15.copy(color = if (picked.isEmpty() || busy) TextLow else androidx.compose.ui.graphics.Color(0xFF0C0A18))
                )
            }
        }
    }
}
