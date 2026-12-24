package com.flowget.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Apple iOS 系统配色（浅色） */
object IosPalette {
    val Blue = Color(0xFF007AFF)
    val BlueDark = Color(0xFF0A84FF)
    val Green = Color(0xFF34C759)
    val GreenDark = Color(0xFF30D158)
    val Red = Color(0xFFFF3B30)
    val RedDark = Color(0xFFFF453A)
    val Orange = Color(0xFFFF9500)
    val Purple = Color(0xFFAF52DE)
    val Teal = Color(0xFF5AC8FA)
    val Indigo = Color(0xFF5856D6)
    val Pink = Color(0xFFFF2D55)
    val Yellow = Color(0xFFFFCC00)
    val Gray = Color(0xFF8E8E93)
    val LightGray = Color(0xFFC7C7CC)
    val GroupedBackgroundLight = Color(0xFFF2F2F7)
    val GroupedBackgroundDark = Color(0xFF000000)
    val CardLight = Color(0xFFFFFFFF)
    val CardDark = Color(0xFF1C1C1E)
    val FieldLight = Color(0xFFE9E9ED)
    val FieldDark = Color(0xFF2C2C2E)
    val SeparatorLight = Color(0xFFD1D1D6)
    val SeparatorDark = Color(0xFF38383A)
    val LabelLight = Color(0xFF000000)
    val LabelDark = Color(0xFFFFFFFF)
    val SecondaryLabelLight = Color(0xFF6C6C70)
    val SecondaryLabelDark = Color(0xFF98989F)
}

private val LightColors = lightColorScheme(
    primary = IosPalette.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5F1FF),
    onPrimaryContainer = Color(0xFF0055B3),
    secondary = IosPalette.Green,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4F8EA),
    onSecondaryContainer = Color(0xFF1D7A36),
    tertiary = IosPalette.Orange,
    onTertiary = Color.White,
    background = IosPalette.GroupedBackgroundLight,
    onBackground = IosPalette.LabelLight,
    surface = IosPalette.CardLight,
    onSurface = IosPalette.LabelLight,
    surfaceVariant = IosPalette.FieldLight,
    onSurfaceVariant = IosPalette.SecondaryLabelLight,
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF2F2F7),
    surfaceContainerLow = Color(0xFFFFFFFF),
    error = IosPalette.Red,
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E3),
    onErrorContainer = Color(0xFFB3261E),
    outline = IosPalette.SeparatorLight,
    outlineVariant = Color(0xFFE5E5EA),
    scrim = Color(0x66000000),
    inverseSurface = Color(0xFF1C1C1E),
    inverseOnSurface = Color.White,
    surfaceTint = Color.Transparent
)

private val DarkColors = darkColorScheme(
    primary = IosPalette.BlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0F2B47),
    onPrimaryContainer = Color(0xFF9CCBFF),
    secondary = IosPalette.GreenDark,
    onSecondary = Color(0xFF003A13),
    secondaryContainer = Color(0xFF12331C),
    onSecondaryContainer = Color(0xFF8FE3A4),
    tertiary = IosPalette.Orange,
    onTertiary = Color(0xFF3D2200),
    background = IosPalette.GroupedBackgroundDark,
    onBackground = IosPalette.LabelDark,
    surface = IosPalette.CardDark,
    onSurface = IosPalette.LabelDark,
    surfaceVariant = IosPalette.FieldDark,
    onSurfaceVariant = IosPalette.SecondaryLabelDark,
    surfaceContainer = IosPalette.CardDark,
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerLow = Color(0xFF121214),
    error = IosPalette.RedDark,
    onError = Color(0xFF3B0905),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFB4AB),
    outline = IosPalette.SeparatorDark,
    outlineVariant = Color(0xFF2C2C2E),
    scrim = Color(0x99000000),
    inverseSurface = Color(0xFFE5E5EA),
    inverseOnSurface = Color(0xFF1C1C1E),
    surfaceTint = Color.Transparent
)

private val IosFont = FontFamily.SansSerif

private val IosTypography = Typography(
    displayLarge = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = -0.4.sp),
    displayMedium = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = -0.3.sp),
    headlineLarge = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = -0.3.sp),
    headlineMedium = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 25.sp),
    titleLarge = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontFamily = IosFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp)
)

private val IosShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun FlowgetTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    // 固定使用 Apple iOS 系统配色，保证全局一致；dynamicColor 参数保留兼容旧调用
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colors,
        typography = IosTypography,
        shapes = IosShapes,
        content = content
    )
}

/** iOS 系统分组背景色 */
@Composable
fun iosGroupedBackground(): Color = MaterialTheme.colorScheme.background

/** iOS 分隔线颜色 */
@Composable
fun iosSeparator(): Color = MaterialTheme.colorScheme.outlineVariant
