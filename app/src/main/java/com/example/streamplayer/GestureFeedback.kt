package com.example.streamplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.min

/** A single lightweight overlay; drawing never blocks Media3 or changes its surface. */
internal class GestureFeedback(context: Context, root: FrameLayout) : View(context) {
    enum class Style { Brightness, Volume, Scrub, Back, Forward, Zoom, Speed }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = Path()
    private val density = resources.displayMetrics.density
    private val fontScale = resources.displayMetrics.scaledDensity
    private val interpolator = DecelerateInterpolator()
    private var style = Style.Zoom
    private var label = ""
    private var timing = ""
    private var hasProgress = false
    private var progress = 0f
    private var previousProgress = 0f
    private var progressAt = 0L
    private var pulseAt = 0L
    private var level = 0
    private var muted = false
    private var epoch = 0
    private var fadingOut = false
    private var accent = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFFF6B3A9.toInt())
    private val fadeOut = Runnable {
        val generation = ++epoch
        fadingOut = true
        animate().cancel()
        animate().alpha(0f).setDuration(OUT_MS).setInterpolator(interpolator).withEndAction {
            if (generation == epoch) visibility = GONE
        }.start()
    }

    init {
        visibility = GONE
        isClickable = false
        isFocusable = false
        // Feedback is also available to accessibility without announcing every swipe tick.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        id = R.id.player_gesture_feedback
        root.addView(this, FrameLayout.LayoutParams(-1, -1))
    }

    fun setAccent(color: Int) { accent = color; invalidate() }

    fun show(
        kind: Style, title: String, detail: String = "", value: Float? = null,
        percent: Int = 0, isMuted: Boolean = false,
    ) {
        val now = SystemClock.uptimeMillis()
        val changingKind = kind != style || visibility != VISIBLE
        val wasFading = fadingOut
        if (visibility != VISIBLE || wasFading) {
            ++epoch
            fadingOut = false
            animate().cancel()
            if (visibility != VISIBLE) alpha = 0f
            visibility = VISIBLE
            animate().alpha(1f).setDuration(IN_MS).setInterpolator(interpolator).start()
        }
        removeCallbacks(fadeOut)
        style = kind
        label = title
        timing = detail
        level = percent
        muted = isMuted
        hasProgress = value != null
        value?.coerceIn(0f, 1f)?.let {
            if (changingKind) {
                previousProgress = it
                progress = it
            } else if (it != progress) {
                previousProgress = displayedProgress(now)
                progress = it
                progressAt = now
            }
        }
        if (kind == Style.Back || kind == Style.Forward) pulseAt = now
        contentDescription = when (kind) {
            Style.Brightness -> "Brightness $title"
            Style.Volume -> if (isMuted) "Volume $title, muted" else "Volume $title"
            Style.Scrub -> "Seek $title. $detail"
            Style.Back, Style.Forward -> "Seek $title"
            Style.Zoom -> "Zoom $title"
            Style.Speed -> "Speed $title"
        }
        invalidate()
    }

    fun release() {
        removeCallbacks(fadeOut)
        if (visibility == VISIBLE && !fadingOut) postDelayed(fadeOut, LINGER_MS)
    }

    fun hide() {
        ++epoch
        fadingOut = false
        removeCallbacks(fadeOut)
        animate().cancel()
        visibility = GONE
        contentDescription = null
    }

    private fun sp(n: Float) = n * min(fontScale, density * 1.38f)
    private fun dp(n: Float) = n * density
    private fun displayedProgress(now: Long): Float {
        val elapsed = ((now - progressAt) / 46f).coerceIn(0f, 1f)
        return previousProgress + (progress - previousProgress) * interpolator.getInterpolation(elapsed)
    }

    override fun onDraw(canvas: Canvas) {
        val insets = ViewCompat.getRootWindowInsets(this)?.getInsets(
            WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemGestures(),
        )
        val left = (insets?.left ?: 0).toFloat()
        val right = width - (insets?.right ?: 0).toFloat()
        val top = (insets?.top ?: 0).toFloat()
        val bottom = height - (insets?.bottom ?: 0).toFloat()
        val midX = (left + right) * .5f
        val midY = (top + bottom) * .5f
        val now = SystemClock.uptimeMillis()
        when (style) {
            Style.Brightness, Style.Volume -> {
                val brightness = style == Style.Brightness
                meter(canvas, if (brightness) left + dp(27f) else right - dp(27f), midY, brightness, displayedProgress(now))
            }
            Style.Scrub -> scrub(canvas, midX, midY, displayedProgress(now))
            Style.Back, Style.Forward -> pulse(canvas, midX + (right - left) * (if (style == Style.Back) -.235f else .235f), midY, now)
            Style.Zoom, Style.Speed -> {
                rounded(canvas, midX - dp(39f), midY - dp(20f), midX + dp(39f), midY + dp(20f), dp(17f), BACK)
                text(canvas, label, midX, midY, 15f)
            }
        }
        if (hasProgress && previousProgress != progress && now - progressAt < 46 ||
            (style == Style.Back || style == Style.Forward) && now - pulseAt < PULSE_MS) postInvalidateOnAnimation()
    }

    private fun meter(c: Canvas, x: Float, y: Float, brightness: Boolean, fraction: Float) {
        rounded(c, x - dp(17f), y - dp(62f), x + dp(17f), y + dp(62f), dp(17f), BACK)
        text(c, label, x, y - dp(48f), 11f)
        val barTop = y - dp(32f)
        val barBottom = y + dp(32f)
        rounded(c, x - dp(2f), barTop, x + dp(2f), barBottom, dp(2f), TRACK)
        if (fraction > .001f) rounded(c, x - dp(2f), barBottom - (barBottom - barTop) * fraction,
            x + dp(2f), barBottom, dp(2f), accent)
        if (brightness) sun(c, x, y + dp(44f)) else speaker(c, x, y + dp(44f))
    }

    private fun scrub(c: Canvas, x: Float, y: Float, fraction: Float) {
        val half = min(width * .43f, dp(108f))
        rounded(c, x - half, y - dp(34f), x + half, y + dp(34f), dp(19f), BACK)
        text(c, label, x, y - dp(14f), 17f)
        text(c, timing, x, y + dp(7f), 12f)
        val start = x - half + dp(14f)
        val finish = x + half - dp(14f)
        rounded(c, start, y + dp(21f), finish, y + dp(24f), dp(2f), TRACK)
        if (hasProgress && fraction > 0f) rounded(c, start, y + dp(21f), start + (finish - start) * fraction,
            y + dp(24f), dp(2f), accent)
    }

    private fun pulse(c: Canvas, x: Float, y: Float, now: Long) {
        val phase = ((now - pulseAt) / PULSE_MS.toFloat()).coerceIn(0f, 1f)
        val direction = if (style == Style.Back) -1f else 1f
        if (phase < 1f) {
            solid((Color.WHITE and 0x00FFFFFF) or ((27 * (1f - phase)).toInt() shl 24))
            c.drawCircle(x, y - dp(9f), dp(18f + phase * 43f), paint)
        }
        rounded(c, x - dp(39f), y - dp(27f), x + dp(39f), y + dp(27f), dp(18f), BACK)
        for (i in 0..2) {
            val wave = (1f - abs(phase * 4f - i - .45f)).coerceIn(0f, 1f)
            solid((Color.WHITE and 0x00FFFFFF) or ((120 + 135 * wave).toInt() shl 24))
            val q = x + direction * dp((i - 1) * 10f)
            glyph.reset()
            glyph.moveTo(q - direction * dp(3f), y - dp(16f))
            glyph.lineTo(q + direction * dp(3.5f), y - dp(11f))
            glyph.lineTo(q - direction * dp(3f), y - dp(6f))
            glyph.close()
            c.drawPath(glyph, paint)
        }
        text(c, label, x, y + dp(10f), 14f)
    }

    private fun sun(c: Canvas, x: Float, y: Float) {
        solid(Color.WHITE)
        val r = dp(if (level > 65) 4.1f else 3.2f)
        stroke(1.4f)
        c.drawCircle(x, y, r, paint)
        val ext = dp(if (level > 65) 8.5f else 7.1f)
        val start = dp(if (level > 65) 6.2f else 5.4f)
        for (index in 0..7) {
            val angle = index * Math.PI / 4
            val a = kotlin.math.cos(angle).toFloat()
            val b = kotlin.math.sin(angle).toFloat()
            c.drawLine(x + a * start, y + b * start, x + a * ext, y + b * ext, paint)
        }
    }

    private fun speaker(c: Canvas, center: Float, y: Float) {
        val x = center - dp(1f)
        fun px(n: Float) = x + dp(n)
        fun py(n: Float) = y + dp(n)
        solid(Color.WHITE)
        glyph.reset()
        glyph.moveTo(px(-7f), py(-3.2f)); glyph.lineTo(px(-3.5f), py(-3.2f))
        glyph.lineTo(px(1f), py(-7f)); glyph.lineTo(px(1f), py(7f))
        glyph.lineTo(px(-3.5f), py(3.2f)); glyph.lineTo(px(-7f), py(3.2f))
        glyph.close()
        c.drawPath(glyph, paint)
        stroke(1.5f)
        if (muted || level <= 0) {
            c.drawLine(px(4f), py(-2.6f), px(9f), py(2.6f), paint)
            c.drawLine(px(9f), py(-2.6f), px(4f), py(2.6f), paint)
        } else {
            c.drawArc(px(-1f), py(-4.3f), px(7f), py(4.3f), -58f, 116f, false, paint)
            if (level >= 50) c.drawArc(px(-4f), py(-7.5f), px(11f), py(7.5f), -58f, 116f, false, paint)
        }
    }

    private fun rounded(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        solid(color)
        c.drawRoundRect(l, t, r, b, radius, radius, paint)
    }
    private fun solid(color: Int) { paint.style = Paint.Style.FILL; paint.color = color }
    private fun stroke(size: Float) {
        paint.style = Paint.Style.STROKE; paint.color = Color.WHITE
        paint.strokeWidth = dp(size); paint.strokeCap = Paint.Cap.ROUND
    }
    private fun text(c: Canvas, word: String, x: Float, y: Float, size: Float) {
        solid(Color.WHITE)
        paint.textAlign = Paint.Align.CENTER; paint.textSize = sp(size); paint.typeface = type
        c.drawText(word, x, y - (paint.ascent() + paint.descent()) * .5f, paint)
    }

    companion object {
        internal const val IN_MS = 150L
        internal const val LINGER_MS = 600L
        internal const val OUT_MS = 200L
        private const val PULSE_MS = 420L
        private val BACK = 0xCA101012.toInt()
        private val TRACK = 0x42FFFFFF
        private val type = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
