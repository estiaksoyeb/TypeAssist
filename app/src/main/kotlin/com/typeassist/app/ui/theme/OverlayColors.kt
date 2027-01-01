package com.typeassist.app.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb

/**
 * Material 3 semantic palette for WindowManager-hosted views in
 * [com.typeassist.app.service.OverlayManager] and [com.typeassist.app.voice.FloatingVoiceOverlay].
 *
 * Uses Android 12+ dynamic color when available and falls back to the Color.kt tonal palette.
 */
data class OverlayColors(
    val surface: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val error: Int,
    val onError: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val outlineVariant: Int,
) {
    companion object {
        fun isDarkMode(context: Context): Boolean {
            val nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return nightMode == Configuration.UI_MODE_NIGHT_YES
        }

        fun resolve(context: Context, dark: Boolean = isDarkMode(context)): OverlayColors {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val scheme = runCatching {
                    if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                }.getOrNull()
                if (scheme != null) {
                    return OverlayColors(
                        surface = scheme.surface.toArgb(),
                        surfaceContainerLow = scheme.surfaceContainerLow.toArgb(),
                        surfaceContainer = scheme.surfaceContainer.toArgb(),
                        surfaceContainerHigh = scheme.surfaceContainerHigh.toArgb(),
                        surfaceContainerHighest = scheme.surfaceContainerHighest.toArgb(),
                        onSurface = scheme.onSurface.toArgb(),
                        onSurfaceVariant = scheme.onSurfaceVariant.toArgb(),
                        primary = scheme.primary.toArgb(),
                        onPrimary = scheme.onPrimary.toArgb(),
                        primaryContainer = scheme.primaryContainer.toArgb(),
                        onPrimaryContainer = scheme.onPrimaryContainer.toArgb(),
                        secondaryContainer = scheme.secondaryContainer.toArgb(),
                        onSecondaryContainer = scheme.onSecondaryContainer.toArgb(),
                        tertiaryContainer = scheme.tertiaryContainer.toArgb(),
                        onTertiaryContainer = scheme.onTertiaryContainer.toArgb(),
                        error = scheme.error.toArgb(),
                        onError = scheme.onError.toArgb(),
                        errorContainer = scheme.errorContainer.toArgb(),
                        onErrorContainer = scheme.onErrorContainer.toArgb(),
                        outlineVariant = scheme.outlineVariant.toArgb(),
                    )
                }
            }
            return forDark(dark)
        }

        fun forDark(dark: Boolean): OverlayColors = if (dark) {
            OverlayColors(
                surface = surfaceDark.toArgb(),
                surfaceContainerLow = surfaceContainerLowDark.toArgb(),
                surfaceContainer = surfaceContainerDark.toArgb(),
                surfaceContainerHigh = surfaceContainerHighDark.toArgb(),
                surfaceContainerHighest = surfaceContainerHighestDark.toArgb(),
                onSurface = onSurfaceDark.toArgb(),
                onSurfaceVariant = onSurfaceVariantDark.toArgb(),
                primary = primaryDark.toArgb(),
                onPrimary = onPrimaryDark.toArgb(),
                primaryContainer = primaryContainerDark.toArgb(),
                onPrimaryContainer = onPrimaryContainerDark.toArgb(),
                secondaryContainer = secondaryContainerDark.toArgb(),
                onSecondaryContainer = onSecondaryContainerDark.toArgb(),
                tertiaryContainer = tertiaryContainerDark.toArgb(),
                onTertiaryContainer = onTertiaryContainerDark.toArgb(),
                error = errorDark.toArgb(),
                onError = onErrorDark.toArgb(),
                errorContainer = errorContainerDark.toArgb(),
                onErrorContainer = onErrorContainerDark.toArgb(),
                outlineVariant = outlineVariantDark.toArgb(),
            )
        } else {
            OverlayColors(
                surface = surfaceLight.toArgb(),
                surfaceContainerLow = surfaceContainerLowLight.toArgb(),
                surfaceContainer = surfaceContainerLight.toArgb(),
                surfaceContainerHigh = surfaceContainerHighLight.toArgb(),
                surfaceContainerHighest = surfaceContainerHighestLight.toArgb(),
                onSurface = onSurfaceLight.toArgb(),
                onSurfaceVariant = onSurfaceVariantLight.toArgb(),
                primary = primaryLight.toArgb(),
                onPrimary = onPrimaryLight.toArgb(),
                primaryContainer = primaryContainerLight.toArgb(),
                onPrimaryContainer = onPrimaryContainerLight.toArgb(),
                secondaryContainer = secondaryContainerLight.toArgb(),
                onSecondaryContainer = onSecondaryContainerLight.toArgb(),
                tertiaryContainer = tertiaryContainerLight.toArgb(),
                onTertiaryContainer = onTertiaryContainerLight.toArgb(),
                error = errorLight.toArgb(),
                onError = onErrorLight.toArgb(),
                errorContainer = errorContainerLight.toArgb(),
                onErrorContainer = onErrorContainerLight.toArgb(),
                outlineVariant = outlineVariantLight.toArgb(),
            )
        }
    }
}
