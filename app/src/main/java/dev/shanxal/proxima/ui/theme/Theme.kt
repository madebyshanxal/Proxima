// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.shanxal.proxima.R
import dev.shanxal.proxima.core.Suspicion
import dev.shanxal.proxima.core.ThemeMode

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int) = FontFamily(
    weights.map { w -> Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) },
)

/** Headings. */
val CalSans = FontFamily(Font(R.font.cal_sans))
/** Body and labels. */
val Outfit = variable(R.font.outfit, 300, 400, 500, 600, 700)
/** Numbers, distances, addresses: OpenMono (Regular + SemiBold). */
val OpenMono = FontFamily(
    Font(R.font.open_mono_regular, FontWeight.Normal),
    Font(R.font.open_mono_regular, FontWeight.Medium),
    Font(R.font.open_mono_semibold, FontWeight.SemiBold),
    Font(R.font.open_mono_semibold, FontWeight.Bold),
)

private val Base = Typography()
private fun TextStyle.heading() = copy(fontFamily = CalSans, fontWeight = FontWeight.Normal)
private fun TextStyle.body(weight: FontWeight = FontWeight.Normal) = copy(fontFamily = Outfit, fontWeight = weight)

private val AppTypography = Typography(
    displayLarge = Base.displayLarge.heading(),
    displayMedium = Base.displayMedium.heading(),
    displaySmall = Base.displaySmall.heading(),
    headlineLarge = Base.headlineLarge.heading(),
    headlineMedium = Base.headlineMedium.heading(),
    headlineSmall = Base.headlineSmall.heading(),
    titleLarge = Base.titleLarge.heading().copy(fontSize = 22.sp, letterSpacing = 0.sp),
    titleMedium = Base.titleMedium.heading().copy(fontSize = 17.sp, letterSpacing = 0.1.sp),
    titleSmall = Base.titleSmall.heading().copy(fontSize = 15.sp, letterSpacing = 0.2.sp),
    bodyLarge = Base.bodyLarge.body().copy(lineHeight = 24.sp),
    bodyMedium = Base.bodyMedium.body().copy(lineHeight = 21.sp, letterSpacing = 0.15.sp),
    bodySmall = Base.bodySmall.body().copy(lineHeight = 18.sp),
    labelLarge = Base.labelLarge.body(FontWeight.SemiBold).copy(lineHeight = 20.sp),
    labelMedium = Base.labelMedium.body(FontWeight.Medium).copy(lineHeight = 18.sp, letterSpacing = 0.3.sp),
    labelSmall = Base.labelSmall.body(FontWeight.Medium).copy(lineHeight = 16.sp),
)

val Typography.bigNumber: TextStyle get() = displayMedium.copy(fontFamily = OpenMono, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
val Typography.number: TextStyle get() = titleMedium.copy(fontFamily = OpenMono, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
val Typography.smallNumber: TextStyle get() = labelMedium.copy(fontFamily = OpenMono, fontWeight = FontWeight.Medium, letterSpacing = 0.sp)
val Typography.code: TextStyle get() = bodySmall.copy(fontFamily = OpenMono, letterSpacing = 0.sp)
val Typography.eyebrow: TextStyle get() = labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)

// Proxima palette: a signal teal on near-black, with violet and amber accents.
private val ProximaDark = darkColorScheme(
    primary = Color(0xFF5EE6C8),
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF0E4A3E),
    onPrimaryContainer = Color(0xFFB8F5E6),
    secondary = Color(0xFFB7B3F0),
    onSecondary = Color(0xFF25225A),
    secondaryContainer = Color(0xFF2B2856),
    onSecondaryContainer = Color(0xFFE2DFFF),
    tertiary = Color(0xFFFFB86E),
    onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF5A3600),
    onTertiaryContainer = Color(0xFFFFDCBD),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF5C1714),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF06090C),
    onBackground = Color(0xFFE2E8EA),
    surface = Color(0xFF06090C),
    onSurface = Color(0xFFE2E8EA),
    onSurfaceVariant = Color(0xFFB9C4C7),
    surfaceContainerLowest = Color(0xFF030507),
    surfaceContainerLow = Color(0xFF0C1115),
    surfaceContainer = Color(0xFF11171C),
    surfaceContainerHigh = Color(0xFF171E24),
    surfaceContainerHighest = Color(0xFF1E262D),
    surfaceVariant = Color(0xFF1E262D),
    outline = Color(0xFF5B6B70),
    outlineVariant = Color(0xFF26323A),
)

private val ProximaLight = expressiveLightColorScheme().copy(
    primary = Color(0xFF006B58),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB2F1E1),
    onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF5450A0),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3DFFF),
    onSecondaryContainer = Color(0xFF110B5B),
    tertiary = Color(0xFF8B5000),
    tertiaryContainer = Color(0xFFFFDCBD),
    onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFF6F8F9),
    surface = Color(0xFFF6F8F9),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFEFF3F4),
    surfaceContainer = Color(0xFFE9EEF0),
    surfaceContainerHigh = Color(0xFFE3E9EB),
    surfaceContainerHighest = Color(0xFFDDE4E6),
    outlineVariant = Color(0xFFCAD3D6),
)

/** Material 3 Expressive motion: quick springs with a hint of bounce; colour and opacity never overshoot. */
private object ProximaMotion : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = 700f)
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = 1400f)
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = 300f)
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 1600f)
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 3800f)
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 800f)
}

@Composable
fun ProximaTheme(mode: ThemeMode = ThemeMode.SYSTEM, dynamic: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val scheme = when {
        dynamic -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> ProximaDark
        else -> ProximaLight
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = ProximaMotion, typography = AppTypography, content = content)
}

/** Suspicion colours, readable on light and dark. Always shown with a text label too. */
object Signals {
    val High = Color(0xFFE5484D)
    val Medium = Color(0xFFF59E0B)
    val Low = Color(0xFF8B9BA0)
    val Good = Color(0xFF2EB67D)

    @Composable @ReadOnlyComposable
    fun forLevel(l: Suspicion.Level): Color = when (l) {
        Suspicion.Level.HIGH -> High
        Suspicion.Level.MEDIUM -> Medium
        Suspicion.Level.LOW -> Low
        Suspicion.Level.NONE -> MaterialTheme.colorScheme.outline
    }
}
