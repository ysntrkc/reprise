package com.reprise.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.reprise.app.R

private fun flex(
    weight: FontWeight,
    width: Float = 100f,
) = Font(
    R.font.roboto_flex,
    weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight), FontVariation.width(width)),
)

/** Roboto Flex, bundled: one variable file serves every weight. */
val RobotoFlex =
    FontFamily(
        flex(FontWeight.Normal),
        flex(FontWeight.Medium),
        flex(FontWeight.SemiBold),
        flex(FontWeight.Bold),
    )

/** The frames widen the brand title (wdth 125) and headlines (wdth 115). */
private val RobotoFlexWide = FontFamily(flex(FontWeight.Bold, 125f))
private val RobotoFlexHeadline = FontFamily(flex(FontWeight.SemiBold, 115f))

internal val StatsDisplayNumbers = FontFamily(flex(FontWeight.Bold, 80f))

private val base = Typography()

/** The M3 type scale in Roboto Flex; display and headline sizes take the frames' widths and weights. */
val RepriseTypography =
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = RobotoFlexWide, fontWeight = FontWeight.Bold),
        displayMedium = base.displayMedium.copy(fontFamily = RobotoFlexWide, fontWeight = FontWeight.Bold),
        displaySmall = base.displaySmall.copy(fontFamily = RobotoFlexWide, fontWeight = FontWeight.Bold),
        headlineLarge = base.headlineLarge.copy(fontFamily = RobotoFlexHeadline, fontWeight = FontWeight.SemiBold),
        headlineMedium = base.headlineMedium.copy(fontFamily = RobotoFlexHeadline, fontWeight = FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.copy(fontFamily = RobotoFlexHeadline, fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontFamily = RobotoFlex),
        titleMedium = base.titleMedium.copy(fontFamily = RobotoFlex),
        titleSmall = base.titleSmall.copy(fontFamily = RobotoFlex),
        bodyLarge = base.bodyLarge.copy(fontFamily = RobotoFlex),
        bodyMedium = base.bodyMedium.copy(fontFamily = RobotoFlex),
        bodySmall = base.bodySmall.copy(fontFamily = RobotoFlex),
        labelLarge = base.labelLarge.copy(fontFamily = RobotoFlex),
        labelMedium = base.labelMedium.copy(fontFamily = RobotoFlex),
        labelSmall = base.labelSmall.copy(fontFamily = RobotoFlex),
    )
