package io.github.wwlgter.xingbian

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg     = Color(0xFF0C0A18)
private val Violet = Color(0xFF8A68FF)
private val Cyan   = Color(0xFF30E2D6)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Violet, secondary = Cyan)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { Shell() }
            }
        }
    }
}

@Composable
private fun Shell() {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "形变",
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
            color = Color.Transparent,
            style = MaterialTheme.typography.displayMedium.copy(
                brush = Brush.linearGradient(listOf(Violet, Cyan))
            )
        )
        Spacer(Modifier.height(10.dp))
        Text("管道验证包", color = Color(0xFF8E8AA6), fontSize = 14.sp)
        Spacer(Modifier.height(28.dp))
        Box(
            Modifier.fillMaxWidth().height(1.dp)
                .background(Brush.horizontalGradient(listOf(Violet, Cyan)))
        )
        Spacer(Modifier.height(28.dp))
        Info("版本", "0.1.0")
        Info("构建", "GitHub Actions")
        Info("设备", "${Build.MANUFACTURER} ${Build.MODEL}")
        Info("Android", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        Info("ABI", Build.SUPPORTED_ABIS.firstOrNull() ?: "?")
    }
}

@Composable
private fun Info(k: String, v: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(k, color = Color(0xFF6F6B85), fontSize = 13.sp)
        Text(v, color = Color(0xFFD8D5E6), fontSize = 13.sp)
    }
}
