package com.example.streamplayer

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import androidx.core.view.WindowCompat
import com.google.android.material.R as MaterialR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.navigation.NavigationBarView

/** The persisted key is separate from the effective palette on this device. */
internal object StreamPalette {
    fun wallpaperAvailable(): Boolean = DynamicColors.isDynamicColorAvailable()

    fun effective(requested: String): String = when (requested) {
        "dynamic" -> if (wallpaperAvailable()) "dynamic" else "classic"
        "ocean", "forest", "lavender" -> requested
        else -> "classic"
    }

    /** Apply to the Activity before inflating its first view. */
    fun apply(activity: Activity, palette: String, highContrastDark: Boolean) {
        when (palette) {
            "dynamic" -> DynamicColors.applyToActivityIfAvailable(activity)
            "ocean" -> activity.theme.applyStyle(R.style.StreamPalette_Ocean, true)
            "forest" -> activity.theme.applyStyle(R.style.StreamPalette_Forest, true)
            "lavender" -> activity.theme.applyStyle(R.style.StreamPalette_Lavender, true)
            else -> Unit
        }
        if (highContrastDark && activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) {
            activity.theme.applyStyle(R.style.StreamPalette_HighContrast, true)
        }
    }

    fun applyChrome(activity: Activity, nav: NavigationBarView) {
        fun color(attr: Int) = MaterialColors.getColor(nav, attr)
        val surface = color(MaterialR.attr.colorSurface)
        val navigation = color(MaterialR.attr.colorSurfaceContainer)
        val indicator = color(MaterialR.attr.colorSecondaryContainer)
        val activeIcon = color(MaterialR.attr.colorOnSecondaryContainer)
        val foreground = color(MaterialR.attr.colorOnSurface)
        val subdued = color(MaterialR.attr.colorOnSurfaceVariant)
        val selectedStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        nav.backgroundTintList = ColorStateList.valueOf(navigation)
        nav.setItemActiveIndicatorColor(ColorStateList.valueOf(indicator))
        nav.itemIconTintList = ColorStateList(selectedStates, intArrayOf(activeIcon, subdued))
        nav.itemTextColor = ColorStateList(selectedStates, intArrayOf(foreground, subdued))

        activity.window.apply {
            setBackgroundDrawable(ColorDrawable(surface))
            statusBarColor = surface
            navigationBarColor = surface
            WindowCompat.getInsetsController(this, decorView).apply {
                isAppearanceLightStatusBars = MaterialColors.isColorLight(surface)
                isAppearanceLightNavigationBars = MaterialColors.isColorLight(surface)
            }
        }
    }
}
