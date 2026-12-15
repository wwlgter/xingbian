package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wwlgter.xingbian.model.Item

/**
 * 编辑入口：音频编辑是重点，视频编辑做全。
 * 选过的文件直接列出来，点一下进编辑器；没选过就从文件里选。
 */
@Composable
fun EditorHub(
    picked: List<Item>,
    onPickFile: () -> Unit,
    onEdit: (Item) -> Unit
) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp)) {
            Text("形变", style = T11.copy(letterSpacing = 3.sp, color = TextLow))
            Spacer(Modifier.height(6.dp))
            Text("编辑器", style = T28)
            Spacer(Modifier.height(4.dp))
            Text("音频、视频都能在这里改", style = T13)
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(Surface)
                    .clickable { onPickFile() }
                    .padding(16.dp)
            ) {
                Text("音频编辑器", style = T15.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(4.dp))
                Text("波形剪辑 · 多轨 · 3D", style = T11, maxLines = 1)
            }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(Surface)
                    .clickable { onPickFile() }
                    .padding(16.dp)
            ) {
                Text("视频编辑器", style = T15.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(4.dp))
                Text("无损裁剪 · 画面 · 帧率", style = T11, maxLines = 1)
            }
        }

        if (picked.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp).clip(RoundedCornerShape(16.dp))
                    .background(Surface).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("还没有文件", style = T15)
                Spacer(Modifier.height(6.dp))
                Text("先选一个音频或视频，就能开始编辑", style = T11)
                Spacer(Modifier.height(14.dp))
                Text(
                    "选择文件",
                    style = T15.copy(color = OnAccent, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.clip(RoundedCornerShape(22.dp))
                        .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
                        .clickable { onPickFile() }
                        .padding(horizontal = 26.dp, vertical = 11.dp)
                )
            }
        } else {
            Text(
                "点一个文件开始编辑",
                style = T11, modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 4.dp)
            )
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                items(picked) { it ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Surface)
                            .clickable { onEdit(it) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FileThumb(path = it.path(), ext = it.ext(), size = 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(it.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                (if (it.kind() == Item.Kind.VIDEO) "视频" else if (it.kind() == Item.Kind.AUDIO) "音频" else "图片")
                                        + " · " + it.ext().uppercase(),
                                style = T11
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("编辑", style = T13.copy(color = Accent))
                            AppIcon(R.drawable.ic_chevron_right, null, tint = Accent, size = 16.dp)
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Line, RoundedCornerShape(12.dp))
                            .clickable { onPickFile() }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(R.drawable.ic_plus, null, tint = Accent, size = 16.dp)
                            Spacer(Modifier.width(4.dp))
                            Text("再加几个", style = T13.copy(color = Accent))
                        }
                    }
                }
            }
        }
    }
}
