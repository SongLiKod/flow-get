package com.flowget.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 汇流品牌色：深海蓝 + 流光青，暖琥珀作为提示强调。 */
object FlowTokens {
    val Blue = Color(0xFF146EF5)
    val BlueDeep = Color(0xFF0B4FC2)
    val Cyan = Color(0xFF12C8B8)
    val CyanSoft = Color(0xFF5CE1D5)
    val Amber = Color(0xFFF59E0B)
    val Violet = Color(0xFF7C5CFC)
    val Green = Color(0xFF12B76A)
    val Red = Color(0xFFE5484D)
    val BlueDark = Color(0xFF5AA8FF)
    val CyanDark = Color(0xFF2DD4BF)

    val primaryGradient: Brush
        get() = Brush.horizontalGradient(listOf(Blue, Cyan))
    val primaryGradientVertical: Brush
        get() = Brush.verticalGradient(listOf(Blue, Color(0xFF1A8FE8)))
    val warmGradient: Brush
        get() = Brush.horizontalGradient(listOf(Amber, Color(0xFFFF7A45)))
    val violetGradient: Brush
        get() = Brush.horizontalGradient(listOf(Violet, Color(0xFF4F8BFF)))
}

/** 兼容旧调用的配色名称，统一映射到汇流新色板。 */
object IosPalette {
    val Blue = FlowTokens.Blue
    val BlueDark = FlowTokens.BlueDark
    val Green = FlowTokens.Green
    val GreenDark = Color(0xFF3DDC97)
    val Red = FlowTokens.Red
    val RedDark = Color(0xFFFF6B6B)
    val Orange = FlowTokens.Amber
    val Purple = FlowTokens.Violet
    val Teal = FlowTokens.Cyan
    val Indigo = Color(0xFF4F6BFF)
    val Pink = Color(0xFFF45B8A)
    val Yellow = Color(0xFFFBBF24)
    val Gray = Color(0xFF7C8BA1)
    val LightGray = Color(0xFFCBD8E8)
    val GroupedBackgroundLight = Color(0xFFF2F6FC)
    val GroupedBackgroundDark = Color(0xFF070D18)
    val CardLight = Color(0xFFFFFFFF)
    val CardDark = Color(0xFF101928)
    val FieldLight = Color(0xFFEAF1FA)
    val FieldDark = Color(0xFF182436)
    val SeparatorLight = Color(0xFFDFE9F5)
    val SeparatorDark = Color(0xFF1B2A40)
    val LabelLight = Color(0xFF101C2F)
    val LabelDark = Color(0xFFEEF5FF)
    val SecondaryLabelLight = Color(0xFF5F7089)
    val SecondaryLabelDark = Color(0xFF9CB0CC)
}

private val LightColors = lightColorScheme(
    primary = FlowTokens.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EEFF),
    onPrimaryContainer = Color(0xFF0B4FC2),
    secondary = FlowTokens.Cyan,
    onSecondary = Color(0xFF00332E),
    secondaryContainer = Color(0xFFD9F8F4),
    onSecondaryContainer = Color(0xFF075E56),
    tertiary = FlowTokens.Amber,
    onTertiary = Color(0xFF3D2200),
    tertiaryContainer = Color(0xFFFFEED6),
    onTertiaryContainer = Color(0xFF7A4A00),
    background = Color(0xFFF2F6FC),
    onBackground = Color(0xFF101C2F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF101C2F),
    surfaceVariant = Color(0xFFEAF1FA),
    onSurfaceVariant = Color(0xFF5F7089),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FBFF),
    surfaceContainerHigh = Color(0xFFE9F1FB),
    surfaceContainerHighest = Color(0xFFDFEAF7),
    error = FlowTokens.Red,
    onError = Color.White,
    errorContainer = Color(0xFFFFE7E7),
    onErrorContainer = Color(0xFF9B1C1C),
    outline = Color(0xFFC9D8EC),
    outlineVariant = Color(0xFFDFE9F5),
    scrim = Color(0x6607101F),
    inverseSurface = Color(0xFF16233A),
    inverseOnSurface = Color(0xFFF4F8FF),
    surfaceTint = Color.Transparent
)

private val DarkColors = darkColorScheme(
    primary = FlowTokens.BlueDark,
    onPrimary = Color(0xFF04203F),
    primaryContainer = Color(0xFF102A4B),
    onPrimaryContainer = Color(0xFFBBD9FF),
    secondary = FlowTokens.CyanDark,
    onSecondary = Color(0xFF00332E),
    secondaryContainer = Color(0xFF0C3835),
    onSecondaryContainer = Color(0xFF9AF2E7),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF3D2200),
    tertiaryContainer = Color(0xFF3A2A10),
    onTertiaryContainer = Color(0xFFFFD08A),
    background = Color(0xFF070D18),
    onBackground = Color(0xFFEEF5FF),
    surface = Color(0xFF101928),
    onSurface = Color(0xFFEEF5FF),
    surfaceVariant = Color(0xFF182436),
    onSurfaceVariant = Color(0xFF9CB0CC),
    surfaceContainer = Color(0xFF0F1827),
    surfaceContainerLow = Color(0xFF0B1320),
    surfaceContainerHigh = Color(0xFF1A283D),
    surfaceContainerHighest = Color(0xFF22334C),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3B0909),
    errorContainer = Color(0xFF431517),
    onErrorContainer = Color(0xFFFFB4B4),
    outline = Color(0xFF2A3B55),
    outlineVariant = Color(0xFF1B2A40),
    scrim = Color(0x9902070F),
    inverseSurface = Color(0xFFE6EEF9),
    inverseOnSurface = Color(0xFF101C2F),
    surfaceTint = Color.Transparent
)

private val FlowFont = FontFamily.SansSerif

private val FlowTypography = Typography(
    displayLarge = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.6).sp),
    displayMedium = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Bold, fontSize = 29.sp, lineHeight = 35.sp, letterSpacing = (-0.4).sp),
    headlineLarge = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 27.sp),
    titleMedium = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Normal, fontSize = 14.5.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Medium, fontSize = 12.5.sp, lineHeight = 17.sp),
    labelSmall = TextStyle(fontFamily = FlowFont, fontWeight = FontWeight.Medium, fontSize = 10.5.sp, lineHeight = 14.sp)
)

private val FlowShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FlowgetTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colors,
        typography = FlowTypography,
        shapes = FlowShapes
    ) {
        // MaterialTheme 本身不设置 LocalContentColor；默认黑色会导致深色模式下未显式指定颜色的文字不可见
        CompositionLocalProvider(LocalContentColor provides colors.onBackground) {
            content()
        }
    }
}

@Composable
fun iosGroupedBackground(): Color = MaterialTheme.colorScheme.background

@Composable
fun iosSeparator(): Color = MaterialTheme.colorScheme.outlineVariant
