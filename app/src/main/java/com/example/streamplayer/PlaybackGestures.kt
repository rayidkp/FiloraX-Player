package com.example.streamplayer

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal class PlaybackGestures(private val host: PlayerActivity) {
    private val audio = host.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private enum class Direction { None, Seek, Volume, Brightness }
    private var direction = Direction.None
    private var startVolume = 0f
    private var startBrightness = .5f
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
    private var temporarySpeed: Pair<Player, PlaybackParameters>? = null
    private var pendingBoost: Int? = null
    private val preferences get() = host.interactionSettings
    private var focusX = 0f
    private var focusY = 0f
    private var lastBoostWrite = 0L

    private val scale = ScaleGestureDetector(host, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            seekPosition = null
            focusX = detector.focusX
            focusY = detector.focusY
            return preferences.pinchZoom || preferences.pan
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val settings = preferences
            if (settings.pinchZoom) host.scaleVideoBy(detector.scaleFactor)
            if (settings.pan) host.panVideoBy(detector.focusX - focusX, detector.focusY - focusY)
            focusX = detector.focusX
            focusY = detector.focusY
            return true
        }
    }).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    private val gesture = GestureDetector(host, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (!pinched && !host.locked && !host.isInPictureInPictureMode) host.toggleController()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            val player = host.controller ?: return true
            if (host.locked || host.isInPictureInPictureMode) return true
            val settings = preferences
            val location = event.x / width()
            if (settings.doubleTap == "off") {
                host.toggleController()
                return true
            }
            if (settings.doubleTap == "play" || (settings.doubleTap == "both" && location in 0.33f..0.67f)) {
                host.togglePlaybackState()
                return true
            }
            if (!player.isCurrentMediaItemSeekable) return true
            val diff = settings.seekSeconds * (if (location < .5f) -1000L else 1000L)
            val now = SystemClock.elapsedRealtime()
            val itemId = player.currentMediaItem?.mediaId
            val repeating = diff == lastDoubleDirection && now - lastTapTime < 700L && itemId == lastDoubleItem
            val observed = player.currentPosition
            val baseline = lastDoubleTarget?.takeIf { repeating && abs(it - observed) < abs(diff) * 2L } ?: observed
            val goal = (baseline + diff).coerceIn(0L, duration(player) ?: Long.MAX_VALUE)
            player.seekTo(goal)
            repeatedSeek = (if (repeating) repeatedSeek else 0L) + goal - baseline
            lastTapTime = now
            lastDoubleTarget = goal
            lastDoubleDirection = diff
            lastDoubleItem = itemId
            val sign = if (diff > 0L) "+" else "−"
            val side = if (diff > 0L) GestureFeedback.Side.Right else GestureFeedback.Side.Left
            host.showGestureFeedback(side, "$sign${abs(repeatedSeek) / 1000} s")
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            val player = host.controller ?: return
            val settings = preferences
            val rate = settings.holdRate
            if (!settings.holdSpeed || !down || pinched || host.locked || host.isInPictureInPictureMode ||
                !player.playWhenReady || player.playbackParameters.speed >= rate
            ) return
            val original = player.playbackParameters
            temporarySpeed = player to original
            player.playbackParameters = original.withSpeed(rate)
            host.showGestureFeedback(GestureFeedback.Side.Center, "${rate}×", keepVisible = true)
        }

        override fun onScroll(first: MotionEvent?, current: MotionEvent, dx: Float, dy: Float): Boolean {
            if (first == null || pinched) return true
            val player = host.controller ?: return true
            if (streamId != player.currentMediaItem?.mediaId) {
                seekPosition = null
                return true
            }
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
            val settings = preferences
            when (direction) {
                Direction.Seek -> if (settings.horizontalSeek && player.isCurrentMediaItemSeekable) {
                    val duration = duration(player)
                    val span = duration?.coerceAtMost(180_000L) ?: 180_000L
                    val position = (startPosition + (x / w * span * settings.seekSensitivity * 2f).toLong())
                        .coerceIn(0L, duration ?: Long.MAX_VALUE)
                    seekPosition = position
                    val offset = position - startPosition
                    val sign = if (offset < 0) "−" else "+"
                    host.showGestureFeedback(GestureFeedback.Side.Center,
                        "${formatPlayerTime(position)}  ($sign${formatPlayerTime(abs(offset))})",
                        duration?.let { position.toFloat() / it })
                }
                Direction.Volume -> if (settings.volumeSwipe) updateVolume(y / h * settings.volumeSensitivity * 2f)
                Direction.Brightness -> if (settings.brightnessSwipe) {
                    val amount = (startBrightness - y / h * 3.6f * settings.brightnessSensitivity).coerceIn(.02f, 1f)
                    host.applyGestureBrightness(amount)
                    host.showGestureFeedback(GestureFeedback.Side.Left,
                        "☀  ${(amount * 100).roundToInt()}%", amount)
                }
                Direction.None -> Unit
            }
            return true
        }
    })

    private fun updateVolume(distance: Float) {
        if (audio.isVolumeFixed) return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        val range = (max - min).coerceAtLeast(1)
        val level = (startVolume - distance * 1.8f).coerceIn(0f, if (host.volumeBoostEnabled) 2f else 1f)
        val volume = ((level.coerceAtMost(1f) * range).roundToInt() + min).coerceIn(min, max)
        val boost = (level * 100).roundToInt().coerceIn(100, 200)
        if (volume != lastSystemVolume) {
            val flags = if (host.systemVolumePanelOnHeadset && headsetConnected()) AudioManager.FLAG_SHOW_UI else 0
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, flags) }
            lastSystemVolume = volume
        }
        pendingBoost = boost.takeIf { host.volumeBoostEnabled }
        if (SystemClock.elapsedRealtime() - lastBoostWrite >= 55L) flushBoost()
        val shown = if (boost > 100) boost else (volume - min) * 100 / range
        host.showGestureFeedback(GestureFeedback.Side.Right, "Vol  $shown%", shown / 100f)
    }

    private fun flushBoost() {
        pendingBoost?.let {
            if (it != host.currentVolumeBoost && host.volumeBoostEnabled) host.applyVolumeBoost(it)
            lastBoostWrite = SystemClock.elapsedRealtime()
        }
        pendingBoost = null
    }

    private fun releaseTemporarySpeed() {
        val (player, original) = temporarySpeed ?: return
        temporarySpeed = null
        if (host.controller === player) {
            player.playbackParameters = original
        }
        host.hideGestureFeedback()
    }

    private fun headsetConnected(): Boolean = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        when (it.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> true
            else -> false
        }
    }

    fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            down = true
            direction = Direction.None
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
            releaseTemporarySpeed()
            pendingBoost = null
            pinched = true
            seekPosition = null
            cancelDetector(gesture)
        }
        scale.onTouchEvent(event)
        if (!pinched) gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && !pinched) {
            val p = host.controller
            if (p != null && p.currentMediaItem?.mediaId == streamId) seekPosition?.let(p::seekTo)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (event.actionMasked == MotionEvent.ACTION_UP) flushBoost()
            else pendingBoost = null
            releaseTemporarySpeed()
            seekPosition = null
            down = false
        }
    }

    fun cancel() {
        // Also cancels a pending single-tap callback after ACTION_UP.
        cancelDetector(gesture)
        if (down) cancellation { scale.onTouchEvent(it) }
        releaseTemporarySpeed()
        pendingBoost = null
        down = false
        seekPosition = null
        lastDoubleTarget = null
        lastTapTime = 0L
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
