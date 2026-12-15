package com.example.streamplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Playback-only feedback, drawn separately from touch targets and Media3 errors. */
internal class GestureFeedback(context: Context, private val root: FrameLayout) {
    enum class Side { Left, Center, Right }

    private fun dp(value: Int) = (value * root.resources.displayMetrics.density).toInt()
    private val label = TextView(context).apply {
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(0x55ffffff)
    }
    private val panel = LinearLayout(context).apply {
        visibility = View.GONE
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(84)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(0xc728282a.toInt())
        }
        addView(label)
        addView(bar, LinearLayout.LayoutParams(dp(72), dp(4)).apply { topMargin = dp(4) })
    }
    private val hideCallback = Runnable { panel.visibility = View.GONE }

    init {
        root.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    }

    fun show(side: Side, message: String, progress: Float?, keepVisible: Boolean) {
        val params = panel.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.CENTER_VERTICAL or when (side) {
            Side.Left -> Gravity.LEFT
            Side.Center -> Gravity.CENTER_HORIZONTAL
            Side.Right -> Gravity.RIGHT
        }
        // Stay away from the cutout, system swipe region, and edge navigation.
        val sideMargin = (root.width * .09f).toInt().coerceAtLeast(dp(28))
        if (params.gravity != gravity || params.leftMargin != sideMargin) {
            params.gravity = gravity
            params.leftMargin = sideMargin
            params.rightMargin = sideMargin
            panel.layoutParams = params
        }
        label.text = message
        bar.visibility = if (progress == null) View.GONE else View.VISIBLE
        if (progress != null) bar.progress = (progress.coerceIn(0f, 1f) * 1000).toInt()
        panel.visibility = View.VISIBLE
        root.removeCallbacks(hideCallback)
        if (!keepVisible) root.postDelayed(hideCallback, 800L)
    }

    fun hide() {
        root.removeCallbacks(hideCallback)
        panel.visibility = View.GONE
    }
}
