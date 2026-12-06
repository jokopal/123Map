package app.map123.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color

fun colorSchemeOf(p: Palette): ColorScheme {
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = Color(p.primary),
        onPrimary = Color(p.onPrimary),
        primaryContainer = Color(p.primaryContainer),
        onPrimaryContainer = Color(p.onPrimaryContainer),
        secondary = Color(p.secondary),
        onSecondary = Color(p.onSecondary),
        secondaryContainer = Color(p.primaryContainer),
        onSecondaryContainer = Color(p.onPrimaryContainer),
        surface = Color(p.surface),
        onSurface = Color(p.onSurface),
        surfaceVariant = Color(p.stripSurface),
        onSurfaceVariant = Color(p.onSurfaceVariant),
        surfaceContainerLowest = Color(p.surface),
        surfaceContainerLow = Color(p.stripSurface),
        surfaceContainer = Color(p.stripSurface),
        surfaceContainerHigh = Color(p.stripSurface),
        surfaceContainerHighest = Color(p.stripSurface),
        outline = Color(p.outline),
        outlineVariant = Color(p.stripDivider),
        background = Color(p.surface),
        onBackground = Color(p.onSurface),
    )
}

/** Light by default: the GNSS strip and map controls must stay readable in sunlight. */
@Composable
fun MapTheme(mode: ThemeMode = ThemeMode.LIGHT, content: @Composable () -> Unit) {
    val palette = paletteFor(mode, isSystemInDarkTheme())
    SideEffect { if (Tokens.palette != palette) Tokens.palette = palette }
    MaterialTheme(colorScheme = colorSchemeOf(palette), typography = MapTypography, content = content)
}
