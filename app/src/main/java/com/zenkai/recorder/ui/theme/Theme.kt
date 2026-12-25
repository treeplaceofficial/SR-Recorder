package com.zenkai.recorder.ui.theme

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenkai.recorder.core.Prefs

/** Mandatory Zenkai UI/UX design tokens (Section 4.2 — dark-first, calm, professional). */
val ZenkaiAccent = Color(0xFFC94A4A)
val ZenkaiAccentPressed = Color(0xFFB03E3E)
val ZenkaiAccentText = Color(0xFFE57373)
val ZenkaiAccentSubtle = Color(0x24C94A4A)
val ZenkaiSuccess = Color(0xFF66BB6A)
val ZenkaiWarning = Color(0xFFE0A84B)
val ZenkaiDanger = Color(0xFFB3261E)

/** Kept aliased for existing callers (primary record button and CTA). */
val ZenkaiCrimson = ZenkaiAccent
val Blue = ZenkaiAccent

/** Shared shape and spacing tokens (Section 4.4 — consistent 20dp cards, 16dp margins). */
object ZenkaiTokens {
    val CardRadius = 20.dp
    val PillRadius = 22.dp
    val Hairline = 1.dp
    val ScreenPadding = 16.dp
}

private val Dark = darkColorScheme(
    primary = ZenkaiAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2C1717),
    onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFFD4D4D8),
    onSecondary = Color(0xFF161618),
    secondaryContainer = Color(0xFF222226),
    onSecondaryContainer = Color(0xFFFFFFFF),
    tertiary = ZenkaiAccentText,
    background = Color(0xFF0B0B0C),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF0B0B0C),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF1C1C1F),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF080809),
    surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Color(0xFF161618),
    surfaceContainerHigh = Color(0xFF222226),
    surfaceContainerHighest = Color(0xFF2A2A2E),
    outline = Color(0xFF71717A),
    outlineVariant = Color(0xFF2A2A2E),
    error = Color(0xFFE57373),
    onError = Color(0xFF1C0909),
)

private val Light = lightColorScheme(
    primary = Color(0xFFB83E3E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFCE8E8),
    onPrimaryContainer = Color(0xFF3E0A0A),
    secondary = Color(0xFF4B4B52),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAEAEF),
    onSecondaryContainer = Color(0xFF18181B),
    tertiary = Color(0xFF6B6B73),
    background = Color(0xFFF4F4F6),
    onBackground = Color(0xFF111113),
    surface = Color(0xFFF4F4F6),
    onSurface = Color(0xFF111113),
    surfaceVariant = Color(0xFFE6E6EB),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAFAFC),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEEEEF2),
    surfaceContainerHighest = Color(0xFFE4E4EA),
    outline = Color(0xFF8A8A94),
    outlineVariant = Color(0xFFDDDDE4),
    error = ZenkaiDanger,
)

private fun ColorScheme.black() = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0B),
    surfaceContainer = Color(0xFF111113),
    surfaceContainerHigh = Color(0xFF1B1B1E),
    surfaceContainerHighest = Color(0xFF242428),
    outlineVariant = Color(0xFF242428),
)

private val Type = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontSize = 25.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
        titleLarge = t.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp),
        titleMedium = t.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.15.sp),
        bodyLarge = t.bodyLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
        bodyMedium = t.bodyMedium.copy(fontSize = 14.sp),
        bodySmall = t.bodySmall.copy(fontSize = 13.sp),
        labelLarge = t.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun isDark(p: Prefs): Boolean = when (p.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }

@Composable
fun ZenkaiTheme(p: Prefs, content: @Composable () -> Unit) {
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

/** Active recording indicator red. */
val RecRed = Color(0xFFE53935)
