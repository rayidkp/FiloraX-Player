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
    private val title = text(15f)
    private val time = timeLabel()
    private val shade = View(host).apply { setBackgroundColor(0x1E000000) }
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
    private val quickActions = linkedMapOf<String, View>()
    private val utilities = linkedMapOf<String, View>()
    private lateinit var utilityRow: LinearLayout
    private lateinit var timeRow: LinearLayout
    private lateinit var rotateButton: View
    private var hiddenShortcuts = defaultHiddenPlayerShortcuts
    private var layerWidth = 0
    private var sideInsets = 0
    private var accent = DEFAULT_ACCENT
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
    private val fullscreen: ImageButton
    private val shuffle: ImageButton
    private val mute: ImageButton
    private val repeat: ImageButton
    private val seek = SeekBar(host).apply {
        max = percent
        contentDescription = "Playback position"
        progressDrawable = androidx.appcompat.content.res.AppCompatResources.getDrawable(host, R.drawable.player_timeline)
        thumb = androidx.appcompat.content.res.AppCompatResources.getDrawable(host, R.drawable.player_timeline_thumb)
        thumbOffset = dp(6)
        minHeight = dp(32)
        splitTrack = false
        setPadding(dp(7), 0, dp(7), 0)
    }

    init {
        layer.addView(shade, position(-1, -1, Gravity.CENTER))
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(4), 0, dp(5), 0)
        header.background = fade(GradientDrawable.Orientation.TOP_BOTTOM, 0xC9000000.toInt())
        layer.addView(header, position(-1, dp(58), Gravity.TOP))
        header.addView(icon(R.drawable.player_ic_back, "Back") {
            host.onBackPressedDispatcher.onBackPressed()
        }, width(44))
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.setPadding(dp(4), 0, dp(4), 0)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        quickActions["audio"] = icon(R.drawable.player_ic_audio, "Audio track") { host.showPlaybackTrack(C.TRACK_TYPE_AUDIO) }
        quickActions["subtitles"] = icon(R.drawable.player_ic_captions, "Subtitle track") { host.showPlaybackTrack(C.TRACK_TYPE_TEXT) }
        quickActions["queue"] = icon(R.drawable.player_ic_queue, "Queue", ::showQueue)
        quickActions["speed"] = icon(R.drawable.player_ic_speed, "Playback speed", host::showPlaybackSpeed)
        quickActions.values.forEach { header.addView(it, width(44)) }
        menuAnchor = icon(R.drawable.player_ic_more, "More playback options", host::showPlaybackOptions)
        header.addView(menuAnchor, width(44))

        transport.orientation = LinearLayout.HORIZONTAL
        transport.gravity = Gravity.CENTER
        transport.setPadding(dp(8), 0, dp(8), 0)
        layer.addView(transport, position(-2, -2, Gravity.CENTER))
        previous = icon(R.drawable.player_ic_previous, "Previous item") {
            player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0L) }
        }
        transport.addView(previous, width(48, 50))
        play = icon(R.drawable.player_ic_play, "Play", ::togglePlayback).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = ripple(Color.WHITE, 0x26000000, 36)
        }
        transport.addView(play, width(66, 66).apply { setMargins(dp(19), 0, dp(19), 0) })
        next = icon(R.drawable.player_ic_next, "Next item") {
            player?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
        }
        transport.addView(next, width(48, 50))

        footer.orientation = LinearLayout.VERTICAL
        footer.gravity = Gravity.START
        footer.setPadding(dp(13), dp(12), dp(13), dp(6))
        footer.background = fade(GradientDrawable.Orientation.BOTTOM_TOP, 0xE0000000.toInt())
        layer.addView(footer, position(-1, -2, Gravity.BOTTOM))
        timeRow = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), 0, 0, 0)
        }
        timeRow.addView(time, LinearLayout.LayoutParams(0, -2, 1f))
        rotateButton = icon(R.drawable.player_ic_rotate, "Rotate video", host::rotatePlayback)
        timeRow.addView(rotateButton, width(44, 42))
        footer.addView(timeRow, LinearLayout.LayoutParams(-1, dp(40)))
        footer.addView(seek, LinearLayout.LayoutParams(-1, dp(35)))
        targets += seek
        utilityRow = LinearLayout(host).apply { gravity = Gravity.START; orientation = LinearLayout.HORIZONTAL }
        fullscreen = icon(R.drawable.player_ic_fullscreen, "Fill screen", host::cycleScreenFit)
        utilities["fullscreen"] = fullscreen
        utilities["lock"] = icon(R.drawable.player_ic_lock, "Lock controls") { host.setScreenLock(true) }
        utilities["aspect"] = icon(R.drawable.player_ic_aspect, "Aspect ratio", host::showPlaybackAspect)
        pip = icon(R.drawable.player_ic_pip, "Picture-in-picture", host::startPip)
        utilities["pip"] = pip
        utilities["audio_effects"] = icon(R.drawable.player_ic_headphones,
            "Equalizer and volume boost", host::showPlaybackAudio)
        repeat = icon(R.drawable.player_ic_repeat, "Repeat mode", host::showPlaybackRepeat)
        utilities["repeat"] = repeat
        shuffle = icon(R.drawable.player_ic_shuffle, "Enable shuffle", ::toggleShuffle)
        utilities["shuffle"] = shuffle
        mute = icon(R.drawable.player_ic_audio, "Mute", host::togglePlaybackMute)
        utilities["mute"] = mute
        utilities.values.forEach { utilityRow.addView(it, width(48)) }
        footer.addView(utilityRow, LinearLayout.LayoutParams(-1, -2))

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
                    if (scrubbing) setTimes(ms, scrubDuration)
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
            if (right - left != oldRight - oldLeft) {
                layerWidth = right - left
                applyShortcutVisibility()
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(layer) { _, insets ->
            val cut = insets.getInsets(
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars(),
            )
            header.setPadding(dp(4) + cut.left, cut.top, dp(5) + cut.right, 0)
            header.layoutParams = position(-1, dp(58) + cut.top, Gravity.TOP)
            sideInsets = cut.left + cut.right
            footer.setPadding(dp(13) + cut.left, dp(12), dp(13) + cut.right, dp(6) + cut.bottom)
            applyShortcutVisibility()
            lockBadge.layoutParams = position(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6) + cut.top
                marginEnd = dp(6) + cut.right
            }
            insets
        }
        applyShortcutVisibility()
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
        listOf(shade, header, footer, transport).forEach { it.visibility = if (normal) View.VISIBLE else View.INVISIBLE }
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
        mute.setColorFilter(if (muted) accent else Color.WHITE)
        val shuffled = p?.shuffleModeEnabled == true
        shuffle.setColorFilter(if (shuffled) accent else Color.WHITE)
        shuffle.contentDescription = if (shuffled) "Disable shuffle" else "Enable shuffle"
        showState(shuffle, p != null && p.mediaItemCount > 1)
        val repeatMode = p?.repeatMode ?: Player.REPEAT_MODE_OFF
        repeat.setImageResource(if (repeatMode == Player.REPEAT_MODE_ONE) R.drawable.player_ic_one else R.drawable.player_ic_repeat)
        repeat.setColorFilter(if (repeatMode != Player.REPEAT_MODE_OFF) accent else Color.WHITE)
        refreshFit()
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
        setTimes(position, total)
        seek.isEnabled = total > 0 && p?.isCurrentMediaItemSeekable == true
        seek.progress = progress(position, total)
        seek.secondaryProgress = progress(buffered, total)
        scrubDuration = total
    }

    private fun setTimes(position: Long, total: Long) {
        val end = if (total == 0L) "—" else formatPlayerTime(total)
        time.text = "${formatPlayerTime(position)} / $end"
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

    fun showQueue() {
        val p = player ?: return
        if (p.mediaItemCount == 0) return
        val names = Array(p.mediaItemCount) { index ->
            p.getMediaItemAt(index).mediaMetadata.title?.toString()?.takeIf(String::isNotBlank)
                ?: "Item ${index + 1}"
        }
        host.dialog("Queue", names, p.currentMediaItemIndex) { p.seekToDefaultPosition(it); p.play() }
    }

    fun toggleShuffle() {
        player?.takeIf { it.mediaItemCount > 1 }?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    fun refreshFit() {
        val filled = host.aspect == 1
        fullscreen.setImageResource(if (filled) R.drawable.player_ic_fullscreen_exit else R.drawable.player_ic_fullscreen)
        fullscreen.contentDescription = if (filled) "Fit video" else "Fill screen"
        fullscreen.setColorFilter(if (filled) accent else Color.WHITE)
    }

    fun setAccentColor(color: Int) {
        if (accent == color) return
        accent = color or 0xFF000000.toInt()
        seek.progressTintList = tint(accent)
        refresh()
    }

    /** Hides optional buttons only. Transport, timeline, back and overflow cannot be disabled. */
    fun setVisibleShortcuts(hidden: Set<String>) {
        hiddenShortcuts = hidden.intersect(SHORTCUT_IDS.keys)
        applyShortcutVisibility()
    }

    private fun applyShortcutVisibility() {
        val available = (layerWidth - sideInsets).takeIf { it > 0 } ?: dp(360)
        // Keep one readable title and the back/overflow anchors even in narrow multi-window layouts.
        val quickCapacity = ((available - dp(182)) / dp(44)).coerceAtLeast(0)
        val visibleQuick = quickActions.keys.asSequence().filterNot(hiddenShortcuts::contains)
            .take(quickCapacity).toSet()
        quickActions.forEach { (id, view) ->
            view.visibility = if (id in visibleQuick) View.VISIBLE else View.GONE
        }
        val rotateVisible = "rotate" !in hiddenShortcuts
        rotateButton.visibility = if (rotateVisible) View.VISIBLE else View.GONE
        val timeHeight = dp(if (rotateVisible) 42 else 25)
        if (timeRow.layoutParams.height != timeHeight) {
            timeRow.layoutParams = LinearLayout.LayoutParams(-1, timeHeight)
        }
        val capacity = ((available - dp(26)) / dp(48)).coerceAtLeast(1)
        val visible = utilities.keys.asSequence().filter { id ->
            id !in hiddenShortcuts && (id != "pip" || host.hasPip())
        }.take(capacity).toSet()
        utilities.forEach { (id, view) -> view.visibility = if (id in visible) View.VISIBLE else View.GONE }
        utilityRow.visibility = if (visible.isEmpty()) View.GONE else View.VISIBLE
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
            background = ripple(Color.WHITE, Color.TRANSPARENT, 28)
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

    private fun timeLabel() = text(13f).apply {
        fontFeatureSettings = "tnum"
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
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
        val SHORTCUT_IDS = linkedMapOf(
            "speed" to "Playback speed", "audio" to "Audio track",
            "subtitles" to "Subtitle track", "queue" to "Queue", "rotate" to "Rotate video",
            "lock" to "Lock controls", "fullscreen" to "Fit / Fill",
            "aspect" to "Aspect ratio", "pip" to "Picture-in-picture",
            "audio_effects" to "Equalizer and volume boost", "repeat" to "Repeat",
            "shuffle" to "Shuffle", "mute" to "Mute",
        )

        private val DEFAULT_ACCENT = 0xFFB9C6EF.toInt()
    }
}
