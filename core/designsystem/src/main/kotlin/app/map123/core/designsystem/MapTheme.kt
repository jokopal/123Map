package app.map123.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Light scheme only for now: the GNSS strip and map controls stay light for sunlight readability.
 * A dark scheme (TokensDark in the brand proposal) needs the components to read colours from the theme first.
 */
private val MapColorScheme = lightColorScheme(
    primary = Color(Tokens.primary),
    onPrimary = Color(Tokens.onPrimary),
    primaryContainer = Color(Tokens.primaryContainer),
    onPrimaryContainer = Color(Tokens.onPrimaryContainer),
    secondary = Color(Tokens.secondary),
    onSecondary = Color(Tokens.onSecondary),
    secondaryContainer = Color(Tokens.primaryContainer),
    onSecondaryContainer = Color(Tokens.onPrimaryContainer),
    surface = Color(Tokens.surface),
    onSurface = Color(Tokens.onSurface),
    onSurfaceVariant = Color(Tokens.onSurfaceVariant),
    outline = Color(Tokens.outline),
    outlineVariant = Color(Tokens.stripDivider),
    background = Color(Tokens.surface),
    onBackground = Color(Tokens.onSurface),
)

@Composable
fun MapTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MapColorScheme, typography = MapTypography, content = content)
}
