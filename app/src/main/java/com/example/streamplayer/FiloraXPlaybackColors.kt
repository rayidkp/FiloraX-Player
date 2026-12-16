package com.example.streamplayer

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.color.DynamicColors

@Composable
internal fun filoraXPlaybackColors(context: Context): ColorScheme {
    val state by StreamStore.get(context).state.collectAsStateWithLifecycle()
    val appearance = AppearanceSnapshot.from(state.settings)
    val systemConfiguration = LocalConfiguration.current
    return remember(context, appearance, systemConfiguration) {
        resolvePlaybackColors(context, appearance, systemConfiguration)
    }
}

internal fun resolvePlaybackColors(
    context: Context,
    appearance: AppearanceSnapshot,
    systemConfiguration: Configuration,
): ColorScheme {
    val config = Configuration(systemConfiguration)
    val nightMask = when (appearance.nightMode) {
        AppCompatDelegate.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES
        AppCompatDelegate.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO
        else -> systemConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    }
    config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMask
    val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_App)
    val resolved = when (appearance.palette) {
        "dynamic" -> DynamicColors.wrapContextIfAvailable(themed)
        "ocean" -> themed.apply { theme.applyStyle(R.style.StreamPalette_Ocean, true) }
        "forest" -> themed.apply { theme.applyStyle(R.style.StreamPalette_Forest, true) }
        "lavender" -> themed.apply { theme.applyStyle(R.style.StreamPalette_Lavender, true) }
        else -> themed
    }
    return filoraXColorScheme(View(resolved))
}
