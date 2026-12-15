package com.example.streamplayer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable

/** Circular transport glyph with a number that follows the configured seek increment. */
internal class TransportSkipIcon(
    private val size: Int,
    seconds: Int,
    private val forward: Boolean,
) : Drawable() {
    private val numeral = seconds.toString()
    private val arrow = Path().apply {
        moveTo(3.7f, 3.6f)
        lineTo(3.7f, 9.6f)
        lineTo(9.5f, 9.6f)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        textAlign = Paint.Align.CENTER
        textSize = 7.8f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    override fun draw(canvas: Canvas) {
        val outer = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        val outline = canvas.save()
        if (forward) {
            canvas.translate(24f, 0f)
            canvas.scale(-1f, 1f)
        }
        paint.style = Paint.Style.STROKE
        canvas.drawArc(3.6f, 4.5f, 20.8f, 21.7f, 206f, 306f, false, paint)
        canvas.drawPath(arrow, paint)
        canvas.restoreToCount(outline)
        paint.style = Paint.Style.FILL
        canvas.drawText(numeral, 12.2f, 16.9f, paint)
        canvas.restoreToCount(outer)
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(value: Int) { paint.alpha = value; invalidateSelf() }
    override fun setColorFilter(value: ColorFilter?) { paint.colorFilter = value; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
