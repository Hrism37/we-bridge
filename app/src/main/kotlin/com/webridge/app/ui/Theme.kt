package com.webridge.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------- 配色
// 浅色用偏青的靛绿当主色，避免常见的紫；深色单独给一套，对比度按 4.5:1 选值。

private val Ink = Color(0xFF1A1C1E)
private val InkSoft = Color(0xFF5A5F66)
private val Paper = Color(0xFFFBFBFF)
private val Mint = Color(0xFF0B7F73)
private val MintDeep = Color(0xFF04564E)
private val MintPale = Color(0xFFD3F2EC)

val BridgeColors = lightColorScheme(
    primary = Mint,
    onPrimary = Color.White,
    primaryContainer = MintPale,
    onPrimaryContainer = MintDeep,
    secondary = Color(0xFF4E5F59),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E7E1),
    onSecondaryContainer = Color(0xFF0E1F1A),
    tertiary = Color(0xFFB84A2E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDBD1),
    onTertiaryContainer = Color(0xFF3B0A00),
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFECEFEA),
    onSurfaceVariant = InkSoft,
    outline = Color(0xFF7C8681),
    outlineVariant = Color(0xFFD9DEDA),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF2E3133),
    inverseOnSurface = Color(0xFFEFF1F3),
    surfaceTint = Mint,
)

val BridgeDarkColors = darkColorScheme(
    primary = Color(0xFF7ADBCB),
    onPrimary = Color(0xFF003730),
    primaryContainer = Color(0xFF005046),
    onPrimaryContainer = Color(0xFF9CF2E2),
    secondary = Color(0xFFB3CCC4),
    onSecondary = Color(0xFF1E352F),
    secondaryContainer = Color(0xFF344B45),
    onSecondaryContainer = Color(0xFFCFE8DF),
    tertiary = Color(0xFFFFB59F),
    onTertiary = Color(0xFF5F1600),
    tertiaryContainer = Color(0xFF7F2D17),
    onTertiaryContainer = Color(0xFFFFDAD0),
    background = Color(0xFF0E1413),
    onBackground = Color(0xFFDEE4E1),
    surface = Color(0xFF141A19),
    onSurface = Color(0xFFDEE4E1),
    surfaceVariant = Color(0xFF2D3634),
    onSurfaceVariant = Color(0xFFBDC9C5),
    outline = Color(0xFF88938F),
    outlineVariant = Color(0xFF3E4946),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFDEE4E1),
    inverseOnSurface = Color(0xFF2B3230),
    surfaceTint = Color(0xFF7ADBCB),
)

// 最小字号 12sp；正文 14sp 左右，层级克制。
val BridgeTypography = Typography(
    displaySmall = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
)

val BridgeShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** 应用主题：跟随系统亮/暗色。由 MainActivity 调用。 */
@Composable
fun BridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) BridgeDarkColors else BridgeColors,
        typography = BridgeTypography,
        shapes = BridgeShapes,
        content = content,
    )
}

/** 页面左右边距，由 AppRoot 按窗口宽度提供：紧凑 16dp，中等 24dp。 */
val LocalScreenPadding = staticCompositionLocalOf { 16.dp }

/** 页面统一底色：静态的浅渐变，不使用动画。 */
@Composable
fun bridgeBackground(): Brush {
    val scheme = MaterialTheme.colorScheme
    return Brush.linearGradient(
        colors = listOf(scheme.background, scheme.surface),
    )
}

val CardRadius = 20.dp
val PillRadius = 999.dp

/** 兼容旧引用，新代码请读 LocalScreenPadding。 */
val ScreenPadding = 16.dp
