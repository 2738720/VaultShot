package com.vaultshot.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val VaultDarkColorScheme = darkColorScheme(
    primary = VaultTealPrimary,
    onPrimary = VaultTealOnPrimary,
    primaryContainer = VaultTealContainer,
    onPrimaryContainer = VaultTealOnContainer,
    secondary = VaultIndigoSecondary,
    onSecondary = VaultIndigoOnSecondary,
    secondaryContainer = VaultIndigoContainer,
    onSecondaryContainer = VaultIndigoOnContainer,
    tertiary = VaultAmberTertiary,
    onTertiary = VaultAmberOnTertiary,
    tertiaryContainer = VaultAmberContainer,
    onTertiaryContainer = VaultAmberOnContainer,
    error = VaultCoralError,
    onError = VaultCoralOnError,
    errorContainer = VaultCoralContainer,
    onErrorContainer = VaultCoralOnContainer,
    background = ObsidianBackground,
    onBackground = ObsidianOnSurface,
    surface = ObsidianSurface,
    onSurface = ObsidianOnSurface,
    surfaceVariant = ObsidianSurfaceContainerHigh,
    onSurfaceVariant = ObsidianOnSurfaceVariant,
    surfaceContainerLowest = ObsidianSurfaceContainerLowest,
    surfaceContainerLow = ObsidianSurfaceContainerLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceContainerHigh,
    surfaceContainerHighest = ObsidianSurfaceContainerHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant
)

private val VaultLightColorScheme = lightColorScheme(
    primary = LightVaultPrimary,
    onPrimary = LightVaultOnPrimary,
    primaryContainer = LightVaultPrimaryContainer,
    onPrimaryContainer = LightVaultOnPrimaryContainer,
    secondary = LightVaultSecondary,
    onSecondary = LightVaultOnSecondary,
    secondaryContainer = LightVaultSecondaryContainer,
    onSecondaryContainer = LightVaultOnSecondaryContainer,
    tertiary = LightVaultTertiary,
    onTertiary = LightVaultOnTertiary,
    tertiaryContainer = LightVaultTertiaryContainer,
    onTertiaryContainer = LightVaultOnTertiaryContainer,
    error = LightVaultError,
    onError = LightVaultOnError,
    errorContainer = LightVaultErrorContainer,
    onErrorContainer = LightVaultOnErrorContainer,
    background = LightVaultBackground,
    onBackground = LightVaultOnSurface,
    surface = LightVaultSurface,
    onSurface = LightVaultOnSurface,
    surfaceVariant = LightVaultSurfaceContainer,
    onSurfaceVariant = LightVaultOnSurfaceVariant,
    surfaceContainerLow = LightVaultSurfaceContainerLow,
    surfaceContainer = LightVaultSurfaceContainer,
    surfaceContainerHigh = LightVaultSurfaceContainerHigh,
    outline = LightVaultOutline,
    outlineVariant = LightVaultOutlineVariant
)

val VaultShotShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun VaultShotTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> VaultDarkColorScheme
        else -> VaultLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = VaultShotTypography,
        shapes = VaultShotShapes,
        content = content
    )
}
