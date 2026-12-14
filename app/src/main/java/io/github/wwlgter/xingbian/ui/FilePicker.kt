package io.github.wwlgter.xingbian.ui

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
import io.github.wwlgter.xingbian.model.Item
import java.io.File

@Composable
fun FilePicker(
    onDone: (List<Item>) -> Unit,
    onCancel: () -> Unit
) {
    var dir by remember { mutableStateOf(File("/sdcard/Download").takeIf { it.isDirectory } ?: Fs.roots().firstOrNull() ?: File("/sdcard")) }
    var picked by remember { mutableStateOf<Map<String, Item>>(emptyMap()) }
    var showHidden by remember { mutableStateOf(false) }
    var hideSmall by remember { mutableStateOf(true) }

    val entries = remember(dir, showHidden, hideSmall) {
        runCatching { Fs.list(dir, showHidden, hideSmall) }.getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("取消", style = T13, modifier = Modifier.clickable { onCancel() }.padding(8.dp))
            Text(
                dir.name.ifBlank { dir.path },
                style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
            )
            if (dir.parentFile != null) {
                Text("上一级", style = T13, modifier = Modifier.clickable {
                    dir.parentFile?.let { if (it.canRead()) dir = it }
                }.padding(8.dp))
            }
        }

        // 常用位置
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("下载" to "/sdcard/Download", "相册" to "/sdcard/DCIM", "音乐" to "/sdcard/Music").forEach { (n, p) ->
                val f = File(p)
                if (f.isDirectory) Pill(n) { dir = f }
            }
        }

        Text(
            dir.absolutePath, style = T11,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(entries, key = { it.path() }) { it ->
                RowItem(it, picked.containsKey(it.path())) {
                    if (it.isDir) {
                        if (it.file?.canRead() == true) dir = it.file
                    } else {
                        picked = if (picked.containsKey(it.path())) picked - it.path()
                        else picked + (it.path() to it)
                    }
                }
            }
        }

        // 底部
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (picked.isEmpty()) "点一下选中，可多选" else "已选 ${picked.size} 个 · ${size(picked.values.sumOf { it.size })}",
                style = T13, modifier = Modifier.weight(1f)
            )
            Box(
                Modifier.clip(RoundedCornerShape(24.dp)).background(if (picked.isEmpty()) Surface2 else Violet)
                    .clickable(enabled = picked.isNotEmpty()) { onDone(picked.values.toList()) }
                    .padding(horizontal = 26.dp, vertical = 12.dp)
            ) { Text("加入", style = T15) }
        }
    }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(20.dp)).background(Surface2)
            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 7.dp)
    ) { Text(text, style = T13) }
}

@Composable
private fun RowItem(it: Item, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (on) Surface2 else Bg)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(20.dp).clip(RoundedCornerShape(6.dp))
                .background(if (on) Violet else Line),
            contentAlignment = Alignment.Center
        ) { if (on) Text("✓", style = T11) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (it.isDir) "${it.name} /" else it.name,
                style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            val sub = if (it.isDir) "文件夹" else "${size(it.size)} · ${it.ext().ifBlank { "?" }.uppercase()}"
            Text(sub, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
