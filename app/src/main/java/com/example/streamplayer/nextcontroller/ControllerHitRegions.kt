package com.example.streamplayer.nextcontroller

import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView

/** Only actual controls reserve screen space from the video gesture recognizer. */
internal class ControllerHitRegions {
    private data class Region(val owner: View, val bounds: Rect)
    private val regions = mutableMapOf<Pair<View, String>, Region>()
    private val windowOffset = IntArray(2)

    fun place(owner: View, key: String, bounds: Rect) { regions[owner to key] = Region(owner, bounds) }
    fun clear(owner: View, key: String) { regions.remove(owner to key) }

    fun contains(event: MotionEvent, decor: View): Boolean {
        decor.getLocationOnScreen(windowOffset)
        val x = event.rawX - windowOffset[0]
        val y = event.rawY - windowOffset[1]
        return regions.values.any { (owner, bounds) ->
            owner.isShown && x >= bounds.left && x < bounds.right && y >= bounds.top && y < bounds.bottom
        }
    }
}

internal val LocalControllerHitRegions = staticCompositionLocalOf<ControllerHitRegions?> { null }

@Composable
internal fun Modifier.controllerTarget(key: String, enabled: Boolean = true): Modifier {
    val regions = LocalControllerHitRegions.current ?: return this
    val owner = LocalView.current
    DisposableEffect(regions, owner, key, enabled) {
        if (!enabled) regions.clear(owner, key)
        onDispose { regions.clear(owner, key) }
    }
    return if (!enabled) this else onGloballyPositioned { regions.place(owner, key, it.boundsInWindow()) }
}
