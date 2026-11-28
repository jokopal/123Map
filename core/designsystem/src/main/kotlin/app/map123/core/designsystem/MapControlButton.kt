package app.map123.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Square floating map button (48 dp touch target). */
@Composable
fun MapControlButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        shape = RoundedCornerShape(12.dp),
        color = Color(Tokens.mapControlSurface),
        contentColor = Color(Tokens.onSurface),
        shadowElevation = 3.dp,
        border = BorderStroke(1.dp, Color(Tokens.mapControlOutline)),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = contentDescription) }
    }
}
