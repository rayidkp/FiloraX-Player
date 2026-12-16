package com.example.streamplayer

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShellPaletteTest {
    @Test fun shellUsesTheSameNativeAndComposeRolesAcrossBothModesAndFixedPalettes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val overlays = listOf(0, R.style.StreamPalette_Ocean, R.style.StreamPalette_Forest,
            R.style.StreamPalette_Lavender)
        instrumentation.runOnMainSync {
            for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val configuration = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                }
                val configurationContext = context.createConfigurationContext(configuration)
                for (overlay in overlays) {
                    val host = View(ContextThemeWrapper(configurationContext, R.style.Theme_App).apply {
                        if (overlay != 0) theme.applyStyle(overlay, true)
                    })
                    val compose = filoraXColorScheme(host)
                    fun role(attr: Int) = MaterialColors.getColor(host, attr)
                    val surface = role(MaterialR.attr.colorSurface)
                    val primary = role(androidx.appcompat.R.attr.colorPrimary)
                    val inverseSurface = role(MaterialR.attr.colorSurfaceInverse)
                    val inverseText = role(MaterialR.attr.colorOnSurfaceInverse)
                    assertEquals(surface, role(android.R.attr.colorBackground))
                    assertEquals(primary, role(android.R.attr.colorAccent))
                    assertEquals(primary, compose.surfaceTint.toArgb())
                    assertEquals(inverseSurface, compose.inverseSurface.toArgb())
                    assertEquals(inverseText, compose.inverseOnSurface.toArgb())
                    assertEquals(role(MaterialR.attr.colorPrimaryInverse), compose.inversePrimary.toArgb())

                    val highSurface = role(MaterialR.attr.colorSurfaceContainerHigh)
                    assertTrue(ColorUtils.calculateContrast(role(MaterialR.attr.colorOnSurface), surface) >= 4.5)
                    assertTrue(ColorUtils.calculateContrast(role(MaterialR.attr.colorOnSurfaceVariant), highSurface) >= 4.5)
                    assertTrue(ColorUtils.calculateContrast(inverseText, inverseSurface) >= 4.5)
                    assertTrue(ColorUtils.calculateContrast(role(MaterialR.attr.colorOnPrimary), primary) >= 4.5)
                }
            }
        }
    }
}
