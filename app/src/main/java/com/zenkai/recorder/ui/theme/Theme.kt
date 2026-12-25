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
import androidx.compose.ui.unit.sp
import com.zenkai.recorder.core.Prefs

import androidx.compose.ui.unit.dp

/** Zenkai signature crimson matching the app icon; kept aliased as Blue for existing callers. */
val ZenkaiCrimson = Color(0xFFE5252A)
val Blue = ZenkaiCrimson
/** Semantic success color for granted permissions, healthy background checks, and verified updates. */
val ZenkaiSuccess = Color(0xFF30D158)

/** Shared shape and border tokens for Zenkai cards and surfaces. */
object ZenkaiTokens {
    val CardRadius = 16.dp
    val PillRadius = 20.dp
    val Hairline = 1.dp
}

private val Dark = darkColorScheme(
    primary = Color(0xFFFF453A), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3A1215), onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFFD0D5E0), onSecondary = Color(0xFF14161D),
    secondaryContainer = Color(0xFF1D202A), onSecondaryContainer = Color(0xFFE4E7F0),
    tertiary = Color(0xFF9EA6B8),
    background = Color(0xFF0A0B0F), onBackground = Color(0xFFF2F4F8),
    surface = Color(0xFF0A0B0F), onSurface = Color(0xFFF2F4F8),
    surfaceVariant = Color(0xFF21242E), onSurfaceVariant = Color(0xFF9AA1B0),
    surfaceContainerLowest = Color(0xFF07080B), surfaceContainerLow = Color(0xFF0F1117),
    surfaceContainer = Color(0xFF14161E), surfaceContainerHigh = Color(0xFF1B1E28), surfaceContainerHighest = Color(0xFF242834),
    outline = Color(0xFF5A6070), outlineVariant = Color(0xFF262A36),
    error = Color(0xFFFF6B60),
)

private val Light = lightColorScheme(
    primary = Color(0xFFD92126), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE2E0), onPrimaryContainer = Color(0xFF410004),
    secondary = Color(0xFF454B59), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EBF2), onSecondaryContainer = Color(0xFF1A1E28),
    tertiary = Color(0xFF5B6375),
    background = Color(0xFFF4F5F8), onBackground = Color(0xFF11131A),
    surface = Color(0xFFF4F5F8), onSurface = Color(0xFF11131A),
    surfaceVariant = Color(0xFFE5E8F0), onSurfaceVariant = Color(0xFF545B6B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFEEF0F5), surfaceContainerHighest = Color(0xFFE4E7EF),
    outline = Color(0xFF8A91A0), outlineVariant = Color(0xFFDCDEE6),
    error = Color(0xFFD93025),
)

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF08090C),
    surfaceContainer = Color(0xFF0F1014), surfaceContainerHigh = Color(0xFF16181F), surfaceContainerHighest = Color(0xFF1F222B),
    outlineVariant = Color(0xFF22252E),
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

/** The red of recording, the same in every palette. */
val RecRed = Color(0xFFFF3B30)
