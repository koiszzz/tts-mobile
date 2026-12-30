package com.voicebox.tts.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldOnPrimary,
    primaryContainer = EmeraldPrimaryContainer,
    onPrimaryContainer = EmeraldOnPrimaryContainer,
    secondary = CobaltSecondary,
    onSecondary = CobaltOnSecondary,
    secondaryContainer = CobaltSecondaryContainer,
    onSecondaryContainer = CobaltOnSecondaryContainer,
    error = ErrorColor,
    onError = EmeraldOnPrimary,
    errorContainer = ErrorContainer,
    onErrorContainer = OnErrorContainer,
    background = MistBackground,
    onBackground = OnSurfaceDark,
    surface = MistSurface,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceVariantMint,
    onSurfaceVariant = OnSurfaceVariantMuted,
    outline = OutlineMuted,
    outlineVariant = OutlineHairline
)

private val DarkColors = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkBackground,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkOutline,
    onSurfaceVariant = OutlineHairline,
    outlineVariant = DarkOutline
)

private val VoiceBoxShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun VoiceBoxTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = VoiceBoxTypography,
        shapes = VoiceBoxShapes,
        content = content
    )
}
