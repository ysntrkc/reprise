package com.reprise.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/*
 * The Reprise schemes, used when dynamic colour is off. Both are Material's tonal-spot schemes from the
 * Signal seed #FF5B1A with the brand put back on the primary roles. Dark: the values of the approved
 * Android design frames. Light: no frame exists, so the
 * primary is the PWA day theme's `signal-text` #AB3307 and the container its `signal-tint`, because
 * M3's primary is also a text colour and the fill orange is under 4.5:1 on white. ThemeTest checks
 * every pair the frames draw.
 */

val RepriseDarkColors =
    darkColorScheme(
        primary = Color(0xFFFF5B1A),
        onPrimary = Color(0xFF1F0700),
        primaryContainer = Color(0xFF5C1D00),
        onPrimaryContainer = Color(0xFFFFDBCF),
        inversePrimary = Color(0xFF8F4C35),
        secondary = Color(0xFFE7BDB0),
        onSecondary = Color(0xFF442A21),
        secondaryContainer = Color(0xFF5D4036),
        onSecondaryContainer = Color(0xFFFFDBCF),
        tertiary = Color(0xFFD7C68D),
        onTertiary = Color(0xFF3A3005),
        tertiaryContainer = Color(0xFF51461A),
        onTertiaryContainer = Color(0xFFF4E2A7),
        background = Color(0xFF1A110E),
        onBackground = Color(0xFFF1DFD9),
        surface = Color(0xFF1A110E),
        onSurface = Color(0xFFF1DFD9),
        surfaceVariant = Color(0xFF53433E),
        onSurfaceVariant = Color(0xFFD8C2BA),
        surfaceTint = Color(0xFFFF5B1A),
        inverseSurface = Color(0xFFF1DFDA),
        inverseOnSurface = Color(0xFF392E2B),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFFA08D86),
        outlineVariant = Color(0xFF53433E),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF423733),
        surfaceDim = Color(0xFF1A110E),
        surfaceContainerLowest = Color(0xFF140C0A),
        surfaceContainerLow = Color(0xFF231915),
        surfaceContainer = Color(0xFF271D19),
        surfaceContainerHigh = Color(0xFF322823),
        surfaceContainerHighest = Color(0xFF3D322D),
    )

val RepriseLightColors =
    lightColorScheme(
        primary = Color(0xFFAB3307),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFBE2D5),
        onPrimaryContainer = Color(0xFF723520),
        inversePrimary = Color(0xFFFFB59D),
        secondary = Color(0xFF77574D),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDBD0),
        onSecondaryContainer = Color(0xFF5D4036),
        tertiary = Color(0xFF6A5E2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF4E2A7),
        onTertiaryContainer = Color(0xFF51461A),
        background = Color(0xFFFFF8F6),
        onBackground = Color(0xFF231917),
        surface = Color(0xFFFFF8F6),
        onSurface = Color(0xFF231917),
        surfaceVariant = Color(0xFFF5DED7),
        onSurfaceVariant = Color(0xFF53433F),
        surfaceTint = Color(0xFFAB3307),
        inverseSurface = Color(0xFF392E2B),
        inverseOnSurface = Color(0xFFFFEDE8),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF93000A),
        outline = Color(0xFF85736E),
        outlineVariant = Color(0xFFD8C2BB),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFFFFF8F6),
        surfaceDim = Color(0xFFE8D6D1),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFF1ED),
        surfaceContainer = Color(0xFFFCEAE5),
        surfaceContainerHigh = Color(0xFFF7E4DF),
        surfaceContainerHighest = Color(0xFFF1DFDA),
    )
