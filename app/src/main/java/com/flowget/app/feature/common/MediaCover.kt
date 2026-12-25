package com.flowget.app.feature.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.media.MediaThumbnail
import java.io.File

/**
 * 视频/图片封面组件：优先显示真实缩略图，失败时回退渐变图标；
 * 视频自动叠加播放标记与时长角标。
 */
@Composable
fun MediaCover(
    file: File?,
    kind: String,
    modifier: Modifier = Modifier,
    durationMs: Long = 0,
    cornerRadius: Int = 14
) {
    val context = LocalContext.current
    val isVideo = kind.equals("VIDEO", true)
    val key = "${file?.absolutePath}|${file?.lastModified()}|${file?.length()}|$kind"
    var bitmap by remember(key) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(key) {
        bitmap = MediaThumbnail.load(context, file, kind)
    }
    val shape = RoundedCornerShape(cornerRadius.dp)
    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = if (isVideo) "视频封面" else "图片封面",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f)
                        )
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isVideo) Icons.Default.VideoLibrary else Icons.Default.Image,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        if (isVideo) {
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.48f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "播放", tint = Color.White, modifier = Modifier.size(18.dp))
            }
            if (durationMs > 0) {
                Text(
                    Formatters.duration(durationMs),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
    }
}
