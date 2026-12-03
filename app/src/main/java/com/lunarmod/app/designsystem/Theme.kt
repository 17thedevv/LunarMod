package com.lunarmod.app.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Night = darkColorScheme(
    primary = Color(0xFF45D7B6), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF0D4037), onPrimaryContainer = Color(0xFFB2F3E2),
    background = Color(0xFF07111E), onBackground = Color(0xFFF2F6FB),
    surface = Color(0xFF0D1B2A), onSurface = Color(0xFFF2F6FB),
    surfaceVariant = Color(0xFF243548), onSurfaceVariant = Color(0xFFA6B7C9),
    surfaceContainer = Color(0xFF102030), outline = Color(0xFF52677C),
    tertiary = Color(0xFF45D7B6), onTertiaryContainer = Color(0xFFB2F3E2),
    tertiaryContainer = Color(0xFF10483C),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF5C2123), onErrorContainer = Color(0xFFFFDAD6),
)

private val Day = lightColorScheme(
    primary = Color(0xFF5241A2), onPrimary = Color.White,
    primaryContainer = Color(0xFFE8DEFF), onPrimaryContainer = Color(0xFF20124C),
    background = Color(0xFFF8F7FC), onBackground = Color(0xFF19202A),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF19202A),
    surfaceVariant = Color(0xFFE8E5F2), onSurfaceVariant = Color(0xFF454657),
    tertiary = Color(0xFF176445), tertiaryContainer = Color(0xFFC5F4DD),
    onTertiaryContainer = Color(0xFF103C2B),
)

@Composable
fun LunarModTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Night else Day, typography = Typography(), content = content)
}
