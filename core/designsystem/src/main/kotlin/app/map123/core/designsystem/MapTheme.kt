package app.map123.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val MapColorScheme = lightColorScheme(
    primary = Color(Tokens.primary),
    onPrimary = Color(Tokens.onPrimary),
    surface = Color(Tokens.surface),
    onSurface = Color(Tokens.onSurface),
)

@Composable
fun MapTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MapColorScheme, content = content)
}
