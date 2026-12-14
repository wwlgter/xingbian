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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.engine.Presets

private val GROUPS = listOf(
    "音频" to listOf("asmr-voice", "asmr-surround", "asmr-wide", "asmr-binaural", "podcast", "music-hifi", "audiobook", "ringtone", "lossless-wav"),
    "视频" to listOf("video-mp4-1080p", "video-mp4-720p", "video-copy-remux"),
    "图片" to listOf("image-jpg", "image-webp")
)

@Composable
fun PresetSheet(
    current: Presets.Preset,
    onPick: (Presets.Preset) -> Unit,
    onClose: () -> Unit
) {
    Column(
        Modifier.fillMaxHeight(0.82f).fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(Surface)
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(38.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Line))
        }
        Text("选输出格式", style = T20, modifier = Modifier.padding(20.dp, 14.dp, 20.dp, 6.dp))

        LazyColumn(Modifier.weight(1f)) {
            GROUPS.forEach { (title, ids) ->
                item { Text(title, style = T11, modifier = Modifier.padding(20.dp, 14.dp, 20.dp, 6.dp)) }
                items(ids.mapNotNull { Presets.byId(it) }, key = { it.id }) { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(p) }
                            .padding(horizontal = 20.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = T15)
                            Text(p.desc, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (p.id == current.id) Text("✓", style = T15, color = Violet)
                    }
                }
            }
        }

        Box(
            Modifier.fillMaxWidth().clickable { onClose() }.padding(20.dp),
            contentAlignment = Alignment.Center
        ) { Text("收起", style = T13) }
    }
}
