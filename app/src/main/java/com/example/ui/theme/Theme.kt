package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = OnEmerald,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = OnEmeraldContainer,
    secondary = SaffronSecondary,
    onSecondary = OnSaffron,
    secondaryContainer = SaffronContainer,
    onSecondaryContainer = OnSaffronContainer,
    tertiary = SlateTertiary,
    tertiaryContainer = SlateContainer,
    onTertiaryContainer = OnSlateContainer,
    background = IvoryBackground,
    onBackground = OnWarmInk,
    surface = CreamSurface,
    onSurface = OnWarmInk,
    surfaceVariant = WarmMutedSurface,
    onSurfaceVariant = OnWarmMuted,
    surfaceContainerLow = WarmCardSurface,
    surfaceContainer = WarmMutedSurface,
    outline = WarmOutline,
    error = PriorityUrgent
)

private val DarkColors = darkColorScheme(
    primary = DarkEmeraldPrimary,
    onPrimary = DarkOnEmerald,
    primaryContainer = DarkEmeraldContainer,
    onPrimaryContainer = DarkOnEmeraldContainer,
    secondary = DarkSaffronSecondary,
    onSecondary = DarkOnSaffron,
    secondaryContainer = DarkSaffronContainer,
    onSecondaryContainer = DarkOnSaffronContainer,
    background = DarkObsidianBackground,
    onBackground = DarkOnInk,
    surface = DarkSurface,
    onSurface = DarkOnInk,
    surfaceVariant = DarkMutedSurface,
    onSurfaceVariant = DarkOnMuted,
    surfaceContainerLow = DarkCardSurface,
    surfaceContainer = DarkMutedSurface,
    outline = DarkOutline,
    error = PriorityUrgent
)

val RemindMeShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun RemindMeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = RemindMeTypography,
        shapes = RemindMeShapes,
        content = content
    )
}
