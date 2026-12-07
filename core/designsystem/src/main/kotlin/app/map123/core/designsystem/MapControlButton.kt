package app.map123.core.designsystem

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One-pixel outline used on every floating element. */
val HairlineBorder: BorderStroke get() = BorderStroke(Dp.Hairline, Color(Tokens.hairline))

val MapControlShape = RoundedCornerShape(12.dp)

/** 48 dp, or 60 dp for gloves in the contrast theme. */
fun controlSize(): Dp = if (Tokens.large) 60.dp else 48.dp

/** One physical pixel as a size (Dp.Hairline is 0 dp outside of borders). */
@Composable
fun hairline(): Dp = with(LocalDensity.current) { 1.toDp() }

/** Square floating map button (48 dp touch target), glass surface with a hairline edge. */
@Composable
fun MapControlButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(controlSize()),
        shape = MapControlShape,
        color = Color(Tokens.glass),
        contentColor = Color(Tokens.onSurface),
        shadowElevation = 1.dp,
        border = HairlineBorder,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = contentDescription) }
    }
}

/** A map button; [content] draws instead of [icon] (a needle that turns), [selected] fills it with the brand colour. */
data class ControlAction(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val content: (@Composable () -> Unit)? = null,
)

/** Several map buttons in one hairline card, split by hairlines (e.g. zoom in / zoom out). */
@Composable
fun MapControlGroup(actions: List<ControlAction>, modifier: Modifier = Modifier, vertical: Boolean = true) {
    Surface(
        modifier = modifier,
        shape = MapControlShape,
        color = Color(Tokens.glass),
        contentColor = Color(Tokens.onSurface),
        shadowElevation = 1.dp,
        border = HairlineBorder,
    ) {
        val cells: @Composable () -> Unit = {
            actions.forEachIndexed { i, a ->
                if (i > 0) {
                    val line = Modifier.background(Color(Tokens.hairline))
                    Box(if (vertical) line.width(28.dp).height(hairline()) else line.height(28.dp).width(hairline()))
                }
                IconButton(
                    onClick = a.onClick,
                    modifier = Modifier.size(controlSize()).semantics { contentDescription = a.contentDescription },
                    colors = if (a.selected) {
                        IconButtonDefaults.iconButtonColors(containerColor = Color(Tokens.primary), contentColor = Color(Tokens.onPrimary))
                    } else {
                        IconButtonDefaults.iconButtonColors(contentColor = Color(Tokens.onSurface))
                    },
                ) { a.content?.invoke() ?: Icon(a.icon, contentDescription = null) }
            }
        }
        if (vertical) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { cells() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) { cells() }
        }
    }
}
