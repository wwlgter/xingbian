package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.core.Prefs

@Composable
fun SettingsScreen(
    themeMode: Int,
    onThemeMode: (Int) -> Unit,
    onPickDir: () -> Unit,
    onOpenLayout: () -> Unit
) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var outDir by remember { mutableStateOf(prefs.outDir()) }
    var overwrite by remember { mutableStateOf(prefs.b(Prefs.K_OVERWRITE, false)) }
    var keepAwake by remember { mutableStateOf(prefs.keepAwake()) }
    var showHidden by remember { mutableStateOf(prefs.showHidden()) }
    var hideSmall by remember { mutableStateOf(prefs.hideSmall()) }
    var stripMeta by remember { mutableStateOf(prefs.stripMeta()) }
    var denoise by remember { mutableStateOf(prefs.denoise()) }
    var denoiseNr by remember { mutableIntStateOf(prefs.denoiseNr()) }
    var loudnorm by remember { mutableStateOf(prefs.loudnorm()) }
    var lufs by remember { mutableIntStateOf(prefs.lufs()) }
    var peak by remember { mutableStateOf(prefs.peak()) }

    Column(Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())) {
        Text("设置", style = T28, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp))

        Section("外观")
        SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("主题", style = T15.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(3.dp))
                Text("默认跟随系统。浅色是暖白，深色是石墨黑。", style = T11)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeChoice("跟随系统", R.drawable.ic_monitor, themeMode == 0, Modifier.weight(1f)) { onThemeMode(0) }
                    ThemeChoice("暖白", R.drawable.ic_sun, themeMode == 1, Modifier.weight(1f)) { onThemeMode(1) }
                    ThemeChoice("石墨黑", R.drawable.ic_moon, themeMode == 2, Modifier.weight(1f)) { onThemeMode(2) }
                }
            }
        }

        Section("主界面")
        SurfaceCard(Modifier.padding(horizontal = 16.dp), onClick = onOpenLayout) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(R.drawable.ic_layout_grid, 38)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("主界面布局", style = T15)
                    Spacer(Modifier.height(2.dp))
                    Text("模块顺序、显示开关、工具入口、预设显示", style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AppIcon(R.drawable.ic_chevron_right, null, tint = TextLow, size = 18.dp)
            }
        }

        Section("输出")
        SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { onPickDir() }.padding(16.dp, 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("存到哪", style = T15)
                    Spacer(Modifier.height(2.dp))
                    Text(outDir, style = T11, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AppIcon(R.drawable.ic_chevron_right, null, tint = TextLow, size = 18.dp)
            }
            Divider()
            SwitchRow("同名直接覆盖", overwrite) {
                overwrite = it; prefs.put(Prefs.K_OVERWRITE, it)
            }
        }

        Section("转换时")
        SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
            SwitchRow("屏幕常亮", keepAwake) {
                keepAwake = it; prefs.put(Prefs.K_KEEP_AWAKE, it)
            }
            Divider()
            SwitchRow("清掉拍摄信息", stripMeta) {
                stripMeta = it; prefs.put(Prefs.K_STRIP_META, it)
            }
        }

        Section("音质与试听")
        SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
            SwitchRow("试听也降噪", denoise) {
                denoise = it; prefs.put(Prefs.K_DENOISE, it)
            }
            Divider()
            Column(Modifier.padding(16.dp, 10.dp)) {
                Text("降噪强度（越小越保守）", style = T15)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(12 to "轻", 30 to "中", 50 to "强", 70 to "很强").forEach { (v, label) ->
                        MiniChoice("$label $v", denoiseNr == v) {
                            denoiseNr = v; prefs.put(Prefs.K_DENOISE_NR, v)
                        }
                    }
                }
            }
            Divider()
            SwitchRow("试听也做响度归一", loudnorm) {
                loudnorm = it; prefs.put(Prefs.K_LOUDNORM, it)
            }
            Divider()
            Column(Modifier.padding(16.dp, 10.dp)) {
                Text("响度目标", style = T15)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-14, -16, -18, -23).forEach { v ->
                        MiniChoice("$v LUFS", lufs == v) {
                            lufs = v; prefs.put(Prefs.K_LUFS, v)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("真峰值上限", style = T15)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-1.0, -1.5, -2.0).forEach { v ->
                        MiniChoice("%.1f dBTP".format(v), kotlin.math.abs(peak - v) < 0.01) {
                            peak = v; prefs.put(Prefs.K_PEAK, v.toString())
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("降噪/响度会改变底噪与响度；关掉可跳过准备阶段处理，更快。", style = T11)
            }
        }

        Section("选文件")
        SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
            SwitchRow("显示隐藏文件", showHidden) {
                showHidden = it; prefs.put(Prefs.K_SHOW_HIDDEN, it)
            }
            Divider()
            SwitchRow("隐藏 8KB 以下的小文件", hideSmall) {
                hideSmall = it; prefs.put(Prefs.K_HIDE_SMALL, it)
            }
        }

        Section("关于")
        SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
            InfoRow("版本", versionName(ctx))
            Divider()
            InfoRow("开源许可", "GPL-3.0")
            Divider()
            InfoRow("图标", "Lucide · ISC")
            Divider()
            InfoRow("3D 声音数据", "SADIE II · Apache-2.0")
            Divider()
            InfoRow("3D 头模", "Lee Perry-Smith · CC BY 3.0")
        }
        Spacer(Modifier.height(28.dp))
    }

    LaunchedEffect(outDir) {
        if (outDir != prefs.outDir()) prefs.put(Prefs.K_OUT_DIR, outDir)
    }
}

@Composable
private fun ThemeChoice(label: String, icon: Int, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) Accent else Surface2)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AppIcon(icon, null, tint = if (selected) OnAccent else TextMid, size = 18.dp)
        Spacer(Modifier.height(5.dp))
        Text(label, style = T11.copy(color = if (selected) OnAccent else TextMid, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal))
    }
}

private fun versionName(ctx: Context): String = try {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
} catch (e: Exception) { "?" }

@Composable
private fun Section(title: String) {
    Text(title, style = T11, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
private fun InfoRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = T15, modifier = Modifier.weight(1f))
        Text(value, style = T13)
    }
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
                checkedThumbColor = OnAccent, checkedTrackColor = Accent,
                uncheckedThumbColor = TextLow, uncheckedTrackColor = Surface2,
                uncheckedBorderColor = Line
            )
        )
    }
}

@Composable
private fun MiniChoice(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = T13.copy(color = if (on) OnAccent else TextMid),
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (on) Accent else Surface2)
            .border(1.dp, if (on) Accent else Line, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp)
    )
}
