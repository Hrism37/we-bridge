package com.webridge.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------- 配色
// 浅色 Material You 底子，主色用一点偏青的靛，避免常见的紫。

private val Ink = Color(0xFF1A1C1E)
private val InkSoft = Color(0xFF5A5F66)
private val Paper = Color(0xFFFBFBFF)
private val Mint = Color(0xFF0F9D8E)
private val MintDeep = Color(0xFF04695F)
private val MintPale = Color(0xFFD7F5EF)
private val Sand = Color(0xFFF2EFE9)
private val Coral = Color(0xFFE4694B)

val BridgeColors = lightColorScheme(
    primary = Mint,
    onPrimary = Color.White,
    primaryContainer = MintPale,
    onPrimaryContainer = MintDeep,
    secondary = Color(0xFF6C7A72),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6EDE8),
    onSecondaryContainer = Ink,
    tertiary = Coral,
    onTertiary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEFEFEA),
    onSurfaceVariant = InkSoft,
    outline = Color(0xFFC9CEC9),
    outlineVariant = Color(0xFFE6E7E2),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    surfaceTint = Mint,
)

val BridgeTypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

/** 页面统一底色：极淡的斜向渐变，不是纯白。 */
@Composable
fun bridgeBackground(): Brush = Brush.linearGradient(
    colors = listOf(Paper, Color(0xFFF4F8F6), Sand.copy(alpha = 0.55f)),
    start = Offset.Zero,
    end = Offset(900f, 1600f),
)

/** 缓慢游走的柔光，盖在底色上，幅度很小，不抢内容。 */
@Composable
fun Modifier.aurora(tint: Color = Mint): Modifier {
    val transition = rememberInfiniteTransition(label = "aurora")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(18_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "phase",
    )
    return drawBehind {
        val r = size.maxDimension * 0.9f
        val cx = size.width * (0.15f + 0.5f * phase)
        val cy = size.height * (0.1f + 0.25f * phase)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(tint.copy(alpha = 0.10f), Color.Transparent),
                center = Offset(cx, cy),
                radius = r,
            ),
            radius = r,
            center = Offset(cx, cy),
        )
        val r2 = size.maxDimension * 0.7f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Coral.copy(alpha = 0.055f), Color.Transparent),
                center = Offset(size.width * (0.9f - 0.4f * phase), size.height * 0.85f),
                radius = r2,
            ),
            radius = r2,
            center = Offset(size.width * (0.9f - 0.4f * phase), size.height * 0.85f),
        )
    }
}

/** 给进度条上滑动的高光。 */
@Composable
fun shimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -0.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "x",
    )
    return Brush.linearGradient(
        colors = listOf(Mint, Color(0xFF57D6C4), Mint),
        start = Offset(x * 600f, 0f),
        end = Offset(x * 600f + 240f, 0f),
    )
}

val CardRadius = 20.dp
val PillRadius = 999.dp
val ScreenPadding = 18.dp
