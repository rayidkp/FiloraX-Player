package com.example.streamplayer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.animation.AnimationUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Adapts Next Player v0.21.0 TopLevelNavigation's ordinary push/pop timings and parallax to
 * this View-based screen. A bounded, non-interactive snapshot avoids keeping stale Settings
 * controls mounted or duplicating accessibility nodes during the transition.
 */
internal class SettingsPageMotion(private val host: View, private val page: View) {
    private var animator: ValueAnimator? = null
    private var snapshot: Outgoing? = null

    fun navigate(forward: Boolean, showDestination: () -> Unit) {
        dispose()
        val width = host.width
        val height = host.height
        if (width <= 0 || height <= 0 || !enabled()) {
            showDestination()
            return
        }
        val scale = minOf(1.0, sqrt(1_250_000.0 / (width.toDouble() * height))).toFloat()
        val old = Bitmap.createBitmap(
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        Canvas(old).apply {
            drawColor(MaterialColors.getColor(host, MaterialR.attr.colorSurface))
            scale(scale, scale)
            page.draw(this)
        }
        showDestination()
        val outgoing = Outgoing(old, width, height, forward)
        snapshot = outgoing
        host.overlay.add(outgoing)
        fun move(value: Float, elapsed: Float) {
            page.translationX = if (forward) width * (1f - value) else -width * .30f * (1f - value)
            outgoing.move(value, elapsed)
        }
        move(0f, 0f)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (forward) 320L else 360L
            interpolator = AnimationUtils.loadInterpolator(host.context,
                if (forward) R.interpolator.settings_push else R.interpolator.settings_pop)
            addUpdateListener {
                move(it.animatedValue as Float, (it.currentPlayTime.toFloat() / duration).coerceIn(0f, 1f))
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = dispose()
            })
            start()
        }
    }

    fun dispose() {
        animator?.apply { removeAllListeners(); removeAllUpdateListeners(); cancel() }
        animator = null
        // The render thread may still hold the previous frame's bitmap after removal.
        snapshot?.let { host.overlay.remove(it) }
        snapshot = null
        page.translationX = 0f
    }

    private class Outgoing(
        val bitmap: Bitmap,
        private val width: Int,
        private val height: Int,
        private val forward: Boolean,
    ) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val destination = Rect()
        private var fraction = 0f
        private var elapsed = 0f

        init { setBounds(0, 0, width, height) }

        fun move(fraction: Float, elapsed: Float) {
            this.fraction = fraction
            this.elapsed = elapsed
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val edge = if (forward) (width * (1f - fraction)).roundToInt() else (width * fraction).roundToInt()
            val offset = if (forward) (-width * .30f * fraction).roundToInt() else edge
            canvas.save()
            canvas.clipRect(0, 0, width, height)
            if (forward) {
                canvas.save()
                canvas.clipRect(0, 0, edge, height)
            }
            destination.set(offset, 0, width + offset, height)
            canvas.drawBitmap(bitmap, null, destination, paint)
            if (forward) canvas.restore()
            val alpha = ((if (forward) elapsed else 1f - elapsed) * .5f * 255).roundToInt()
            paint.color = alpha shl 24
            canvas.drawRect(0f, 0f, edge.toFloat(), height.toFloat(), paint)
            paint.color = android.graphics.Color.BLACK
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Required by Drawable")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        fun enabled(): Boolean = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
    }
}
