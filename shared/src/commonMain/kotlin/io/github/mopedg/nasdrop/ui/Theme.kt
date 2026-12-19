package io.github.mopedg.nasdrop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.mopedg.nasdrop.core.Design

/** The chosen look; screens use it where the two designs differ in layout, not only in colors. */
val LocalDesign = staticCompositionLocalOf { Design.CLASSIC }

val isModern: Boolean
    @Composable get() = LocalDesign.current == Design.MODERN

@Composable
fun NasDropTheme(design: Design, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val (colors, typography, shapes) = when (design) {
        Design.CLASSIC -> Triple(if (dark) classicDark else classicLight, Typography(), Shapes())
        Design.MODERN -> Triple(if (dark) modernDark else modernLight, modernTypography, modernShapes)
    }
    CompositionLocalProvider(LocalDesign provides design) {
        MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
    }
}

// ---------- Classic: the original Material look ----------

private val classicLight = lightColorScheme(
    primary = Color(0xFF0B61A4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD0E4FF),
    onPrimaryContainer = Color(0xFF001D36),
)

private val classicDark = darkColorScheme(
    primary = Color(0xFF9CC9FF),
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF00497D),
    onPrimaryContainer = Color(0xFFD0E4FF),
)

// ---------- Modern: quiet, flat, grouped lists on a grey page, one blue accent ----------

private fun modern(
    dark: Boolean,
    accent: Color,
    page: Color,
    card: Color,
    raised: Color,
    fill: Color,
    label: Color,
    secondaryLabel: Color,
    separator: Color,
    red: Color,
): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = accent.copy(alpha = if (dark) 0.24f else 0.12f).compositeOver(card),
        onPrimaryContainer = accent,
        secondary = accent,
        onSecondary = Color.White,
        secondaryContainer = fill,
        onSecondaryContainer = label,
        tertiary = accent,
        background = page,
        onBackground = label,
        surface = page,
        onSurface = label,
        surfaceVariant = fill,
        onSurfaceVariant = secondaryLabel,
        surfaceTint = Color.Transparent,
        surfaceBright = card,
        surfaceDim = page,
        surfaceContainerLowest = card,
        surfaceContainerLow = card,
        surfaceContainer = raised,
        surfaceContainerHigh = raised,
        surfaceContainerHighest = card,
        inverseSurface = if (dark) Color(0xFFE5E5EA) else Color(0xFF2C2C2E),
        inverseOnSurface = if (dark) Color.Black else Color.White,
        inversePrimary = accent,
        outline = separator,
        outlineVariant = separator,
        error = red,
        onError = Color.White,
        errorContainer = red.copy(alpha = 0.12f).compositeOver(card),
        onErrorContainer = red,
    )
}

private fun Color.compositeOver(background: Color): Color {
    val a = alpha
    return Color(
        red = red * a + background.red * (1 - a),
        green = green * a + background.green * (1 - a),
        blue = blue * a + background.blue * (1 - a),
        alpha = 1f,
    )
}

private val modernLight = modern(
    dark = false,
    accent = Color(0xFF007AFF),
    page = Color(0xFFF2F2F7),
    card = Color.White,
    raised = Color.White,
    fill = Color(0xFFE9E9EE),
    label = Color(0xFF1C1C1E),
    secondaryLabel = Color(0xFF8A8A8E),
    separator = Color(0xFFD6D6DA),
    red = Color(0xFFFF3B30),
)

private val modernDark = modern(
    dark = true,
    accent = Color(0xFF0A84FF),
    page = Color.Black,
    card = Color(0xFF1C1C1E),
    raised = Color(0xFF2C2C2E),
    fill = Color(0xFF2C2C2E),
    label = Color(0xFFF2F2F7),
    secondaryLabel = Color(0xFF98989F),
    separator = Color(0xFF38383A),
    red = Color(0xFFFF453A),
)

private val modernShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val modernTypography = Typography().let { t ->
    fun TextStyle.tight(size: Int, weight: FontWeight, spacing: Double = 0.0, line: Int = (size * 1.3).toInt()) =
        copy(fontSize = size.sp, fontWeight = weight, letterSpacing = spacing.em, lineHeight = line.sp)
    t.copy(
        displaySmall = t.displaySmall.tight(34, FontWeight.Bold, -0.02, 41),
        headlineLarge = t.headlineLarge.tight(30, FontWeight.Bold, -0.02, 36),
        headlineMedium = t.headlineMedium.tight(28, FontWeight.Bold, -0.015, 34),
        headlineSmall = t.headlineSmall.tight(22, FontWeight.Bold, -0.01, 28),
        titleLarge = t.titleLarge.tight(20, FontWeight.SemiBold, -0.01, 25),
        titleMedium = t.titleMedium.tight(17, FontWeight.SemiBold, -0.005, 22),
        titleSmall = t.titleSmall.tight(15, FontWeight.SemiBold, 0.0, 20),
        bodyLarge = t.bodyLarge.tight(17, FontWeight.Normal, -0.005, 22),
        bodyMedium = t.bodyMedium.tight(15, FontWeight.Normal, 0.0, 20),
        bodySmall = t.bodySmall.tight(13, FontWeight.Normal, 0.0, 18),
        labelLarge = t.labelLarge.tight(16, FontWeight.SemiBold, 0.0, 21),
        labelMedium = t.labelMedium.tight(13, FontWeight.Medium, 0.0, 18),
        labelSmall = t.labelSmall.tight(11, FontWeight.Medium, 0.01, 13),
    )
}
