package com.recora.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.recora.app.core.Prefs

/** Graphite with a red record accent when the phone gives no colors of its own. */
private val Light = lightColorScheme(
    primary = Color(0xFFC81E3A), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDADC), onPrimaryContainer = Color(0xFF40000D),
    secondary = Color(0xFF5B5E66), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E2EA), onSecondaryContainer = Color(0xFF181B22),
    tertiary = Color(0xFF3A6A8C), onTertiary = Color.White,
    background = Color(0xFFF6F6F8), onBackground = Color(0xFF1A1B1F),
    surface = Color(0xFFF6F6F8), onSurface = Color(0xFF1A1B1F),
    surfaceVariant = Color(0xFFE2E2E8), onSurfaceVariant = Color(0xFF45464E),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F0F3),
    surfaceContainer = Color(0xFFEAEAEE), surfaceContainerHigh = Color(0xFFE4E4E9), surfaceContainerHighest = Color(0xFFDEDEE4),
    outline = Color(0xFF767780), outlineVariant = Color(0xFFC6C6CE),
    error = Color(0xFFBA1A1A),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFF7A86), onPrimary = Color(0xFF66001B),
    primaryContainer = Color(0xFF8F1430), onPrimaryContainer = Color(0xFFFFDADC),
    secondary = Color(0xFFC3C6CF), onSecondary = Color(0xFF2D3038),
    secondaryContainer = Color(0xFF3A3D45), onSecondaryContainer = Color(0xFFE0E2EA),
    tertiary = Color(0xFF9CCBF0), onTertiary = Color(0xFF00344F),
    background = Color(0xFF111215), onBackground = Color(0xFFE4E4E8),
    surface = Color(0xFF111215), onSurface = Color(0xFFE4E4E8),
    surfaceVariant = Color(0xFF45464E), onSurfaceVariant = Color(0xFFC6C6CE),
    surfaceContainerLowest = Color(0xFF0C0D0F), surfaceContainerLow = Color(0xFF18191C),
    surfaceContainer = Color(0xFF1D1E22), surfaceContainerHigh = Color(0xFF26272B), surfaceContainerHighest = Color(0xFF313236),
    outline = Color(0xFF90909A), outlineVariant = Color(0xFF45464E),
    error = Color(0xFFFFB4AB),
)

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0B0B0C),
    surfaceContainer = Color(0xFF121214), surfaceContainerHigh = Color(0xFF1A1A1D), surfaceContainerHighest = Color(0xFF232326),
)

private val Type = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun isDark(p: Prefs): Boolean = when (p.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }

@Composable
fun RecoraTheme(p: Prefs, content: @Composable () -> Unit) {
    val dark = isDark(p)
    val ctx = LocalContext.current
    var scheme = when {
        p.dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    if (dark && p.black) scheme = scheme.black()
    MaterialTheme(colorScheme = scheme, typography = Type, content = content)
}

/** The red of the record button, the same in every palette so it always reads as "recording". */
val RecRed = Color(0xFFFF3B30)
