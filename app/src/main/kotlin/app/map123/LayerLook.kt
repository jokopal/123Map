package app.map123

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.model.AttributeField
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.model.PointShape
import app.map123.feature.map.MapData
import app.map123.feature.map.PointIcon
import kotlin.math.roundToInt

private val SHAPES = listOf(
    PointShape.CIRCLE to R.string.shape_circle, PointShape.CIRCLE_FILL to R.string.shape_circle_fill,
    PointShape.TRIANGLE to R.string.shape_triangle, PointShape.SQUARE to R.string.shape_square,
)

/** Style of an existing layer (P-02): symbol or line and fill, group, label. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LayerLook(layer: Layer, fields: List<AttributeField>, onPickSymbol: ((ByteArray) -> Unit) -> Unit, onChange: (Layer) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (layer.geometryType == GeometryType.POINT) {
            Text(stringResource(R.string.look_symbol), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SHAPES.forEach { (shape, label) ->
                    FilterChip(
                        layer.pngSymbol == null && layer.pointShape == shape, { onChange(layer.copy(pointShape = shape, pngSymbol = null)) },
                        { Text(stringResource(label)) }, Modifier.testTag("shape_${shape.name}"),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val density = LocalDensity.current.density
                if (layer.pngSymbol != null) {
                    Image(remember(layer.pngSymbol) { PointIcon.of(layer).bitmap(density).asImageBitmap() }, null, Modifier.size(28.dp))
                }
                OutlinedButton({ onPickSymbol { onChange(layer.copy(pngSymbol = it)) } }, Modifier.testTag("symbol_pick")) { Text(stringResource(R.string.look_pick_image)) }
            }
        } else {
            Text(stringResource(R.string.look_line_width, layer.lineWidth.roundToInt()), style = MaterialTheme.typography.labelLarge)
            Slider(layer.lineWidth, { onChange(layer.copy(lineWidth = it.roundToInt().toFloat())) }, Modifier.testTag("line_width"), valueRange = 1f..12f, steps = 10)
        }
        if (layer.geometryType == GeometryType.POLYGON) {
            val alpha = (layer.fillColor ushr 24) / 255f
            Text(stringResource(R.string.look_fill, (alpha * 100).roundToInt()), style = MaterialTheme.typography.labelLarge)
            Slider(
                alpha, { onChange(layer.copy(fillColor = (layer.fillColor and 0x00FFFFFF) or ((it * 255).roundToInt() shl 24))) },
                Modifier.testTag("fill_alpha"),
            )
        }
        OutlinedTextField(
            layer.group, { onChange(layer.copy(group = it)) }, Modifier.fillMaxWidth().testTag("layer_group"),
            label = { Text(stringResource(R.string.look_group)) }, singleLine = true,
        )
        LabelPicker(layer, fields) { onChange(layer.copy(labelFieldUuid = it)) }
    }
}

@Composable
private fun LabelPicker(layer: Layer, fields: List<AttributeField>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val none = stringResource(R.string.look_label_none)
    val options = listOf(null to none, MapData.LABEL_NAME to stringResource(R.string.form_name)) + fields.filter { !it.type.isMedia }.map { it.meta.uuid to it.name }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.look_label), style = MaterialTheme.typography.labelLarge)
        Box {
            TextButton({ open = true }, Modifier.testTag("label_pick")) { Text(options.firstOrNull { it.first == layer.labelFieldUuid }?.second ?: none) }
            DropdownMenu(open, { open = false }) {
                options.forEach { (id, text) -> DropdownMenuItem({ Text(text) }, { open = false; onPick(id) }, Modifier.testTag("label_$text")) }
            }
        }
    }
}
