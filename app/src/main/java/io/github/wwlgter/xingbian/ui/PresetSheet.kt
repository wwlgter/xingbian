package io.github.wwlgter.xingbian.ui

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wwlgter.xingbian.engine.Presets

private val GROUPS = listOf(
    Triple("音频", "日常最常用", listOf(
        "asmr-voice", "asmr-surround", "asmr-wide", "asmr-binaural",
        "podcast", "music-hifi", "audiobook", "ringtone", "lossless-wav"
    )),
    Triple("视频", "会重新编码画面", listOf("video-mp4-1080p", "video-mp4-720p", "video-copy-remux")),
    Triple("图片", "只处理画面", listOf("image-jpg", "image-png"))
)

@Composable
fun PresetSheet(
    current: Presets.Preset,
    onPick: (Presets.Preset) -> Unit,
    onClose: () -> Unit
) {
    Column(
        Modifier.fillMaxHeight(0.86f).fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(Surface)
    ) {
        // 抓手
        Box(Modifier.fillMaxWidth().padding(top = 11.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Line))
        }
        Row(
            Modifier.fillMaxWidth().padding(22.dp, 16.dp, 22.dp, 4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Text("选输出格式", style = T20.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
            Text("${Presets.all().size} 种", style = T11)
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 14.dp)) {
            GROUPS.forEach { (title, sub, ids) ->
                item { GroupHeader(title, sub) }
                items(ids.mapNotNull { Presets.byId(it) }, key = { it.id }) { p ->
                    val on = p.id == current.id
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (on) Brush.horizontalGradient(
                                listOf(Violet.copy(alpha = 0.18f), Cyan.copy(alpha = 0.08f))
                            ) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
                            .clickable { onPick(p) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 选中：左侧一根亮条 + 打勾
                        Box(
                            Modifier.width(3.dp).height(30.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (on) Violet else Color.Transparent)
                        )
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                p.name,
                                style = if (on) T15.copy(fontWeight = FontWeight.SemiBold) else T15
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(p.desc, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (on) {
                            Text("✓", style = T15.copy(color = Violet, fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }
        }

        Box(
            Modifier.fillMaxWidth().clickable { onClose() }.padding(18.dp),
            contentAlignment = Alignment.Center
        ) { Text("收起", style = T13) }
    }
}

@Composable
private fun GroupHeader(title: String, sub: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 26.dp, end = 26.dp, top = 18.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = T13.copy(color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 12.sp))
        Spacer(Modifier.width(8.dp))
        Text(sub, style = T11.copy(fontSize = 10.sp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Line.copy(alpha = 0.6f)))
    }
}
