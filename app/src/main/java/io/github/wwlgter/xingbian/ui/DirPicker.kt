package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.core.Fs
import java.io.File

/** 选一个文件夹当输出目录。 */
@Composable
fun DirPicker(start: File, onDone: (File) -> Unit, onCancel: () -> Unit) {
    BackHandler { onCancel() }
    var dir by remember { mutableStateOf(if (start.isDirectory) start else File("/sdcard")) }
    val subs = remember(dir) {
        (dir.listFiles() ?: emptyArray())
            .filter { it.isDirectory && !it.name.startsWith(".") && it.canRead() }
            .sortedBy { it.name.lowercase() }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("取消", style = T13, modifier = Modifier.clickable { onCancel() }.padding(8.dp))
            Text("选文件夹", style = T15, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            if (dir.parentFile != null) {
                Text("上一级", style = T13, modifier = Modifier.clickable {
                    dir.parentFile?.let { if (it.canRead()) dir = it }
                }.padding(8.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("下载" to "/sdcard/Download", "音乐" to "/sdcard/Music", "根目录" to "/sdcard").forEach { (n, p) ->
                val f = File(p)
                if (f.isDirectory) {
                    Box(Modifier.clip(RoundedCornerShape(20.dp)).background(Surface2)
                        .clickable { dir = f }.padding(horizontal = 14.dp, vertical = 7.dp)) {
                        Text(n, style = T13)
                    }
                }
            }
        }
        Text(dir.absolutePath, style = T11, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)

        LazyColumn(Modifier.weight(1f)) {
            items(subs, key = { it.absolutePath }) { f ->
                Row(
                    Modifier.fillMaxWidth().clickable { dir = f }.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${f.name} /", style = T15, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AppIcon(R.drawable.ic_chevron_right, null, tint = TextLow, size = 18.dp)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().background(Surface).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("存到这里", style = T11)
                Text(dir.name.ifBlank { dir.path }, style = T13, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.clip(RoundedCornerShape(24.dp)).background(Accent)
                    .clickable { onDone(dir) }.padding(horizontal = 26.dp, vertical = 12.dp)
            ) { Text("确定", style = T15.copy(color = OnAccent)) }
        }
    }
}
