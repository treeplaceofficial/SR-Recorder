package com.srrecorder.app.ui.theme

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
import com.srrecorder.app.core.Prefs

/** The original's look: near-black surfaces and one clear blue; a light version with the same blue. */
val Blue = Color(0xFF0A7CFF)

private val Dark = darkColorScheme(
    primary = Blue, onPrimary = Color.White,
    primaryContainer = Color(0xFF0B3A73), onPrimaryContainer = Color(0xFFD6E6FF),
    secondary = Color(0xFF8AB4F8), onSecondary = Color(0xFF00274F),
    secondaryContainer = Color(0xFF273342), onSecondaryContainer = Color(0xFFD6E6FF),
    tertiary = Color(0xFF8AB4F8),
    background = Color(0xFF121212), onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF121212), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF2A2A2A), onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceContainerLowest = Color(0xFF0C0C0C), surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF212121), surfaceContainerHigh = Color(0xFF262626), surfaceContainerHighest = Color(0xFF2E2E2E),
    outline = Color(0xFF6B6B6B), outlineVariant = Color(0xFF333333),
    error = Color(0xFFFF6B60),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0A6CF0), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6FF), onPrimaryContainer = Color(0xFF001B3D),
    secondary = Color(0xFF3A5F94), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3ECFA), onSecondaryContainer = Color(0xFF0B2545),
    background = Color(0xFFF6F7F9), onBackground = Color(0xFF1A1B1E),
    surface = Color(0xFFF6F7F9), onSurface = Color(0xFF1A1B1E),
    surfaceVariant = Color(0xFFE4E6EB), onSurfaceVariant = Color(0xFF5E6168),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF0F1F4), surfaceContainerHighest = Color(0xFFE8E9ED),
    outline = Color(0xFF8C8F96), outlineVariant = Color(0xFFE1E3E8),
    error = Color(0xFFD93025),
)

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF111111), surfaceContainerHigh = Color(0xFF181818), surfaceContainerHighest = Color(0xFF202020),
    outlineVariant = Color(0xFF242424),
)

private val Type = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Medium),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Medium, fontSize = 22.sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.Medium),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.Medium),
    )
}

@Composable
fun isDark(p: Prefs): Boolean = when (p.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }

@Composable
fun SrTheme(p: Prefs, content: @Composable () -> Unit) {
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

/** The red of recording, the same in every palette. */
val RecRed = Color(0xFFFF3B30)
