package com.example.streamplayer

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal class PlaybackGestures(private val host: PlayerActivity) {
    private val audio = host.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private enum class Direction { None, Seek, Volume, Brightness }
    private var direction = Direction.None
    private val touchSlop = ViewConfiguration.get(host).scaledTouchSlop.toFloat()
    private var acceptedSingleDown = -1L
    private var startVolume = 0f
    private var startBrightness = .5f
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var doubleTapX = 0f
    private var startPosition = 0L
    private var seekPosition: Long? = null
    private var pinched = false
    private var lastSystemVolume = -1
    private var down = false
    private var streamId: String? = null
    private var lastTapTime = 0L
    private var repeatedSeek = 0L
    private var lastDoubleTarget: Long? = null
    private var lastDoubleDirection = 0L
    private var lastDoubleItem: String? = null
    private var pendingBoost: Int? = null
    private val preferences get() = host.interactionSettings
    private var lastBoostWrite = 0L

    private val scale = ScaleGestureDetector(host, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            seekPosition = null
            val enabled = preferences.pinchZoom
            if (enabled) host.showCurrentZoom()
            return enabled
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val settings = preferences
            if (settings.pinchZoom) host.scaleVideoBy(detector.scaleFactor)
            return true
        }
    }).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    private val gesture = GestureDetector(host, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (event.downTime != acceptedSingleDown && !pinched && !host.locked &&
                !host.isInPictureInPictureMode) host.toggleController()
            return true
        }

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            val player = host.controller ?: return true
            val location = event.x / width()
            val side = if (location < .5f) -1L else 1L
            val now = SystemClock.elapsedRealtime()
            val mode = preferences.doubleTap
            // Once a double tap starts a sequence, every nearby tap on the same side adds a step.
            if (!host.locked && !host.isInPictureInPictureMode &&
                (mode == "seek" || mode == "both" && location !in 0.33f..0.67f) &&
                lastDoubleDirection * side > 0L && now - lastTapTime in 0L..430L &&
                lastDoubleItem == player.currentMediaItem?.mediaId && player.isCurrentMediaItemSeekable) {
                acceptedSingleDown = event.downTime
                tapSeek(player, side)
            }
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            doubleTapX = event.x
            return true
        }

        override fun onDoubleTapEvent(event: MotionEvent): Boolean {
            // A second down can still become a swipe. Seek only on a real second tap.
            if (event.actionMasked != MotionEvent.ACTION_UP) return true
            val player = host.controller ?: return true
            if (host.locked || host.isInPictureInPictureMode) return true
            val mode = preferences.doubleTap
            val location = doubleTapX / width()
            if (mode == "off") {
                host.toggleController()
                return true
            }
            if (mode == "play" || (mode == "both" && location in 0.33f..0.67f)) {
                host.togglePlaybackState()
                return true
            }
            if (player.isCurrentMediaItemSeekable) tapSeek(player, if (location < .5f) -1L else 1L)
            return true
        }

    }).apply { setIsLongpressEnabled(false) }

    private fun handleDrag(current: MotionEvent) {
        if (pinched) return
        val player = host.controller ?: return
        if (streamId != player.currentMediaItem?.mediaId) {
            seekPosition = null
            return
        }
        val x = current.x - touchStartX
        val y = current.y - touchStartY
        val w = width()
        val h = host.window.decorView.height.coerceAtLeast(1)
        if (direction == Direction.None) {
            val ax = abs(x)
            val ay = abs(y)
            val dominant = maxOf(ax, ay)
            if (dominant < touchSlop * 1.35f ||
                dominant < minOf(ax, ay) * 1.23f && dominant < touchSlop * 2.6f) return
            direction = when {
                ax >= ay -> Direction.Seek
                touchStartX >= w / 2f -> Direction.Volume
                else -> Direction.Brightness
            }
            cancelDetector(gesture)
            lastTapTime = 0L
        }
        val settings = preferences
        when (direction) {
            Direction.Seek -> if (settings.horizontalSeek && player.isCurrentMediaItemSeekable) {
                val duration = duration(player)
                val span = duration?.coerceAtMost(180_000L) ?: 180_000L
                val position = (startPosition + (x / w * span).toLong())
                    .coerceIn(0L, duration ?: Long.MAX_VALUE)
                seekPosition = position
                host.showGestureFeedback(
                    GestureFeedback.Style.Scrub,
                    formatSeekDelta(position - startPosition),
                    "${formatPlayerTime(position)} / ${duration?.let(::formatPlayerTime) ?: "—"}",
                    duration?.let { position.toFloat() / it },
                )
            }
            Direction.Volume -> if (settings.volumeSwipe) updateVolume(y / h)
            Direction.Brightness -> if (settings.brightnessSwipe) {
                val amount = (startBrightness - y / h * 1.8f).coerceIn(.02f, 1f)
                host.applyGestureBrightness(amount)
                val percent = (amount * 100).roundToInt()
                host.showGestureFeedback(GestureFeedback.Style.Brightness, "$percent%", progress = amount, level = percent)
            }
            Direction.None -> Unit
        }
    }

    private fun tapSeek(player: Player, side: Long) {
        val diff = preferences.seekSeconds * 1000L * side
        val now = SystemClock.elapsedRealtime()
        val item = player.currentMediaItem?.mediaId
        val repeat = diff == lastDoubleDirection && item == lastDoubleItem && now - lastTapTime in 0L..700L
        val observed = player.currentPosition
        val baseline = lastDoubleTarget?.takeIf { repeat && abs(it - observed) < abs(diff) * 2L } ?: observed
        val goal = (baseline + diff).coerceIn(0L, duration(player) ?: Long.MAX_VALUE)
        player.seekTo(goal)
        repeatedSeek = (if (repeat) repeatedSeek else 0L) + goal - baseline
        lastDoubleTarget = goal
        lastDoubleDirection = diff
        lastDoubleItem = item
        lastTapTime = now
        host.showGestureFeedback(
            if (side < 0L) GestureFeedback.Style.Back else GestureFeedback.Style.Forward, formatSeekDelta(repeatedSeek),
        )
        if (!down) host.releaseGestureFeedback()
    }

    private fun updateVolume(distance: Float) {
        if (audio.isVolumeFixed) return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        val range = (max - min).coerceAtLeast(1)
        val level = (startVolume - distance * 1.8f).coerceIn(0f, if (host.volumeBoostEnabled) 2f else 1f)
        val volume = ((level.coerceAtMost(1f) * range).roundToInt() + min).coerceIn(min, max)
        val boost = (level * 100).roundToInt().coerceIn(100, 200)
        if (volume != lastSystemVolume) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0) }
            lastSystemVolume = volume
        }
        pendingBoost = boost.takeIf { host.volumeBoostEnabled }
        if (SystemClock.elapsedRealtime() - lastBoostWrite >= 55L) flushBoost()
        val shown = if (boost > 100) boost else (volume - min) * 100 / range
        host.showGestureFeedback(GestureFeedback.Style.Volume, "$shown%", progress = shown / 100f,
            level = shown, muted = host.controller?.volume == 0f || shown == 0)
    }

    private fun flushBoost() {
        pendingBoost?.let {
            if (it != host.currentVolumeBoost && host.volumeBoostEnabled) host.applyVolumeBoost(it)
            lastBoostWrite = SystemClock.elapsedRealtime()
        }
        pendingBoost = null
    }

    fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            down = true
            direction = Direction.None
            touchStartX = event.x
            touchStartY = event.y
            pinched = false
            seekPosition = null
            val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            lastSystemVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            startVolume = if (lastSystemVolume >= max) host.currentVolumeBoost / 100f
                else (lastSystemVolume - min).toFloat() / (max - min).coerceAtLeast(1)
            startBrightness = host.window.attributes.screenBrightness.takeIf { it >= 0f }
                ?: runCatching {
                    android.provider.Settings.System.getInt(
                        host.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS,
                    ) / 255f
                }.getOrDefault(.5f)
            startPosition = host.controller?.currentPosition ?: 0L
            streamId = host.controller?.currentMediaItem?.mediaId
        }
        if (!down) return
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !pinched) {
            pendingBoost = null
            pinched = true
            seekPosition = null
            cancelDetector(gesture)
        }
        scale.onTouchEvent(event)
        if (!pinched) {
            if (event.actionMasked == MotionEvent.ACTION_MOVE) handleDrag(event)
            if (direction == Direction.None) gesture.onTouchEvent(event)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP && !pinched) {
            val p = host.controller
            if (p != null && p.currentMediaItem?.mediaId == streamId) seekPosition?.let(p::seekTo)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                flushBoost()
                host.releaseGestureFeedback()
            } else {
                pendingBoost = null
                host.hideGestureFeedback()
            }
            seekPosition = null
            down = false
        }
    }

    fun cancel() {
        // Also cancels a pending single-tap callback after ACTION_UP.
        cancelDetector(gesture)
        if (down) cancellation { scale.onTouchEvent(it) }
        pendingBoost = null
        down = false
        seekPosition = null
        lastDoubleTarget = null
        lastTapTime = 0L
        host.hideGestureFeedback()
    }

    private fun cancelDetector(detector: GestureDetector) = cancellation { detector.onTouchEvent(it) }

    private fun cancellation(send: (MotionEvent) -> Unit) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try {
            send(event)
        } finally {
            event.recycle()
        }
    }

    private fun duration(player: Player) = player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
    private fun width() = host.window.decorView.width.coerceAtLeast(1).toFloat()

}

internal fun formatPlayerTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)
}

internal fun formatSeekDelta(ms: Long): String = (if (ms < 0L) "−" else "+") + formatPlayerTime(abs(ms))
