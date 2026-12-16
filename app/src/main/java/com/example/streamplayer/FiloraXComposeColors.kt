package com.example.streamplayer

import android.content.res.Configuration
import android.view.View
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors

/** Use the host's resolved FiloraX palette for both native and Compose views. */
internal fun filoraXColorScheme(host: View): ColorScheme {
    val night = host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    val defaults = if (night) darkColorScheme() else lightColorScheme()
    fun color(attr: Int, fallback: Color): Color =
        Color(MaterialColors.getColor(host, attr, android.graphics.Color.TRANSPARENT))
            .takeUnless { it == Color.Transparent } ?: fallback
    val surface = color(MaterialR.attr.colorSurface, defaults.surface)
    val onSurface = color(MaterialR.attr.colorOnSurface, defaults.onSurface)
    val primary = color(androidx.appcompat.R.attr.colorPrimary, defaults.primary)
    return defaults.copy(
        background = surface,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        primary = primary,
        surfaceTint = primary,
        inverseSurface = color(MaterialR.attr.colorSurfaceInverse, defaults.inverseSurface),
        inverseOnSurface = color(MaterialR.attr.colorOnSurfaceInverse, defaults.inverseOnSurface),
        inversePrimary = color(MaterialR.attr.colorPrimaryInverse, defaults.inversePrimary),
        onPrimary = color(MaterialR.attr.colorOnPrimary, defaults.onPrimary),
        primaryContainer = color(MaterialR.attr.colorPrimaryContainer, defaults.primaryContainer),
        onPrimaryContainer = color(MaterialR.attr.colorOnPrimaryContainer, defaults.onPrimaryContainer),
        secondary = color(MaterialR.attr.colorSecondary, defaults.secondary),
        onSecondary = color(MaterialR.attr.colorOnSecondary, defaults.onSecondary),
        secondaryContainer = color(MaterialR.attr.colorSecondaryContainer, defaults.secondaryContainer),
        onSecondaryContainer = color(MaterialR.attr.colorOnSecondaryContainer, defaults.onSecondaryContainer),
        tertiary = color(MaterialR.attr.colorTertiary, defaults.tertiary),
        onTertiary = color(MaterialR.attr.colorOnTertiary, defaults.onTertiary),
        tertiaryContainer = color(MaterialR.attr.colorTertiaryContainer, defaults.tertiaryContainer),
        onTertiaryContainer = color(MaterialR.attr.colorOnTertiaryContainer, defaults.onTertiaryContainer),
        error = color(androidx.appcompat.R.attr.colorError, defaults.error),
        onError = color(MaterialR.attr.colorOnError, defaults.onError),
        errorContainer = color(MaterialR.attr.colorErrorContainer, defaults.errorContainer),
        onErrorContainer = color(MaterialR.attr.colorOnErrorContainer, defaults.onErrorContainer),
        surfaceVariant = color(MaterialR.attr.colorSurfaceVariant, defaults.surfaceVariant),
        onSurfaceVariant = color(MaterialR.attr.colorOnSurfaceVariant, defaults.onSurfaceVariant),
        outline = color(MaterialR.attr.colorOutline, defaults.outline),
        outlineVariant = color(MaterialR.attr.colorOutlineVariant, defaults.outlineVariant),
        surfaceDim = color(MaterialR.attr.colorSurfaceDim, defaults.surfaceDim),
        surfaceBright = color(MaterialR.attr.colorSurfaceBright, defaults.surfaceBright),
        surfaceContainerLowest = color(MaterialR.attr.colorSurfaceContainerLowest, defaults.surfaceContainerLowest),
        surfaceContainerLow = color(MaterialR.attr.colorSurfaceContainerLow, defaults.surfaceContainerLow),
        surfaceContainer = color(MaterialR.attr.colorSurfaceContainer, defaults.surfaceContainer),
        surfaceContainerHigh = color(MaterialR.attr.colorSurfaceContainerHigh, defaults.surfaceContainerHigh),
        surfaceContainerHighest = color(MaterialR.attr.colorSurfaceContainerHighest, defaults.surfaceContainerHighest),
    )
}
