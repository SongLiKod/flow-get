package com.flowget.app.feature.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.ui.theme.FlowTokens

/** 汇流自有图形标识：三道水流汇入前进箭头，与应用图标保持同一视觉语言。 */
@Composable
fun FlowMark(
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    accent: Color = Color.White
) {
    Canvas(modifier) {
        drawFlowMark(color, accent)
    }
}

fun DrawScope.drawFlowMark(color: Color, accent: Color) {
    val w = size.width
    val h = size.height
    // 三条由长到短的流线
    drawRoundRect(color = color, topLeft = Offset(w * 0.10f, h * 0.18f), size = Size(w * 0.80f, h * 0.16f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.08f))
    drawRoundRect(color = color, topLeft = Offset(w * 0.10f, h * 0.42f), size = Size(w * 0.56f, h * 0.16f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.08f))
    drawRoundRect(color = color, topLeft = Offset(w * 0.10f, h * 0.66f), size = Size(w * 0.34f, h * 0.16f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.08f))
    // 右侧汇流箭头
    val path = Path().apply {
        moveTo(w * 0.66f, h * 0.40f)
        lineTo(w * 0.94f, h * 0.50f)
        lineTo(w * 0.66f, h * 0.60f)
        close()
    }
    drawPath(path, accent)
}

/** 品牌圆角徽标：渐变底 + 白色流线。 */
@Composable
fun FlowLogoBadge(
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    shapeRadius: Dp = 11.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .shadow(3.dp, RoundedCornerShape(shapeRadius), clip = false)
            .clip(RoundedCornerShape(shapeRadius))
            .background(FlowTokens.primaryGradient),
        contentAlignment = Alignment.Center
    ) {
        FlowMark(Modifier.size(size * 0.66f), color = Color.White, accent = Color.White)
    }
}

/** 页面统一背景：纵向渐变 + 两处柔光。 */
@Composable
fun Modifier.flowBackdrop(): Modifier {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.45f
    val bg = MaterialTheme.colorScheme.background
    val topTint = if (dark) Color(0xFF0C1A2E) else Color(0xFFE8F2FF)
    val bottomTint = if (dark) Color(0xFF071018) else Color(0xFFF1F8F7)
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val glowAlpha = if (dark) 0.16f else 0.13f
    return this
        .background(Brush.verticalGradient(listOf(topTint, bg, bottomTint)))
        .drawBehind {
            val r1 = size.width * 0.78f
            drawCircle(
                brush = Brush.radialGradient(listOf(primary.copy(alpha = glowAlpha), Color.Transparent), center = Offset(size.width * 0.95f, size.height * 0.02f), radius = r1),
                radius = r1,
                center = Offset(size.width * 0.95f, size.height * 0.02f)
            )
            val r2 = size.width * 0.70f
            drawCircle(
                brush = Brush.radialGradient(listOf(secondary.copy(alpha = glowAlpha * 0.9f), Color.Transparent), center = Offset(size.width * 0.02f, size.height * 0.86f), radius = r2),
                radius = r2,
                center = Offset(size.width * 0.02f, size.height * 0.86f)
            )
        }
}

/** 主操作渐变按钮。 */
@Composable
fun FlowGradientButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    height: Dp = 52.dp,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val bg: Brush = if (enabled) FlowTokens.primaryGradient else Brush.horizontalGradient(
        listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
    )
    val fg = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .height(height)
            .shadow(if (enabled) 8.dp else 0.dp, shape, clip = false)
            .clip(shape)
            .background(bg)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
            }
            Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** 图标胶囊按钮（用于顶部工具与卡片操作）。 */
@Composable
fun FlowGlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 40.dp,
    background: Color = MaterialTheme.colorScheme.surface
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background.copy(alpha = 0.92f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(size * 0.48f))
    }
}

/** 半透明玻璃面板容器，用于浏览器工具条、播放器控制层等。 */
@Composable
fun Modifier.flowGlass(
    radius: Dp = 22.dp,
    alpha: Float = 0.94f,
    borderAlpha: Float = 0.65f
): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .shadow(10.dp, shape, clip = false)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surface.copy(alpha = alpha))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = borderAlpha), shape)
}

/** 小号胶囊操作按钮（卡片内操作）。 */
@Composable
fun FlowActionChip(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(999.dp)
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        primary -> Color.White
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        modifier = modifier
            .then(if (primary && enabled) Modifier.shadow(3.dp, shape, clip = false) else Modifier)
            .clip(shape)
            .background(
                when {
                    !enabled -> Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)))
                    primary -> FlowTokens.primaryGradient
                    else -> Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)))
                }
            )
            .border(1.dp, if (primary && enabled) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), shape)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun FlowBrandPill(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f)
                    )
                )
            )
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlowMark(Modifier.size(12.dp), color = MaterialTheme.colorScheme.primary, accent = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.width(5.dp))
        Text(text, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun FlowFullBackdropBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().flowBackdrop()) { content() }
}

private fun Color.luminance(): Float = 0.299f * red + 0.587f * green + 0.114f * blue
