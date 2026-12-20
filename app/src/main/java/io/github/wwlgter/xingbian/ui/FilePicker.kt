package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.activity.compose.BackHandler
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.model.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val KIND_CHIPS = listOf(
    "全部" to null,
    "视频" to MediaFile.Kind.VIDEO,
    "音频" to MediaFile.Kind.AUDIO,
    "图片" to MediaFile.Kind.IMAGE
)

/**
 * 文件选择器。三层：
 *   搜索框 → 类型筛选 → 媒体库列表 / 文件夹浏览
 *
 * 默认给的是「全机媒体库」，不是目录树。用户想转就转，
 * 不该为了找一个 mp3 在二十层目录里翻。
 */
@Composable
fun FilePicker(
    onDone: (List<Item>) -> Unit,
    onCancel: () -> Unit
) {
    BackHandler { onCancel() }
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<MediaFile.Kind?>(null) }
    var mode by remember { mutableIntStateOf(0) }          // 0 = 媒体库，1 = 文件夹
    var picked by remember { mutableStateOf<Map<String, Item>>(emptyMap()) }
    var media by remember { mutableStateOf<List<MediaFile>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(kind, query) {
        loading = true
        media = withContext(Dispatchers.IO) {
            MediaRepo.query(ctx, kind, query.takeIf { it.isNotBlank() })
        }
        loading = false
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("取消", style = T13, modifier = Modifier.clickable { onCancel() }.padding(8.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                if (mode == 0) "选文件" else "浏览文件夹",
                style = T15, modifier = Modifier.weight(1f)
            )
            Text(
                if (mode == 0) "文件夹" else "媒体库",
                style = T13.copy(color = Violet),
                modifier = Modifier.clickable { mode = 1 - mode }.padding(8.dp)
            )
        }

        if (mode == 0) {
            // 搜索框
            Row(
                Modifier.fillMaxWidth().padding(16.dp, 10.dp, 16.dp, 6.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Surface)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIcon(R.drawable.ic_search, null, tint = TextLow, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("搜文件名", style = T13.copy(color = TextLow))
                    BasicTextField(
                        value = query, onValueChange = { query = it },
                        textStyle = TextStyle(fontSize = 15.sp, color = TextHi),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Box(Modifier.clickable { query = "" }.padding(4.dp)) {
                        AppIcon(R.drawable.ic_x, "清空", tint = TextLow, size = 16.dp)
                    }
                }
            }

            // 类型 chip
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KIND_CHIPS.forEach { (label, k) ->
                    val on = kind == k
                    Box(
                        Modifier.clip(RoundedCornerShape(18.dp))
                            .background(if (on) Violet else Surface2)
                            .clickable { kind = k }
                            .padding(horizontal = 15.dp, vertical = 7.dp)
                    ) {
                        Text(label, style = if (on) T13.copy(color = OnAccent) else T13)
                    }
                }
            }

            Text(
                when {
                    loading -> "正在读媒体库…"
                    media.isEmpty() && query.isNotBlank() -> "没找到「$query」"
                    media.isEmpty() -> "媒体库里没有这类文件，切到「文件夹」找找"
                    else -> "${media.size} 个文件"
                },
                style = T11, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
            )

            LazyColumn(Modifier.weight(1f)) {
                items(media, key = { it.path }) { m ->
                    val on = picked.containsKey(m.path)
                    MediaRow(m, on) {
                        if (on) {
                            picked = picked - m.path
                        } else {
                            val item = Item.ofFile(File(m.path))
                            // 把时长带过去，首页才能算「预计输出多大」
                            if (m.durationMs > 0) {
                                val meta = io.github.wwlgter.xingbian.model.MediaMeta()
                                meta.duration = m.durationMs / 1000.0
                                item.meta = meta
                            }
                            picked = picked + (m.path to item)
                        }
                    }
                }
            }
        } else {
            Box(Modifier.weight(1f)) { FolderBrowser(picked) { picked = it } }
        }

        // 底部
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (picked.isEmpty()) "点一下选中，可多选" else "已选 ${picked.size} 个",
                    style = T13
                )
                if (picked.isNotEmpty()) {
                    Text(size(picked.values.sumOf { it.size }), style = T11)
                }
            }
            Box(
                Modifier.clip(RoundedCornerShape(24.dp))
                    .background(if (picked.isEmpty()) Surface2 else Violet)
                    .clickable(enabled = picked.isNotEmpty()) { onDone(picked.values.toList()) }
                    .padding(horizontal = 28.dp, vertical = 13.dp)
            ) { Text("加入", style = T15.copy(color = if (picked.isEmpty()) TextLow else OnAccent)) }
        }
    }
}

// ---------------------------------------------------------------- 媒体行

@Composable
private fun MediaRow(m: MediaFile, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (on) Surface2 else Bg)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Thumb(m, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(m.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val bits = ArrayList<String>(3)
            if (m.durationMs > 0) bits.add(fmtDurShort(m.durationMs))
            bits.add(size(m.size))
            bits.add(m.ext.uppercase())
            Text(bits.joinToString(" · "), style = T11)
        }
        Box(
            Modifier.size(22.dp).clip(RoundedCornerShape(11.dp))
                .background(if (on) Violet else Line),
            contentAlignment = Alignment.Center
        ) { if (on) AppIcon(R.drawable.ic_check, null, tint = OnAccent, size = 14.dp) }
    }
}

@Composable
private fun Thumb(m: MediaFile, sizeDp: androidx.compose.ui.unit.Dp) {
    val ctx = LocalContext.current
    Box(
        Modifier.size(sizeDp).clip(RoundedCornerShape(10.dp)).background(Surface2),
        contentAlignment = Alignment.Center
    ) {
        when (m.kind) {
            MediaFile.Kind.VIDEO -> {
                AsyncImage(
                    model = ImageRequest.Builder(ctx)
                        .data(m.uri)
                        .videoFrameMillis(1000)
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                // 时长角标
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(3.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(fmtDurShort(m.durationMs), style = T11.copy(fontSize = 9.sp, color = Color.White))
                }
            }
            MediaFile.Kind.IMAGE -> {
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(m.uri).crossfade(true).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            MediaFile.Kind.AUDIO -> AudioThumb(m)
        }
    }
}

/** 音频：先试着读内嵌封面，读不到画一条静态波形占位。 */
@Composable
private fun AudioThumb(m: MediaFile) {
    val ctx = LocalContext.current
    val bmp by produceState<android.graphics.Bitmap?>(null, m.uri) {
        value = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 29) {
                runCatching { ctx.contentResolver.loadThumbnail(m.uri, Size(160, 160), null) }.getOrNull()
            } else null
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp!!.asImageBitmap(), contentDescription = null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
        )
    } else {
        // 没有封面就用一道波形条当占位，一眼能认出「这是音频」
        Row(
            Modifier.fillMaxSize().padding(9.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val heights = listOf(0.35f, 0.6f, 0.45f, 0.9f, 0.55f, 0.75f, 0.4f, 0.6f)
            heights.forEach { h ->
                Box(
                    Modifier.weight(1f).fillMaxHeight(h)
                        .clip(RoundedCornerShape(1.dp)).background(Violet.copy(alpha = 0.55f))
                )
            }
        }
    }
}

private fun fmtDurShort(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

// ---------------------------------------------------------------- 文件夹视图

@Composable
private fun FolderBrowser(picked: Map<String, Item>, setPicked: (Map<String, Item>) -> Unit) {
    var dir by remember {
        mutableStateOf(
            File("/sdcard/Download").takeIf { it.isDirectory }
                ?: Fs.roots().firstOrNull() ?: File("/sdcard")
        )
    }
    var query by remember { mutableStateOf("") }

    val entries = remember(dir, query) {
        val all = runCatching {
            Fs.list(dir, false, true).filter { it.name !in SYSTEM_DIRS }
        }.getOrDefault(emptyList())
        if (query.isBlank()) all
        else all.filter { it.name.contains(query, ignoreCase = true) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp, 10.dp, 16.dp, 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (dir.parentFile != null) {
                Text("‹ 上一级", style = T13, modifier = Modifier
                    .clickable { dir.parentFile?.let { if (it.canRead()) dir = it } }
                    .padding(6.dp))
            }
            Text(
                dir.name.ifBlank { dir.path }, style = T13,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("下载" to "/sdcard/Download", "相册" to "/sdcard/DCIM", "音乐" to "/sdcard/Music")
                .forEach { (n, p) ->
                    val f = File(p)
                    if (f.isDirectory) {
                        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Surface2)
                            .clickable { dir = f }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(n, style = T11)
                        }
                    }
                }
        }
        Text(dir.absolutePath, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))

        LazyColumn(Modifier.weight(1f)) {
            items(entries, key = { it.path() }) { it ->
                val on = picked.containsKey(it.path())
                Row(
                    Modifier.fillMaxWidth().background(if (on) Surface2 else Bg)
                        .clickable {
                            if (it.isDir) {
                                it.file?.let { f -> if (f.canRead()) dir = f }
                            } else {
                                setPicked(if (on) picked - it.path() else picked + (it.path() to it))
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Surface2),
                        contentAlignment = Alignment.Center
                    ) { Text(if (it.isDir) "📁" else kindIcon(it.ext()), style = T13) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (it.isDir) "文件夹" else "${size(it.size)} · ${it.ext().uppercase()}",
                            style = T11
                        )
                    }
                    if (!it.isDir) {
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(11.dp))
                                .background(if (on) Violet else Line),
                            contentAlignment = Alignment.Center
                        ) { if (on) AppIcon(R.drawable.ic_check, null, tint = OnAccent, size = 14.dp) }
                    }
                }
            }
        }
    }
}

/** 这些目录是系统/应用私有的，用户在这儿翻只会浪费时间。 */
private val SYSTEM_DIRS = setOf(
    "data", "obb", "Android", ".trash", "miui", "Huawei", "EMUI",
    "Lost.Dir", "backups", "aray", "apminsight", "booster"
)

private fun kindIcon(ext: String): String = when (ext.lowercase()) {
    "mp4", "mkv", "mov", "avi", "webm", "flv", "ts", "m4v", "3gp" -> "🎬"
    "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "ape" -> "🎵"
    "jpg", "jpeg", "png", "bmp", "webp", "tif", "tiff", "gif" -> "🖼"
    else -> "📄"
}
