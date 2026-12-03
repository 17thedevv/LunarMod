package com.lunarmod.app.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Night = darkColorScheme(
    primary = Color(0xFFBDB0FF), onPrimary = Color(0xFF21144B),
    primaryContainer = Color(0xFF33285B), onPrimaryContainer = Color(0xFFE8DEFF),
    background = Color(0xFF0B0D12), onBackground = Color(0xFFF5F7FA),
    surface = Color(0xFF141821), onSurface = Color(0xFFF5F7FA),
    surfaceVariant = Color(0xFF252A39), onSurfaceVariant = Color(0xFFB1B9CB),
    surfaceContainer = Color(0xFF191E2A), outline = Color(0xFF7D8599),
    tertiary = Color(0xFF71DEAD), onTertiaryContainer = Color(0xFFA8F6D1),
    tertiaryContainer = Color(0xFF103929),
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
