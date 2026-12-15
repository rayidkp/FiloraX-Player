package com.example.streamplayer

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
    private val seekPulse = object : View(context) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val arrow = Path()
        var side = Side.Left
        var phase = 0f
        override fun onDraw(canvas: Canvas) {
            if (phase !in 0f..1f) return
            val direction = if (side == Side.Left) -1f else 1f
            val spacing = dp(13).toFloat()
            val center = width / 2f
            for (index in 0..2) {
                val wave = (phase * 2.2f - index * .26f).coerceIn(0f, 1f)
                ink.alpha = (kotlin.math.sin((wave * Math.PI)).coerceAtLeast(0.0) * 225).toInt()
                val x = center + direction * (index - 1) * spacing
                val y = height / 2f
                val radius = dp(4).toFloat()
                arrow.reset()
                arrow.moveTo(x - direction * radius, y - radius)
                arrow.lineTo(x + direction * radius, y)
                arrow.lineTo(x - direction * radius, y + radius)
                canvas.drawPath(arrow, ink)
            }
        }
    }.apply { visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private var pulseAnimator: ValueAnimator? = null
    private var currentSide: Side? = null
    private var hiding = false
    private val hideCallback = Runnable {
        hiding = true
        panel.animate().cancel()
        panel.animate().alpha(0f).scaleX(.95f).scaleY(.95f).setDuration(155).withEndAction {
            if (hiding) panel.visibility = View.GONE
        }.start()
    }

    init {
        root.addView(seekPulse, FrameLayout.LayoutParams(dp(70), dp(36), Gravity.CENTER))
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
        val appearing = panel.visibility != View.VISIBLE || currentSide != side || hiding
        currentSide = side
        hiding = false
        if (appearing) {
            panel.animate().cancel()
            panel.alpha = 0f
            panel.scaleX = .94f
            panel.scaleY = .94f
        }
        label.text = message
        bar.visibility = if (progress == null) View.GONE else View.VISIBLE
        if (progress != null) bar.progress = (progress.coerceIn(0f, 1f) * 1000).toInt()
        panel.visibility = View.VISIBLE
        if (appearing) panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(145).start()
        if (side != Side.Center && progress == null) {
            pulseAnimator?.cancel()
            seekPulse.side = side
            seekPulse.phase = 0f
            seekPulse.layoutParams = FrameLayout.LayoutParams(dp(70), dp(36), gravity).apply {
                leftMargin = sideMargin + dp(7)
                rightMargin = sideMargin + dp(7)
            }
            seekPulse.translationY = -dp(41).toFloat()
            seekPulse.visibility = View.VISIBLE
            pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 450
                addUpdateListener {
                    seekPulse.phase = it.animatedValue as Float
                    seekPulse.invalidate()
                    if (it.animatedFraction >= 1f) seekPulse.visibility = View.GONE
                }
                start()
            }
        }
        root.removeCallbacks(hideCallback)
        if (!keepVisible) root.postDelayed(hideCallback, 800L)
    }

    fun hide() {
        root.removeCallbacks(hideCallback)
        hiding = false
        currentSide = null
        panel.animate().cancel()
        panel.visibility = View.GONE
        pulseAnimator?.cancel()
        pulseAnimator = null
        seekPulse.visibility = View.GONE
    }
}
