package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 一套暖白 / 石墨黑的中性色。界面不用彩色装饰，语义色只留给成功 / 错误。 */
data class XingColors(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val textHi: Color,
    val textMid: Color,
    val textLow: Color,
    val accent: Color,
    val onAccent: Color,
    val ok: Color,
    val bad: Color,
    val scrim: Color
)

/** 浅色：暖纸白底 + 石墨黑字。 */
private val LightColors = XingColors(
    bg = Color(0xFFF5F2EB),
    surface = Color(0xFFFBFAF6),
    surface2 = Color(0xFFEDE8DE),
    line = Color(0xFFDCD5C8),
    textHi = Color(0xFF1C1C1A),
    textMid = Color(0xFF5E5B53),
    textLow = Color(0xFF8B867B),
    accent = Color(0xFF1C1C1A),
    onAccent = Color(0xFFF7F4ED),
    ok = Color(0xFF2E7D5B),
    bad = Color(0xFFB3261E),
    scrim = Color(0x99000000)
)

/** 深色：石墨黑底 + 暖白字。 */
private val DarkColors = XingColors(
    bg = Color(0xFF0F0F10),
    surface = Color(0xFF18181A),
    surface2 = Color(0xFF232326),
    line = Color(0xFF303035),
    textHi = Color(0xFFF2EFE8),
    textMid = Color(0xFFB5B0A6),
    textLow = Color(0xFF7F7B72),
    accent = Color(0xFFF2EFE8),
    onAccent = Color(0xFF121213),
    ok = Color(0xFF6FBF9A),
    bad = Color(0xFFFF8A80),
    scrim = Color(0xCC000000)
)

val LocalXingColors = staticCompositionLocalOf { LightColors }

@Composable
fun XingTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            secondary = colors.textMid, onSecondary = colors.onAccent,
            background = colors.bg, onBackground = colors.textHi,
            surface = colors.surface, onSurface = colors.textHi,
            surfaceVariant = colors.surface2, onSurfaceVariant = colors.textMid,
            outline = colors.line, error = colors.bad, onError = colors.onAccent
        )
    } else {
        lightColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            secondary = colors.textMid, onSecondary = colors.onAccent,
            background = colors.bg, onBackground = colors.textHi,
            surface = colors.surface, onSurface = colors.textHi,
            surfaceVariant = colors.surface2, onSurfaceVariant = colors.textMid,
            outline = colors.line, error = colors.bad, onError = colors.onAccent
        )
    }
    CompositionLocalProvider(LocalXingColors provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

val Bg: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.bg
val Surface: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.surface
val Surface2: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.surface2
val Line: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.line
val TextHi: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.textHi
val TextMid: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.textMid
val TextLow: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.textLow
val Accent: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.accent
val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.onAccent
val Ok: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.ok
val Bad: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.bad
val Scrim: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.scrim

// 兼容旧调用点：不再是紫 / 青，映射到单色体系的墨色和次级文字。
val Violet: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.accent
val Cyan: Color @Composable @ReadOnlyComposable get() = LocalXingColors.current.textMid

// 字号：基础 14sp 上下，最小 12sp；标题用半粗。
val T28: TextStyle @Composable @ReadOnlyComposable
    get() = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = TextHi, lineHeight = 32.sp, letterSpacing = (-0.2).sp)
val T20: TextStyle @Composable @ReadOnlyComposable
    get() = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextHi, lineHeight = 26.sp)
val T15: TextStyle @Composable @ReadOnlyComposable
    get() = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextHi, lineHeight = 20.sp)
val T13: TextStyle @Composable @ReadOnlyComposable
    get() = TextStyle(fontSize = 13.sp, color = TextMid, lineHeight = 18.sp)
val T11: TextStyle @Composable @ReadOnlyComposable
    get() = TextStyle(fontSize = 12.sp, color = TextLow, lineHeight = 16.sp)
