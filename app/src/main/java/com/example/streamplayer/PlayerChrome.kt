package com.example.streamplayer

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.math.roundToInt

/** The only player control layer; PlayerView renders video, captions and buffering. */
@OptIn(UnstableApi::class)
internal class PlayerChrome(
    private val host: PlayerActivity,
    private val layer: FrameLayout,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val targets = mutableListOf<View>()
    private val title = text(16f)
    private val elapsed = timeLabel()
    private val duration = timeLabel()
    private val percent = 1_000
    private var player: Player? = null
    private var scrubbing = false
    private var scrubDuration = 0L
    private var suppressed = false
    private var locked = false
    private var hidden = false
    private var forceControls = false
    private val header = LinearLayout(host)
    private val footer = LinearLayout(host)
    private val transport = LinearLayout(host)
    private val lockBadge = FrameLayout(host)
    private val wide = mutableListOf<View>()
    private val hide = Runnable { setVisible(false) }
    private val tick = object : Runnable {
        override fun run() {
            if (!layer.isShown || hidden) return
            drawTime()
            handler.postDelayed(this, 500)
        }
    }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    val menuAnchor: ImageButton
    private val play: ImageButton
    private val previous: ImageButton
    private val next: ImageButton
    private val pip: ImageButton
    private val mute: ImageButton
    private val repeat: ImageButton
    private val seek = SeekBar(host).apply {
        max = percent
        contentDescription = "Playback position"
        progressTintList = tint(ACCENT)
        secondaryProgressTintList = tint(0x9ABCC3CD.toInt())
        progressBackgroundTintList = tint(0x51FFFFFF)
        thumbTintList = tint(ACCENT)
        minHeight = dp(36)
        splitTrack = false
        setPadding(dp(12), 0, dp(12), 0)
    }

    init {
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(4), 0, dp(5), 0)
        header.background = fade(GradientDrawable.Orientation.TOP_BOTTOM, 0xEB08080C.toInt())
        layer.addView(header, position(-1, dp(58), Gravity.TOP))
        header.addView(icon(R.drawable.player_ic_back, "Back") {
            host.onBackPressedDispatcher.onBackPressed()
        }, width(44))
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.setPadding(dp(4), 0, dp(4), 0)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        wide += icon(R.drawable.player_ic_speed, "Playback speed", host::showPlaybackSpeed)
        wide += icon(R.drawable.player_ic_audio, "Audio track") { host.showPlaybackTrack(C.TRACK_TYPE_AUDIO) }
        wide += icon(R.drawable.player_ic_captions, "Subtitle track") { host.showPlaybackTrack(C.TRACK_TYPE_TEXT) }
        wide.forEach { header.addView(it, width(44)) }
        header.addView(icon(R.drawable.player_ic_queue, "Queue", ::showQueue), width(44))
        menuAnchor = icon(R.drawable.player_ic_more, "More playback options", host::showPlaybackOptions)
        header.addView(menuAnchor, width(44))

        transport.orientation = LinearLayout.HORIZONTAL
        transport.gravity = Gravity.CENTER
        val halo = GradientDrawable().apply {
            setColor(0x4D0B0B10)
            cornerRadius = dp(48).toFloat()
        }
        transport.background = halo
        transport.setPadding(dp(14), dp(6), dp(14), dp(6))
        layer.addView(transport, position(-2, -2, Gravity.CENTER))
        previous = icon(R.drawable.player_ic_previous, "Previous item") {
            player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0L) }
        }
        transport.addView(previous, width(48, 50))
        play = icon(R.drawable.player_ic_play, "Play", ::togglePlayback).apply {
            setColorFilter(INK)
            background = ripple(Color.BLACK, ACCENT, 36)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(17), dp(17), dp(17), dp(17))
        }
        transport.addView(play, width(60, 60).apply { setMargins(dp(12), 0, dp(12), 0) })
        next = icon(R.drawable.player_ic_next, "Next item") {
            player?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
        }
        transport.addView(next, width(48, 50))

        footer.orientation = LinearLayout.VERTICAL
        footer.gravity = Gravity.CENTER_HORIZONTAL
        footer.setPadding(dp(12), dp(15), dp(12), dp(5))
        footer.background = fade(GradientDrawable.Orientation.BOTTOM_TOP, 0xF708080C.toInt())
        layer.addView(footer, position(-1, -2, Gravity.BOTTOM))
        val timeline = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), 0, dp(7), 0)
        }
        timeline.addView(elapsed, LinearLayout.LayoutParams(-2, -2))
        timeline.addView(seek, LinearLayout.LayoutParams(0, dp(38), 1f))
        timeline.addView(duration, LinearLayout.LayoutParams(-2, -2))
        footer.addView(timeline, LinearLayout.LayoutParams(-1, -2))
        targets += seek
        val utility = LinearLayout(host).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        utility.addView(icon(R.drawable.player_ic_lock, "Lock controls") { host.setScreenLock(true) }, width(48))
        utility.addView(icon(R.drawable.player_ic_aspect, "Aspect ratio", host::showPlaybackAspect), width(48))
        repeat = icon(R.drawable.player_ic_repeat, "Repeat mode", host::showPlaybackRepeat)
        utility.addView(repeat, width(48))
        pip = icon(R.drawable.player_ic_pip, "Picture-in-picture", host::startPip)
        utility.addView(pip, width(48))
        mute = icon(R.drawable.player_ic_audio, "Mute", host::togglePlaybackMute)
        utility.addView(mute, width(48))
        footer.addView(utility, LinearLayout.LayoutParams(-2, -2))

        layer.addView(lockBadge, position(-2, -2, Gravity.TOP or Gravity.END))
        val unlock = icon(R.drawable.player_ic_unlock, "Unlock controls") { host.setScreenLock(false) }
            .apply { background = ripple(Color.WHITE, 0xB317171D.toInt(), 28) }
        lockBadge.addView(unlock, position(dp(48), dp(48), Gravity.CENTER))
        lockBadge.visibility = View.GONE

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                scrubbing = true
                scrubDuration = player?.duration?.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0
                handler.removeCallbacks(hide)
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && scrubDuration > 0) {
                    val ms = scrubDuration * progress / percent
                    if (scrubbing) elapsed.text = formatPlayerTime(ms)
                    else player?.takeIf { it.isCurrentMediaItemSeekable }?.seekTo(ms)
                }
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                if (scrubDuration > 0) player?.takeIf { it.isCurrentMediaItemSeekable }
                    ?.seekTo(scrubDuration * bar.progress / percent)
                scrubbing = false
                scheduleHide()
            }
        })

        layer.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) resize(right - left)
        }
        ViewCompat.setOnApplyWindowInsetsListener(layer) { _, insets ->
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            header.setPadding(dp(4) + cut.left, cut.top, dp(5) + cut.right, 0)
            header.layoutParams = position(-1, dp(58) + cut.top, Gravity.TOP)
            footer.setPadding(dp(12) + cut.left, dp(15), dp(12) + cut.right, dp(5) + cut.bottom)
            lockBadge.layoutParams = position(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6) + cut.top
                marginEnd = dp(6) + cut.right
            }
            insets
        }
    }

    fun bind(value: Player?) {
        player?.removeListener(listener)
        player = value
        value?.addListener(listener)
        refresh()
        if (value != null && !suppressed && !hidden) show()
        else if (value == null) {
            handler.removeCallbacks(tick)
            handler.removeCallbacks(hide)
        }
    }

    fun forceVisible(value: Boolean) {
        forceControls = value
        if (value) show() else scheduleHide()
    }

    fun setLocked(value: Boolean) {
        locked = value
        show()
    }

    fun suppress(value: Boolean) {
        suppressed = value
        if (value) setVisible(false) else show()
    }

    fun intercepts(event: MotionEvent): Boolean = targets.any {
        if (!it.isShown || it.width == 0 || it.height == 0) return@any false
        val xy = IntArray(2)
        it.getLocationOnScreen(xy)
        event.rawX >= xy[0] && event.rawX < xy[0] + it.width &&
            event.rawY >= xy[1] && event.rawY < xy[1] + it.height
    }

    fun show() {
        if (suppressed) return
        setVisible(true)
        scheduleHide()
    }

    fun toggle() {
        if (suppressed) return
        if (hidden) show() else if (!forceControls) setVisible(false)
    }

    private fun setVisible(value: Boolean) {
        hidden = !value
        val normal = value && !locked && !suppressed
        val lock = value && locked && !suppressed
        listOf(header, footer, transport).forEach { it.visibility = if (normal) View.VISIBLE else View.INVISIBLE }
        lockBadge.visibility = if (lock) View.VISIBLE else View.GONE
        handler.removeCallbacks(hide)
        handler.removeCallbacks(tick)
        if (normal) handler.post(tick)
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hide)
        if (!hidden && !suppressed && !scrubbing && !forceControls && (locked || player?.isPlaying == true)) {
            handler.postDelayed(hide, 3500)
        }
    }

    private fun refresh() {
        val p = player
        val playing = p?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } == true
        play.setImageResource(if (playing) R.drawable.player_ic_pause else R.drawable.player_ic_play)
        play.contentDescription = if (playing) "Pause" else "Play"
        showState(next, p?.hasNextMediaItem() == true)
        showState(previous, p?.let { it.hasPreviousMediaItem() || it.isCurrentMediaItemSeekable } == true)
        showState(pip, host.hasPip())
        val muted = (p?.volume ?: 1f) <= .001f
        mute.setImageResource(if (muted) R.drawable.player_ic_mute else R.drawable.player_ic_audio)
        mute.contentDescription = if (muted) "Unmute" else "Mute"
        mute.setColorFilter(if (muted) ACCENT else Color.WHITE)
        val repeatMode = p?.repeatMode ?: Player.REPEAT_MODE_OFF
        repeat.setImageResource(if (repeatMode == Player.REPEAT_MODE_ONE) R.drawable.player_ic_one else R.drawable.player_ic_repeat)
        repeat.setColorFilter(if (repeatMode != Player.REPEAT_MODE_OFF) ACCENT else Color.WHITE)
        title.text = p?.currentMediaItem?.mediaMetadata?.title?.takeIf { it.isNotBlank() } ?: "StreamPlayer"
        drawTime()
        scheduleHide()
    }

    private fun drawTime() {
        if (scrubbing) return
        val p = player
        val total = p?.duration?.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0
        val position = p?.currentPosition?.coerceAtLeast(0) ?: 0
        val buffered = p?.bufferedPosition?.coerceAtLeast(0) ?: 0
        elapsed.text = formatPlayerTime(position)
        duration.text = if (total == 0L) "—" else formatPlayerTime(total)
        seek.isEnabled = total > 0 && p?.isCurrentMediaItemSeekable == true
        seek.progress = progress(position, total)
        seek.secondaryProgress = progress(buffered, total)
        scrubDuration = total
    }

    private fun progress(position: Long, total: Long): Int =
        if (total <= 0) 0 else (position.toDouble() / total * percent).roundToInt().coerceIn(0, percent)

    private fun togglePlayback() {
        val p = player ?: return
        if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause()
        else {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
    }

    private fun showQueue() {
        val p = player ?: return
        if (p.mediaItemCount == 0) return
        val names = Array(p.mediaItemCount) { index ->
            p.getMediaItemAt(index).mediaMetadata.title?.toString()?.takeIf(String::isNotBlank)
                ?: "Item ${index + 1}"
        }
        host.dialog("Queue", names, p.currentMediaItemIndex) { p.seekToDefaultPosition(it); p.play() }
    }

    private fun resize(widthPx: Int) {
        val landscapeRoom = widthPx >= dp(510)
        wide.forEach { it.visibility = if (landscapeRoom) View.VISIBLE else View.GONE }
    }

    private fun showState(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else .36f
    }

    private fun icon(@DrawableRes icon: Int, label: String, click: () -> Unit): ImageButton =
        ImageButton(host).apply {
            contentDescription = label
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            background = ripple(ACCENT, Color.TRANSPARENT, 28)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                handler.removeCallbacks(hide)
                click()
                scheduleHide()
            }
            targets += this
        }

    private fun text(size: Float) = TextView(host).apply {
        textSize = size
        setTextColor(Color.WHITE)
        includeFontPadding = false
    }

    private fun timeLabel() = text(12f).apply {
        typeface = Typeface.create("monospace", Typeface.NORMAL)
        setTextColor(0xFFD5D4DB.toInt())
        minWidth = dp(38)
        gravity = Gravity.CENTER
    }

    private fun tint(color: Int) = ColorStateList.valueOf(color)
    private fun fade(direction: GradientDrawable.Orientation, near: Int) =
        GradientDrawable(direction, intArrayOf(near, 0x0008080C))
    private fun ripple(highlight: Int, fill: Int, radius: Int): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(radius).toFloat() }
        return RippleDrawable(tint((highlight and 0xFFFFFF) or 0x44000000), shape, mask)
    }

    private fun dp(value: Int) = (value * host.resources.displayMetrics.density).roundToInt()
    private fun width(w: Int, h: Int = 48) = LinearLayout.LayoutParams(dp(w), dp(h))
    private fun position(w: Int, h: Int, where: Int) = FrameLayout.LayoutParams(w, h, where)

    companion object {
        private val ACCENT = 0xFFFFD66B.toInt()
        private val INK = 0xFF1B1408.toInt()
    }
}
