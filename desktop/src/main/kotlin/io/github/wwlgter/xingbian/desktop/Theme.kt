package io.github.wwlgter.xingbian.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 和手机端完全一致的配色，两个平台看起来是同一个产品
val Bg       = Color(0xFF0C0A18)
val Surface  = Color(0xFF15122A)
val Surface2 = Color(0xFF1D1936)
val Line     = Color(0xFF262142)
val TextHi   = Color(0xFFEDEBF5)
val TextMid  = Color(0xFFA9A4C0)
val TextLow  = Color(0xFF6F6B85)
val Violet   = Color(0xFF8A68FF)
val Cyan     = Color(0xFF30E2D6)
val Ok       = Color(0xFF3FD08A)
val Bad      = Color(0xFFFF6B6B)

private val scheme = darkColorScheme(
    primary = Violet, secondary = Cyan,
    background = Bg, surface = Surface,
    onPrimary = Color.White, onBackground = TextHi, onSurface = TextHi
)

@Composable
fun XingTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

val T28 = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TextHi)
val T20 = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextHi)
val T15 = TextStyle(fontSize = 15.sp, color = TextHi)
val T13 = TextStyle(fontSize = 13.sp, color = TextMid)
val T11 = TextStyle(fontSize = 11.sp, color = TextLow)

fun fmtSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format("%.0f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / 1048576.0)
    else -> String.format("%.2f GB", bytes / 1073741824.0)
}

fun fmtDur(ms: Long): String {
    val s = ms / 1000
    return if (s < 60) "${s} 秒" else "${s / 60} 分 ${s % 60} 秒"
}
