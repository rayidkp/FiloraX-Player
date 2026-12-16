package com.example.streamplayer

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import com.google.android.material.R as MaterialR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.navigation.NavigationBarView

internal data class AppearanceSnapshot(val nightMode: Int, val palette: String) {
    companion object {
        fun from(settings: AppSettings): AppearanceSnapshot = AppearanceSnapshot(
            nightMode = when (settings.theme) {
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            },
            palette = StreamPalette.effective(settings.palette),
        )
    }
}

/** The persisted key is separate from the effective palette on this device. */
internal object StreamPalette {
    fun wallpaperAvailable(): Boolean = DynamicColors.isDynamicColorAvailable()

    fun effective(requested: String): String = when (requested) {
        "dynamic" -> if (wallpaperAvailable()) "dynamic" else "classic"
        "ocean", "forest", "lavender" -> requested
        else -> "classic"
    }

    /** Apply to the Activity before inflating its first view. */
    fun apply(activity: Activity, palette: String) {
        when (palette) {
            "dynamic" -> DynamicColors.applyToActivityIfAvailable(activity)
            "ocean" -> activity.theme.applyStyle(R.style.StreamPalette_Ocean, true)
            "forest" -> activity.theme.applyStyle(R.style.StreamPalette_Forest, true)
            "lavender" -> activity.theme.applyStyle(R.style.StreamPalette_Lavender, true)
            else -> Unit
        }

    }

    fun applyChrome(activity: Activity, nav: NavigationBarView) {
        fun color(attr: Int, fallback: Int) = MaterialColors.getColor(nav, attr, fallback)
        val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val surface = color(MaterialR.attr.colorSurface, if (night) 0xFF17171A.toInt() else 0xFFFFFBFF.toInt())
        val navigation = color(MaterialR.attr.colorSurfaceContainer, surface)
        val foreground = color(MaterialR.attr.colorOnSurface, if (night) Color.WHITE else Color.BLACK)
        val indicator = color(MaterialR.attr.colorSecondaryContainer, navigation)
        val activeIcon = color(MaterialR.attr.colorOnSecondaryContainer, foreground)
        val subdued = color(MaterialR.attr.colorOnSurfaceVariant, foreground)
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
