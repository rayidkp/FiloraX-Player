package com.example.streamplayer

import android.content.Context
import android.media.AudioManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.media3.common.C
import kotlin.math.abs
import kotlin.math.roundToInt

internal class PlaybackGestures(private val host: PlayerActivity) {
    private val audio = host.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private enum class Direction { None, Seek, Volume, Brightness }
    private var direction = Direction.None
    private var volume = 0
    private var brightness = 0.5f
    private var startPosition = 0L
    private var seekPosition: Long? = null
    private var pinched = false

    private val scale = ScaleGestureDetector(host, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinched = true
            seekPosition = null
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            host.scaleVideoBy(detector.scaleFactor)
            return true
        }
    }).apply {
        isQuickScaleEnabled = false // Double-tap remains seek, rather than entering one-finger zoom.
        isStylusScaleEnabled = false
    }

    private val gesture = GestureDetector(host, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (!pinched) host.toggleController()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            val c = host.controller ?: return true
            if (!c.isCurrentMediaItemSeekable) return true
            val delta = if (event.x < width() / 2f) -10_000L else 10_000L
            val end = c.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: Long.MAX_VALUE
            c.seekTo((c.currentPosition + delta).coerceIn(0L, end))
            host.showMessage(if (delta > 0L) "+10 s" else "−10 s")
            return true
        }

        override fun onScroll(first: MotionEvent?, current: MotionEvent, dx: Float, dy: Float): Boolean {
            if (first == null || pinched) return true
            val c = host.controller ?: return true
            val x = current.x - first.x
            val y = current.y - first.y
            val w = width()
            val h = host.window.decorView.height.coerceAtLeast(1)
            if (direction == Direction.None) {
                direction = when {
                    abs(x) > abs(y) -> Direction.Seek
                    first.x >= w / 2f -> Direction.Volume
                    else -> Direction.Brightness
                }
            }
            when (direction) {
                Direction.Seek -> if (c.isCurrentMediaItemSeekable) {
                    val duration = c.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                    val span = duration?.coerceAtMost(180_000L) ?: 180_000L
                    seekPosition = (startPosition + (x / w * span).toLong())
                        .coerceIn(0L, duration ?: Long.MAX_VALUE)
                    host.showMessage(formatPlayerTime(seekPosition ?: 0))
                }
                Direction.Volume -> {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val step = (volume - y / h * max * 1.8).roundToInt().coerceIn(0, max)
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
                    host.showMessage("Volume ${step * 100 / max}%")
                }
                Direction.Brightness -> {
                    val amount = (brightness - y / h * 1.8f).coerceIn(.02f, 1f)
                    host.window.attributes = host.window.attributes.apply { screenBrightness = amount }
                    host.showMessage("Brightness ${(amount * 100).roundToInt()}%")
                }
                Direction.None -> Unit
            }
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            direction = Direction.None
            pinched = false
            seekPosition = null
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            brightness = host.window.attributes.screenBrightness.takeIf { it >= 0f }
                ?: runCatching {
                    android.provider.Settings.System.getInt(
                        host.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS,
                    ) / 255f
                }.getOrDefault(.5f)
            startPosition = host.controller?.currentPosition ?: 0L
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !pinched) {
            pinched = true
            seekPosition = null
            // Cancel pending single-tap/scrub callbacks as soon as a second pointer arrives.
            MotionEvent.obtain(event).also { cancel ->
                try {
                    cancel.action = MotionEvent.ACTION_CANCEL
                    gesture.onTouchEvent(cancel)
                } finally {
                    cancel.recycle()
                }
            }
        }
        scale.onTouchEvent(event)
        if (!pinched) gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && !pinched) {
            seekPosition?.let { host.controller?.seekTo(it) }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            seekPosition = null
        }
    }

    private fun width() = host.window.decorView.width.coerceAtLeast(1).toFloat()
}

internal fun formatPlayerTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)
}
