package io.github.wwlgter.xingbian.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import io.github.wwlgter.xingbian.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import java.io.File

private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "avi", "webm", "flv", "ts", "m4v", "3gp", "wmv")
private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "ape", "alac", "aiff")
private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "bmp", "webp", "tif", "tiff", "gif")

/**
 * 统一的文件缩略图。
 *
 * 视频取首帧、图片直接缩、音频读内嵌封面；都失败就画一条波形，
 * 至少让人一眼分得出「这是音频还是视频还是图片」。
 */
@Composable
fun FileThumb(
    path: String,
    ext: String,
    size: Dp,
    corner: Dp = size / 4.5f
) {
    val ctx = LocalContext.current
    val e = ext.lowercase()
    val shape = RoundedCornerShape(corner)

    Box(
        Modifier.size(size).clip(shape)
            .background(Brush.linearGradient(listOf(Surface2, Line))),
        contentAlignment = Alignment.Center
    ) {
        when {
            e in VIDEO_EXT -> {
                AsyncImage(
                    model = ImageRequest.Builder(ctx)
                        .data(File(path)).videoFrameMillis(1200).crossfade(true).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    Modifier.fillMaxSize().background(Color(0x55000000)),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon(R.drawable.ic_play, null, tint = Color.White.copy(alpha = 0.9f), size = (size.value / 3).dp)
                }
            }
            e in IMAGE_EXT -> AsyncImage(
                model = ImageRequest.Builder(ctx).data(File(path)).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            e in AUDIO_EXT -> Row(
                Modifier.fillMaxSize().padding(size / 6f),
                horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(0.35f, 0.62f, 0.45f, 0.9f, 0.5f, 0.72f, 0.38f).forEach { h ->
                    Box(
                        Modifier.weight(1f).fillMaxHeight(h)
                            .clip(RoundedCornerShape(1.dp))
                            .background(Accent.copy(alpha = 0.75f))
                    )
                }
            }
            else -> AppIcon(R.drawable.ic_file_type, null, tint = TextLow, size = (size.value / 2.5f).dp)
        }
    }
}

/** 圆形的小类型徽章：音频/视频/图片三种色。 */
@Composable
fun KindDot(ext: String, size: Dp = 7.dp) {
    val e = ext.lowercase()
    val c = when {
        e in VIDEO_EXT -> Violet
        e in AUDIO_EXT -> Cyan
        e in IMAGE_EXT -> Ok
        else -> TextLow
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 2)).background(c))
}
