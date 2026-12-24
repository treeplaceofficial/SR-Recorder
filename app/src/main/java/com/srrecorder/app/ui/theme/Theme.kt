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

import androidx.compose.ui.unit.dp

/** Zenkai signature accent (electric indigo); crimson red is reserved strictly for active recording. */
val Blue = Color(0xFF4F6EF7)

/** Shared shape and border tokens for Zenkai cards and surfaces. */
object ZenkaiTokens {
    val CardRadius = 20.dp
    val PillRadius = 24.dp
    val Hairline = 1.dp
}

private val Dark = darkColorScheme(
    primary = Color(0xFF7C96FF), onPrimary = Color(0xFF0A1647),
    primaryContainer = Color(0xFF1A2859), onPrimaryContainer = Color(0xFFDEE6FF),
    secondary = Color(0xFF9AA8CC), onSecondary = Color(0xFF131D36),
    secondaryContainer = Color(0xFF1E2433), onSecondaryContainer = Color(0xFFDCE3F5),
    tertiary = Color(0xFF6DD5FA),
    background = Color(0xFF0B0D12), onBackground = Color(0xFFF0F2F7),
    surface = Color(0xFF0B0D12), onSurface = Color(0xFFF0F2F7),
    surfaceVariant = Color(0xFF232834), onSurfaceVariant = Color(0xFF9BA3B4),
    surfaceContainerLowest = Color(0xFF080A0E), surfaceContainerLow = Color(0xFF10131B),
    surfaceContainer = Color(0xFF151923), surfaceContainerHigh = Color(0xFF1C212E), surfaceContainerHighest = Color(0xFF252B3B),
    outline = Color(0xFF5A6275), outlineVariant = Color(0xFF262C3B),
    error = Color(0xFFFF6B60),
)

private val Light = lightColorScheme(
    primary = Color(0xFF3E5CE6), onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF), onPrimaryContainer = Color(0xFF0F1F66),
    secondary = Color(0xFF475569), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EDF6), onSecondaryContainer = Color(0xFF1E293B),
    tertiary = Color(0xFF0284C7),
    background = Color(0xFFF4F6FA), onBackground = Color(0xFF111520),
    surface = Color(0xFFF4F6FA), onSurface = Color(0xFF111520),
    surfaceVariant = Color(0xFFE5E9F2), onSurfaceVariant = Color(0xFF525B6D),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF0F3F8), surfaceContainerHighest = Color(0xFFE6EAF2),
    outline = Color(0xFF8A94A6), outlineVariant = Color(0xFFDDE2EC),
    error = Color(0xFFD93025),
)

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF08090C),
    surfaceContainer = Color(0xFF101216), surfaceContainerHigh = Color(0xFF171A20), surfaceContainerHighest = Color(0xFF20242C),
    outlineVariant = Color(0xFF232730),
)

private val Type = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, letterSpacing = (-0.15).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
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
