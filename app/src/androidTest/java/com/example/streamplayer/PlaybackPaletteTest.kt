package com.example.streamplayer

import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.view.ContextThemeWrapper
import android.view.View
import com.google.android.material.color.DynamicColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackPaletteTest {
    @Test fun playbackUsesActualFiloraxAccentsAndReadablePanelRoles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val expected = mapOf(
                "classic" to (0xFF944A43.toInt() to 0xFFF6B3A9.toInt()),
                "ocean" to (0xFF00639A.toInt() to 0xFF99CBFF.toInt()),
                "forest" to (0xFF2E683D.toInt() to 0xFF9BD7A7.toInt()),
                "lavender" to (0xFF6750A4.toInt() to 0xFFCEB9FF.toInt()),
            )
            for ((key, colors) in expected) {
                for (night in listOf(false, true)) {
                    // Set device configuration opposite to the forced app theme.
                    val system = Configuration(context.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            (if (night) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES)
                    }
                    val mode = if (night) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
                    val palette = resolvePlaybackColors(context, AppearanceSnapshot(mode, key), system)
                    assertEquals("$key dark=$night", if (night) colors.second else colors.first, palette.primary.toArgb())
                    val matchingSystem = Configuration(system).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
                    }
                    val automatic = resolvePlaybackColors(
                        context, AppearanceSnapshot(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, key), matchingSystem,
                    )
                    assertEquals("$key system dark=$night", palette.primary, automatic.primary)
                    requireContrast(palette.onSurface.toArgb(), palette.surface.toArgb(), "$key panel")
                    requireContrast(palette.onSurface.toArgb(), palette.surfaceContainerHigh.toArgb(), "$key seek badge")
                    requireContrast(palette.onSecondaryContainer.toArgb(), palette.secondaryContainer.toArgb(), "$key controls")
                }
            }
            // Cover the wallpaper palette when the device supports it, and Classic fallback otherwise.
            for (night in listOf(false, true)) {
                val mode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                val config = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                }
                val requested = AppearanceSnapshot(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, StreamPalette.effective("dynamic"))
                val actual = resolvePlaybackColors(context, requested, config)
                val nativeBase = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_App)
                val native = if (StreamPalette.wallpaperAvailable()) DynamicColors.wrapContextIfAvailable(nativeBase) else nativeBase
                val expectedPalette = filoraXColorScheme(View(native))
                assertEquals("Wallpaper mode dark=$night", expectedPalette.primary, actual.primary)
                requireContrast(actual.onSurface.toArgb(), actual.surface.toArgb(), "Wallpaper panel")
            }
        }
    }

    private fun requireContrast(foreground: Int, background: Int, control: String) {
        assertTrue(control, ColorUtils.calculateContrast(foreground, background) >= 4.5)
    }
}
