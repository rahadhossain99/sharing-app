package com.jholok.share.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

object JholokRadii {
    val None = 0.dp
    val ExtraSmall = 4.dp
    val Small = 8.dp
    val Medium = 12.dp
    val Large = 16.dp
    val LargeIncreased = 20.dp
    val ExtraLarge = 28.dp
    val ExtraLargeIncreased = 32.dp
    val ExtraExtraLarge = 48.dp
    val Full = 999.dp
}

@Immutable
data class JholokPaletteSpec(
    val id: String,
    val labelBn: String,
    val primary: Color,
    val accent: Color,
    val surface: Color,
    val highlight: Color,
    val nav: Color
)

val JholokPalettes: List<JholokPaletteSpec> = listOf(
    JholokPaletteSpec("turquoise", "ফিরোজা", Color(0xFF00838F), Color(0xFFA7F3D0), Color(0xFFF1FAFB), Color(0xFFFFF3C4), Color(0xFFDCF1F4)),
    JholokPaletteSpec("matcha", "মাচা", Color(0xFF2E8B22), Color(0xFFDCE060), Color(0xFFF5F8F3), Color(0xFFFBF1B3), Color(0xFFE3EFE0)),
    JholokPaletteSpec("solar", "সোলার", Color(0xFFD64D00), Color(0xFFFBC02D), Color(0xFFFFF7EE), Color(0xFFFFE8A3), Color(0xFFF8E6CF)),
    JholokPaletteSpec("rose", "গোলাপ", Color(0xFFD81B60), Color(0xFFFFD54F), Color(0xFFFFF5F8), Color(0xFFFFF0B8), Color(0xFFF9E1EA)),
    JholokPaletteSpec("coral", "কোরাল", Color(0xFFD94A38), Color(0xFFF7C278), Color(0xFFFFF6F4), Color(0xFFEDE2FF), Color(0xFFF7E3DE)),
    JholokPaletteSpec("indigo", "নীলকণ্ঠ", Color(0xFF3949AB), Color(0xFF9FA8DA), Color(0xFFF4F5FC), Color(0xFFFFE8B3), Color(0xFFE4E7F7)),
    JholokPaletteSpec("lavender", "বেগুনি", Color(0xFF7B1FA2), Color(0xFFF3B8D4), Color(0xFFFAF4FC), Color(0xFFFDECC8), Color(0xFFF0E3F7)),
    JholokPaletteSpec("sunflower", "সূর্যমুখী", Color(0xFFCA8A04), Color(0xFFFEF08A), Color(0xFFFEFCE8), Color(0xFFE0F2FE), Color(0xFFFDF4C8)),
    JholokPaletteSpec("olive", "জলপাই", Color(0xFF5C6F17), Color(0xFFDCE49A), Color(0xFFF8F9F2), Color(0xFFFCE8D5), Color(0xFFEBF0DC)),
    JholokPaletteSpec("crimson", "চেরি", Color(0xFFC62828), Color(0xFFFFAB91), Color(0xFFFFF5F5), Color(0xFFFFF0C2), Color(0xFFFAE1E1)),
    JholokPaletteSpec("teal", "ময়ূর", Color(0xFF0F766E), Color(0xFF99F6E4), Color(0xFFF1FAF9), Color(0xFFFEF0C3), Color(0xFFDCF1EE))
)

fun findJholokPalette(paletteId: String): JholokPaletteSpec {
    return JholokPalettes.firstOrNull { it.id.equals(paletteId, ignoreCase = true) }
        ?: JholokPalettes.first()
}

@Immutable
data class JholokExtendedColors(
    val palette: JholokPaletteSpec,
    val isDark: Boolean,
    val navSurface: Color,
    val highlightContainer: Color,
    val onHighlightContainer: Color,
    val accentColor: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val qrBackground: Color,
    val qrForeground: Color
)

val LocalJholokColors = staticCompositionLocalOf {
    val defaultPalette = JholokPalettes.first()
    JholokExtendedColors(
        palette = defaultPalette,
        isDark = false,
        navSurface = defaultPalette.nav,
        highlightContainer = defaultPalette.highlight,
        onHighlightContainer = Color(0xFF1F2933),
        accentColor = defaultPalette.accent,
        successContainer = Color(0xFFD1FAE5),
        onSuccessContainer = Color(0xFF065F46),
        qrBackground = Color(0xFFFFFFFF),
        qrForeground = defaultPalette.primary
    )
}

object JholokThemeExtras {
    val colors: JholokExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalJholokColors.current
}

private fun blend(a: Color, b: Color, ratio: Float): Color {
    val inv = 1f - ratio
    return Color(
        red = a.red * inv + b.red * ratio,
        green = a.green * inv + b.green * ratio,
        blue = a.blue * inv + b.blue * ratio,
        alpha = 1f
    )
}

private fun buildLightColorScheme(spec: JholokPaletteSpec): ColorScheme {
    val white = Color(0xFFFFFFFF)
    val ink = Color(0xFF141B20)
    val mutedInk = Color(0xFF475569)
    val containerLow = blend(spec.surface, white, 0.35f)
    val containerHigh = blend(spec.surface, spec.nav, 0.60f)
    val primaryContainer = blend(spec.accent, white, 0.28f)

    return lightColorScheme(
        primary = spec.primary,
        onPrimary = white,
        primaryContainer = primaryContainer,
        onPrimaryContainer = blend(spec.primary, ink, 0.55f),
        secondary = blend(spec.primary, Color(0xFF334155), 0.32f),
        onSecondary = white,
        secondaryContainer = spec.nav,
        onSecondaryContainer = ink,
        tertiary = blend(spec.primary, Color(0xFF0F172A), 0.12f),
        onTertiary = white,
        tertiaryContainer = spec.highlight,
        onTertiaryContainer = ink,
        background = white,
        onBackground = ink,
        surface = white,
        onSurface = ink,
        surfaceVariant = containerHigh,
        onSurfaceVariant = mutedInk,
        surfaceContainerLowest = white,
        surfaceContainerLow = containerLow,
        surfaceContainer = spec.surface,
        surfaceContainerHigh = containerHigh,
        surfaceContainerHighest = spec.nav,
        outline = blend(spec.primary, ink, 0.55f).copy(alpha = 0.26f),
        outlineVariant = blend(spec.primary, white, 0.72f).copy(alpha = 0.55f),
        error = Color(0xFFC62828),
        onError = white,
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D)
    )
}

private fun buildDarkColorScheme(spec: JholokPaletteSpec): ColorScheme {
    val base = Color(0xFF0F1418)
    val onDark = Color(0xFFEAF2F5)
    val mutedDark = Color(0xFF9FB0BA)
    val primaryDark = blend(spec.primary, spec.accent, 0.55f)

    return darkColorScheme(
        primary = primaryDark,
        onPrimary = Color(0xFF0A1417),
        primaryContainer = blend(spec.primary, base, 0.55f),
        onPrimaryContainer = blend(spec.accent, Color.White, 0.45f),
        secondary = blend(spec.accent, Color.White, 0.15f),
        onSecondary = Color(0xFF101820),
        secondaryContainer = blend(spec.primary, base, 0.72f),
        onSecondaryContainer = onDark,
        tertiary = spec.highlight,
        onTertiary = Color(0xFF1E1A0C),
        tertiaryContainer = blend(spec.highlight, base, 0.78f),
        onTertiaryContainer = spec.highlight,
        background = base,
        onBackground = onDark,
        surface = base,
        onSurface = onDark,
        surfaceVariant = Color(0xFF212C34),
        onSurfaceVariant = mutedDark,
        surfaceContainerLowest = Color(0xFF0B0F13),
        surfaceContainerLow = Color(0xFF151C21),
        surfaceContainer = Color(0xFF1A2329),
        surfaceContainerHigh = Color(0xFF212C34),
        surfaceContainerHighest = Color(0xFF293640),
        outline = Color(0xFF475763),
        outlineVariant = Color(0xFF2B3842),
        error = Color(0xFFF87171),
        onError = Color(0xFF2B0A0A),
        errorContainer = Color(0xFF5C1D1D),
        onErrorContainer = Color(0xFFFEE2E2)
    )
}

private val JholokFontFamily: FontFamily = FontFamily.SansSerif

private val JholokTypography = Typography(
    displaySmall = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 33.sp),
    headlineSmall = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = JholokFontFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp)
)

private val JholokShapes = Shapes(
    extraSmall = RoundedCornerShape(JholokRadii.ExtraSmall),
    small = RoundedCornerShape(JholokRadii.Small),
    medium = RoundedCornerShape(JholokRadii.Medium),
    large = RoundedCornerShape(JholokRadii.Large),
    extraLarge = RoundedCornerShape(JholokRadii.ExtraLarge)
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun JholokTheme(
    paletteId: String = "turquoise",
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val spec = findJholokPalette(paletteId)
    val colorScheme = if (darkTheme) buildDarkColorScheme(spec) else buildLightColorScheme(spec)

    val extendedColors = if (darkTheme) {
        JholokExtendedColors(
            palette = spec,
            isDark = true,
            navSurface = Color(0xFF1D272E),
            highlightContainer = blend(spec.highlight, Color(0xFF161C22), 0.72f),
            onHighlightContainer = spec.highlight,
            accentColor = spec.accent,
            successContainer = Color(0xFF12382D),
            onSuccessContainer = Color(0xFF86EFAC),
            qrBackground = Color(0xFFFFFFFF),
            qrForeground = spec.primary
        )
    } else {
        JholokExtendedColors(
            palette = spec,
            isDark = false,
            navSurface = spec.nav,
            highlightContainer = spec.highlight,
            onHighlightContainer = Color(0xFF1F2933),
            accentColor = spec.accent,
            successContainer = Color(0xFFD1FAE5),
            onSuccessContainer = Color(0xFF065F46),
            qrBackground = Color(0xFFFFFFFF),
            qrForeground = spec.primary
        )
    }

    CompositionLocalProvider(LocalJholokColors provides extendedColors) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = JholokShapes,
            typography = JholokTypography,
            content = content
        )
    }
}

fun connectedGroupShape(
    index: Int,
    count: Int,
    outerRadius: Dp = JholokRadii.LargeIncreased,
    innerRadius: Dp = JholokRadii.ExtraSmall
): RoundedCornerShape {
    return when {
        count <= 1 -> RoundedCornerShape(outerRadius)
        index == 0 -> RoundedCornerShape(
            topStart = outerRadius,
            topEnd = outerRadius,
            bottomStart = innerRadius,
            bottomEnd = innerRadius
        )
        index == count - 1 -> RoundedCornerShape(
            topStart = innerRadius,
            topEnd = innerRadius,
            bottomStart = outerRadius,
            bottomEnd = outerRadius
        )
        else -> RoundedCornerShape(innerRadius)
    }
}

fun TextStyle.tabularNums(): TextStyle = copy(fontFeatureSettings = "tnum")

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 B/s"
    return "${formatBytes(bytesPerSec)}/s"
}

fun formatEta(seconds: Long): String {
    if (seconds <= 0L) return "প্রস্তুত…"
    if (seconds < 60L) return "${seconds} সে."
    val min = seconds / 60L
    val sec = seconds % 60L
    return if (min < 60L) "${min} মি. ${sec} সে." else "${min / 60L} ঘ. ${min % 60L} মি."
}
