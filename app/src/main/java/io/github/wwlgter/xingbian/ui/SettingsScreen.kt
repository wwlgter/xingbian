package io.github.wwlgter.xingbian.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.core.Prefs

@Composable
fun SettingsScreen(onPickDir: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var outDir by remember { mutableStateOf(prefs.outDir()) }
    var overwrite by remember { mutableStateOf(prefs.b(Prefs.K_OVERWRITE, false)) }
    var keepAwake by remember { mutableStateOf(prefs.keepAwake()) }
    var showHidden by remember { mutableStateOf(prefs.showHidden()) }
    var hideSmall by remember { mutableStateOf(prefs.hideSmall()) }
    var stripMeta by remember { mutableStateOf(prefs.stripMeta()) }

    Column(Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())) {
        Text("设置", style = T28, modifier = Modifier.padding(20.dp, 18.dp, 20.dp, 10.dp))

        Section("输出")
        Card {
            Row(
                Modifier.fillMaxWidth().clickable { onPickDir() }.padding(16.dp, 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("存到哪", style = T15)
                    Spacer(Modifier.height(2.dp))
                    Text(outDir, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("选文件夹 ›", style = T13, color = Violet)
            }
            Divider()
            SwitchRow("同名直接覆盖", overwrite) {
                overwrite = it; prefs.put(Prefs.K_OVERWRITE, it)
            }
        }

        Section("转换时")
        Card {
            SwitchRow("屏幕常亮", keepAwake) {
                keepAwake = it; prefs.put(Prefs.K_KEEP_AWAKE, it)
            }
            Divider()
            SwitchRow("清掉拍摄信息", stripMeta) {
                stripMeta = it; prefs.put(Prefs.K_STRIP_META, it)
            }
        }

        Section("选文件")
        Card {
            SwitchRow("显示隐藏文件", showHidden) {
                showHidden = it; prefs.put(Prefs.K_SHOW_HIDDEN, it)
            }
            Divider()
            SwitchRow("隐藏 8KB 以下的小文件", hideSmall) {
                hideSmall = it; prefs.put(Prefs.K_HIDE_SMALL, it)
            }
        }

        Section("关于")
        Card {
            Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("版本", style = T15, modifier = Modifier.weight(1f))
                Text(versionName(ctx), style = T13)
            }
            Divider()
            Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("开源许可", style = T15, modifier = Modifier.weight(1f))
                Text("GPL-3.0", style = T13)
            }
            Divider()
            Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("3D 声音数据", style = T15, modifier = Modifier.weight(1f))
                Text("SADIE II · Apache-2.0", style = T13)
            }
        }
        Spacer(Modifier.height(28.dp))
    }

    // 目录变了要回写
    LaunchedEffect(outDir) {
        if (outDir != prefs.outDir()) prefs.put(Prefs.K_OUT_DIR, outDir)
    }
}

private fun versionName(ctx: Context): String = try {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
} catch (e: Exception) { "?" }

@Composable
private fun Section(title: String) {
    Text(title, style = T11, modifier = Modifier.padding(20.dp, 18.dp, 20.dp, 8.dp))
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth()
            .clip(RoundedCornerShape(14.dp)).background(Surface),
        content = content
    )
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(Line))
}

@Composable
private fun SwitchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = T15, modifier = Modifier.weight(1f))
        Switch(
            checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0C0A18), checkedTrackColor = Violet,
                uncheckedThumbColor = TextLow, uncheckedTrackColor = Surface2
            )
        )
    }
}
