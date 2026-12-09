package com.reprise.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * Material 3 with dynamic colour from the wallpaper (spec §5.6, operator ruling). Every supported
 * device has it (minSdk 31), so the Reprise schemes apply when [dynamicColor] is off.
 */
@Composable
fun RepriseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors =
        when {
            dynamicColor && darkTheme -> dynamicDarkColorScheme(context)
            dynamicColor -> dynamicLightColorScheme(context)
            darkTheme -> RepriseDarkColors
            else -> RepriseLightColors
        }
    MaterialTheme(colorScheme = colors, typography = RepriseTypography, content = content)
}
