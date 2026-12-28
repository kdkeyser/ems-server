@file:OptIn(ExperimentalTextApi::class)

package io.konektis.ems.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.konektis.ems.R

/** One file with every weight. Its license is in android/licenses/. */
private val Manrope = FontFamily(
    listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)
        .map { Font(R.font.manrope, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

/** `tnum`: all digits are equally wide, so that a number that changes doesn't make the text next to it move. */
private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) =
    TextStyle(fontFamily = Manrope, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp, fontFeatureSettings = "tnum")

val EmsTypography = Typography(
    displayLarge = style(40, 46, FontWeight.ExtraBold, -1.0),
    displayMedium = style(34, 42, FontWeight.ExtraBold, -0.8),
    displaySmall = style(28, 36, FontWeight.ExtraBold, -0.5),
    headlineLarge = style(28, 36, FontWeight.ExtraBold, -0.5),
    headlineMedium = style(24, 32, FontWeight.Bold, -0.3),
    headlineSmall = style(22, 28, FontWeight.ExtraBold, -0.3),
    titleLarge = style(24, 32, FontWeight.Bold, -0.3),
    titleMedium = style(18, 22, FontWeight.Bold),
    titleSmall = style(15, 20, FontWeight.Bold),
    bodyLarge = style(16, 22, FontWeight.Medium),
    bodyMedium = style(14, 20, FontWeight.SemiBold),
    bodySmall = style(13, 17, FontWeight.SemiBold),
    labelLarge = style(16, 20, FontWeight.Bold),
    labelMedium = style(12, 16, FontWeight.SemiBold),
    labelSmall = style(13, 18, FontWeight.Bold),
)
