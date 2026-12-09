package com.krejci.halo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import com.krejci.halo.data.MetricType

// ─── Halo · Refined Midnight ────────────────────────────────────────────────
// The base palette evolves the original teal/navy DNA: a deeper ink base and a
// slightly richer cyan. The *accent* (primary) is user-selectable — see [Accent].

// Dark surfaces
val InkDark = Color(0xFF060A17)        // background — deeper than before
val SurfaceDark = Color(0xFF0F1828)    // cards / nav bar
val SurfaceVariantDark = Color(0xFF17223B)
private val OnDark = Color(0xFFEAF0FF)
private val OnDarkDim = Color(0xFF8CA0C6)
private val OutlineDark = Color(0xFF2B3A5E)

// Light surfaces
private val InkLight = Color(0xFFEEF2FB)
private val SurfaceLight = Color.White
private val SurfaceVariantLight = Color(0xFFE7EEFB)
private val OnLight = Color(0xFF0C1630)
private val OnLightDim = Color(0xFF4D5D80)
private val OutlineLight = Color(0xFFC7D2E8)

// Warm secondary shared by every accent (used for the heart/secondary tint).
val Coral = Color(0xFFFB7AA8)

/**
 * Selectable accent (the app's primary color). `dark`/`light` are the primary in each theme;
 * `swatch` is what the picker shows. The default is [Accent.CYAN] — the classic Halo teal.
 */
enum class Accent(val label: String, val dark: Color, val light: Color) {
    CYAN("Cyan", Color(0xFF22D3EE), Color(0xFF0E97B4)),
    VIOLET("Violet", Color(0xFFA78BFA), Color(0xFF7C5CE0)),
    EMBER("Ember", Color(0xFFFB923C), Color(0xFFD9720F)),
    MINT("Mint", Color(0xFF34D399), Color(0xFF0F9A6B)),
    ROSE("Rose", Color(0xFFFB7185), Color(0xFFD64C63));

    /** Representative color for the picker swatch (uses the dark/bright variant). */
    val swatch: Color get() = dark

    companion object {
        val DEFAULT = CYAN
        fun from(name: String?): Accent = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * How the app decides light vs dark. Same names and [fromName] rules as compose-kit's `ThemeMode`
 * (theme module), so adopting the shared library later (RS-7) is a swap of the import.
 */
enum class ThemeMode(val label: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark");

    /** Whether this mode draws dark, given whether the system is dark right now. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** Reads a stored mode. Case and outer spaces do not matter. Anything else gives [default]. */
        fun fromName(name: String?, default: ThemeMode = SYSTEM): ThemeMode {
            val wanted = name?.trim() ?: return default
            return entries.firstOrNull { it.name.equals(wanted, ignoreCase = true) } ?: default
        }
    }
}

/**
 * Meaning colors that are not the accent: good, caution, bad. Each has an `on*` color for text or
 * icons drawn on top of it. Light and dark variants keep at least 3:1 against the surface.
 */
@Immutable
data class StatusColors(
    val success: Color, val onSuccess: Color,
    val warning: Color, val onWarning: Color,
    val danger: Color, val onDanger: Color,
)

private val StatusDark = StatusColors(
    success = Color(0xFF34D399), onSuccess = Color(0xFF03241A),
    warning = Color(0xFFFBBF24), onWarning = Color(0xFF2B1D00),
    danger = Color(0xFFFB7185), onDanger = Color(0xFF2A0713),
)
private val StatusLight = StatusColors(
    success = Color(0xFF0F7A55), onSuccess = Color.White,
    warning = Color(0xFFB45309), onWarning = Color.White,
    danger = Color(0xFFC81E3A), onDanger = Color.White,
)

val LocalStatusColors = staticCompositionLocalOf { StatusDark }
/** True while the dark scheme is active. Charts and metric colors read it. */
val LocalDarkTheme = staticCompositionLocalOf { true }

val MaterialTheme.status: StatusColors
    @Composable @ReadOnlyComposable get() = LocalStatusColors.current

private fun darkColors(accent: Accent) = darkColorScheme(
    primary = accent.dark,
    onPrimary = Color(0xFF04121A),
    secondary = Coral,
    onSecondary = Color(0xFF2A0713),
    background = InkDark,
    onBackground = OnDark,
    surface = SurfaceDark,
    onSurface = OnDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnDarkDim,
    outline = OutlineDark,
)

private fun lightColors(accent: Accent) = lightColorScheme(
    primary = accent.light,
    onPrimary = Color.White,
    secondary = Color(0xFFC03D86),
    onSecondary = Color.White,
    background = InkLight,
    onBackground = OnLight,
    surface = SurfaceLight,
    onSurface = OnLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnLightDim,
    outline = OutlineLight,
)

@Composable
fun HaloTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    accent: Accent = Accent.DEFAULT,
    content: @Composable () -> Unit,
) {
    val dark = mode.isDark(isSystemInDarkTheme())
    CompositionLocalProvider(
        LocalStatusColors provides if (dark) StatusDark else StatusLight,
        LocalDarkTheme provides dark,
    ) {
        MaterialTheme(
            colorScheme = if (dark) darkColors(accent) else lightColors(accent),
            typography = HaloTypography,
            content = content,
        )
    }
}

/**
 * Text roles. Nothing is below 11sp. Screens use these instead of raw `sp` values so the whole app
 * follows the system font size.
 */
private val HaloTypography = Typography().let { t ->
    t.copy(
        labelSmall = t.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
        bodySmall = t.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = t.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
        titleMedium = t.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp),
        titleLarge = t.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
        headlineSmall = t.headlineSmall.copy(fontSize = 24.sp, lineHeight = 30.sp),
        headlineMedium = t.headlineMedium.copy(fontSize = 26.sp, lineHeight = 32.sp),
        headlineLarge = t.headlineLarge.copy(fontSize = 32.sp, lineHeight = 38.sp),
        displaySmall = t.displaySmall.copy(fontSize = 46.sp, lineHeight = 52.sp),
        displayMedium = t.displayMedium.copy(fontSize = 64.sp, lineHeight = 70.sp),
    )
}

/** Text or icon color that reads on top of [bg]: near-black on bright colors, white on dark ones. */
fun contentOn(bg: Color): Color = if (bg.luminance() > 0.18f) Color(0xFF0B1220) else Color.White

/**
 * Per-metric accent colors (semantic, independent of the app accent). The dark set is bright; the
 * light set is darker so every color keeps 3:1 or more on a white card.
 */
@Composable
@ReadOnlyComposable
fun metricColor(m: MetricType): Color = metricColor(m, LocalDarkTheme.current)

fun metricColor(m: MetricType, dark: Boolean): Color = if (dark) when (m) {
    MetricType.HR -> Color(0xFFF472B6)
    MetricType.SPO2 -> Color(0xFF22D3EE)
    MetricType.HRV -> Color(0xFFA78BFA)
    MetricType.STRESS -> Color(0xFFFBBF24)
    MetricType.STEPS -> Color(0xFF34D399)
} else when (m) {
    MetricType.HR -> Color(0xFFC8286F)
    MetricType.SPO2 -> Color(0xFF0E7490)
    MetricType.HRV -> Color(0xFF7C5CE0)
    MetricType.STRESS -> Color(0xFFB45309)
    MetricType.STEPS -> Color(0xFF047857)
}

/** Sleep accent: bright on dark, darker on light. */
val SleepColor: Color
    @Composable @ReadOnlyComposable get() = if (LocalDarkTheme.current) Color(0xFF818CF8) else Color(0xFF4F46E5)
