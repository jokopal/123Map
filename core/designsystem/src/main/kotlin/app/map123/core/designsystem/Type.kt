package app.map123.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Variable font: one file, each weight picked through the wght axis (API 26+, our minSdk). */
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int) = FontFamily(
    weights.map { w ->
        Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

/** Atkinson Hyperlegible Next (OFL): UI text, built for low vision and glare. */
val UiFont: FontFamily = variable(R.font.atkinson_next, 400, 500, 600, 700)

/** Atkinson Hyperlegible Mono (OFL): coordinates, accuracies, counts. Slashed zero, distinct 1/l/I, equal-width digits. */
val NumberFont: FontFamily = variable(R.font.atkinson_mono, 400, 500, 600)

/** Number styles that Material has no slot for (brand doc §5). */
object NumberType {
    val coordLarge = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight(600), fontSize = 20.sp, lineHeight = 26.sp)
    val coordMedium = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight(500), fontSize = 15.sp, lineHeight = 20.sp)
    val coordSmall = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight(500), fontSize = 12.sp, lineHeight = 16.sp)
}

private fun ui(size: Int, line: Int, weight: Int) =
    TextStyle(fontFamily = UiFont, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp)

internal val MapTypography = Typography().let { base ->
    base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = UiFont),
        displayMedium = base.displayMedium.copy(fontFamily = UiFont),
        displaySmall = base.displaySmall.copy(fontFamily = UiFont),
        headlineLarge = base.headlineLarge.copy(fontFamily = UiFont),
        headlineMedium = base.headlineMedium.copy(fontFamily = UiFont),
        headlineSmall = base.headlineSmall.copy(fontFamily = UiFont),
        titleLarge = ui(22, 28, 700),
        titleMedium = ui(18, 24, 600),
        titleSmall = ui(14, 20, 700),
        bodyLarge = ui(16, 24, 400),
        bodyMedium = ui(14, 20, 400),
        bodySmall = ui(12, 16, 400),
        labelLarge = ui(14, 20, 600),
        labelMedium = ui(12, 16, 700),
        labelSmall = ui(11, 16, 600),
    )
}
