package com.example.streamplayer

import android.content.Context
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
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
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
    private val accessibility = host.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    private val targets = mutableListOf<View>()
    private val title = text(15f)
    private val time = timeLabel()
    private val durationTime = timeLabel()
    private val percent = 1_000
    private var player: Player? = null
    private var scrubbing = false
    private var scrubMediaId: String? = null
    private val framePreview by lazy { SeekBarFramePreview(host, layer) }
    private var scrubDuration = 0L
    private var suppressed = false
    private var locked = false
    private var hidden = false
    private var forceControls = false
    private val header = LinearLayout(host)
    private val footer = LinearLayout(host)
    private val transport = LinearLayout(host)
    private var timeoutSeconds = 3
    private var materialYou = true
    private var interactions = PlayerInteractionSettings()
    private val lockBadge = FrameLayout(host)
    private val quickActions = linkedMapOf<String, View>()
    private val utilities = linkedMapOf<String, View>()
    private lateinit var utilityRow: LinearLayout
    private lateinit var rotateButton: View
    private var hiddenShortcuts = defaultHiddenPlayerShortcuts
    private var layerWidth = 0
    private var sideInsets = 0
    private var accent = com.google.android.material.color.MaterialColors.getColor(
        host, androidx.appcompat.R.attr.colorPrimary, 0xFFF6B3A9.toInt(),
    )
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

    val menuAnchor: View = title
    private val play: ImageButton
    private val replay: ImageButton
    private val forward: ImageButton
    private val fit: ImageButton
    private val repeat: ImageButton
    private val shuffle: ImageButton
    private val pip: ImageButton
    private val backgroundAudio: ImageButton
    private val mute: ImageButton
    private val seek = SeekBar(host).apply {
        max = percent
        contentDescription = "Playback position"
        progressDrawable = androidx.appcompat.content.res.AppCompatResources.getDrawable(host, R.drawable.player_timeline)
        thumb = androidx.appcompat.content.res.AppCompatResources.getDrawable(host, R.drawable.player_timeline_thumb)
        thumbOffset = dp(4)
        minHeight = dp(48)
        splitTrack = false
        setPadding(dp(7), 0, dp(7), 0)
    }

    init {
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(4), 0, dp(5), 0)
        header.background = fade(GradientDrawable.Orientation.TOP_BOTTOM, 0x9C000000.toInt())
        layer.addView(header, position(-1, dp(58), Gravity.TOP))
        header.addView(icon(R.drawable.player_ic_back, "Back") {
            host.onBackPressedDispatcher.onBackPressed()
        }, width(48))
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.gravity = Gravity.CENTER_VERTICAL
        title.setPadding(dp(4), 0, dp(4), 0)
        title.setOnLongClickListener { host.showPlaybackOptions(); true }
        ViewCompat.replaceAccessibilityAction(
            title, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            "More playback options",
        ) { _, _ -> host.showPlaybackOptions(); true }
        targets += title
        header.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        quickActions["queue"] = icon(R.drawable.player_ic_queue, "Queue", ::showQueue)
        quickActions["speed"] = icon(R.drawable.player_ic_speed, "Playback speed", host::showPlaybackSpeed)
        quickActions["audio"] = icon(R.drawable.player_ic_music_note, "Audio track") { host.showPlaybackTrack(C.TRACK_TYPE_AUDIO) }
        quickActions["subtitles"] = icon(R.drawable.player_ic_captions, "Subtitle track") { host.showPlaybackTrack(C.TRACK_TYPE_TEXT) }
        quickActions.values.forEach { header.addView(it, width(48)) }

        transport.gravity = Gravity.CENTER
        replay = icon(R.drawable.player_ic_previous, "Replay 10 seconds") { skip(false) }
        play = icon(R.drawable.player_ic_play, "Play", ::togglePlayback)
        forward = icon(R.drawable.player_ic_next, "Forward 10 seconds") { skip(true) }
        transport.addView(replay, width(48))
        transport.addView(play, width(64, 64).apply { marginStart = dp(18); marginEnd = dp(18) })
        transport.addView(forward, width(48))
        layer.addView(transport, position(-2, -2, Gravity.CENTER))

        footer.orientation = LinearLayout.VERTICAL
        footer.gravity = Gravity.START
        footer.setPadding(dp(13), 0, dp(13), dp(6))
        footer.background = fade(GradientDrawable.Orientation.BOTTOM_TOP, 0xA8000000.toInt())
        layer.addView(footer, position(-1, -2, Gravity.BOTTOM))
        val timeRow = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        time.setPadding(dp(7), 0, 0, 0)
        timeRow.addView(time, LinearLayout.LayoutParams(0, -2, 1f))
        durationTime.setPadding(0, 0, dp(7), 0)
        timeRow.addView(durationTime, LinearLayout.LayoutParams(-2, -2))
        rotateButton = icon(R.drawable.player_ic_rotate, "Rotate video", host::rotatePlayback)
        timeRow.addView(rotateButton, width(48))
        footer.addView(timeRow, LinearLayout.LayoutParams(-1, dp(48)))
        footer.addView(seek, LinearLayout.LayoutParams(-1, dp(48)))
        targets += seek
        utilityRow = LinearLayout(host).apply { gravity = Gravity.START; orientation = LinearLayout.HORIZONTAL }
        utilities["lock"] = icon(R.drawable.player_ic_lock, "Lock controls") { host.setScreenLock(true) }
        fit = icon(R.drawable.player_ic_fullscreen, "Fill screen", host::cycleScreenFit)
        utilities["aspect"] = fit
        pip = icon(R.drawable.player_ic_pip, "Picture-in-picture", host::startPip)
        utilities["pip"] = pip
        backgroundAudio = icon(R.drawable.player_ic_headphones, "Background playback", host::toggleBackgroundPlayback)
        utilities["background"] = backgroundAudio
        repeat = icon(R.drawable.player_ic_repeat, "Repeat off", ::cycleRepeat)
        utilities["repeat"] = repeat
        shuffle = icon(R.drawable.player_ic_shuffle, "Enable shuffle", ::toggleShuffle)
        utilities["shuffle"] = shuffle
        mute = icon(R.drawable.player_ic_audio, "Mute", host::togglePlaybackMute)
        utilities["mute"] = mute
        utilities.values.forEach { utilityRow.addView(it, width(48)) }
        footer.addView(utilityRow, LinearLayout.LayoutParams(-1, dp(48)))

        layer.addView(lockBadge, position(-2, -2, Gravity.TOP or Gravity.END))
        val unlock = icon(R.drawable.player_ic_unlock, "Unlock controls") { host.setScreenLock(false) }
        lockBadge.addView(unlock, position(dp(48), dp(48), Gravity.CENTER))
        lockBadge.visibility = View.GONE

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                scrubbing = true
                scrubDuration = player?.duration?.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0
                scrubMediaId = player?.currentMediaItem?.mediaId
                handler.removeCallbacks(hide)
                if (scrubDuration > 0L) showFramePreview(bar, bar.progress)
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val p = player ?: return
                val total = if (scrubbing) scrubDuration else p.duration
                if (total <= 0 || !p.isCurrentMediaItemSeekable) return
                val ms = total * progress / percent
                if (scrubbing) {
                    setTimes(ms, total)
                    showFramePreview(bar, progress)
                } else p.seekTo(ms)

            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                if (scrubDuration > 0) player?.takeIf {
                    it.isCurrentMediaItemSeekable && it.currentMediaItem?.mediaId == scrubMediaId
                }
                    ?.seekTo(scrubDuration * bar.progress / percent)
                scrubbing = false
                clearFramePreview()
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
            footer.setPadding(dp(13) + cut.left, 0, dp(13) + cut.right, dp(6) + cut.bottom)
            applyShortcutVisibility()
            lockBadge.layoutParams = position(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6) + cut.top
                marginEnd = dp(6) + cut.right
            }
            insets
        }
        applyShortcutVisibility()
        applyControllerStyle()
    }

    private var previewShown = false
    private fun showFramePreview(bar: SeekBar, value: Int) {
        if (!interactions.seekBarPreview || host.isPrivatePlayback || locked || suppressed) return
        val item = player?.currentMediaItem ?: return
        if (item.mediaId != scrubMediaId) { clearFramePreview(); return }
        val fraction = value.toFloat() / percent
        val uri = item.requestedEntry()?.url?.let(android.net.Uri::parse) ?: item.localConfiguration?.uri
        framePreview.show(bar, fraction, (scrubDuration * fraction).toLong(), uri)
        previewShown = true
    }
    private fun clearFramePreview() {
        if (previewShown) framePreview.hide()
        previewShown = false
    }

    fun bind(value: Player?) {
        clearFramePreview()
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
        if (hidden || !it.isShown || it.width == 0 || it.height == 0) return@any false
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

    fun hideForGesture() { if (!hidden && !locked && !suppressed) setVisible(false, immediate = true) }

    private fun setVisible(value: Boolean, immediate: Boolean = false) {
        if (!value || locked || suppressed) clearFramePreview()
        hidden = !value
        val normal = value && !locked && !suppressed
        val lock = value && locked && !suppressed
        listOf(header, footer, transport).forEach { fadeVisibility(it, normal, immediate = immediate || locked || suppressed) }
        fadeVisibility(lockBadge, lock, immediate = !locked || suppressed)
        handler.removeCallbacks(hide)
        handler.removeCallbacks(tick)
        if (normal) handler.post(tick)
    }

    private fun fadeVisibility(view: View, visible: Boolean, immediate: Boolean) {
        if (immediate) {
            view.animate().cancel()
            view.alpha = if (visible) 1f else 0f
            view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        } else if (visible && (view.visibility != View.VISIBLE || view.alpha < 1f)) {
            view.animate().cancel()
            if (view.visibility != View.VISIBLE) view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(150).start()
        } else if (!visible && view.visibility == View.VISIBLE) {
            view.animate().cancel()
            view.animate().alpha(0f).setDuration(150).withEndAction {
                view.visibility = View.INVISIBLE
            }.start()
        }
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hide)
        if (timeoutSeconds > 0 && !hidden && !suppressed && !scrubbing && !forceControls && !accessibility.isTouchExplorationEnabled &&
            (!locked && (player?.mediaItemCount ?: 0) > 0)
        ) {
            handler.postDelayed(hide, timeoutSeconds * 1000L)
        }
    }

    fun refresh() {
        val p = player
        val playing = p?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } == true
        play.setImageResource(if (playing) R.drawable.player_ic_pause else R.drawable.player_ic_play)
        play.contentDescription = if (playing) "Pause" else "Play"
        val muted = (p?.volume ?: 1f) <= .001f
        mute.setImageResource(if (muted) R.drawable.player_ic_mute else R.drawable.player_ic_audio)
        mute.contentDescription = if (muted) "Unmute" else "Mute"
        mute.setColorFilter(if (muted) accent else Color.WHITE)
        val canSkip = p?.isCurrentMediaItemSeekable == true
        listOf(replay, forward).forEach {
            it.isEnabled = canSkip
            it.alpha = if (canSkip) 1f else .48f
        }
        val repeating = p?.repeatMode ?: Player.REPEAT_MODE_OFF
        repeat.setImageResource(if (repeating == Player.REPEAT_MODE_ONE) R.drawable.player_ic_one else R.drawable.player_ic_repeat)
        repeat.setColorFilter(if (repeating == Player.REPEAT_MODE_OFF) Color.WHITE else accent)
        repeat.contentDescription = when (repeating) {
            Player.REPEAT_MODE_ONE -> "Repeat one"
            Player.REPEAT_MODE_ALL -> "Repeat all"
            else -> "Repeat off"
        }
        shuffle.setColorFilter(if (p?.shuffleModeEnabled == true) accent else Color.WHITE)
        shuffle.contentDescription = if (p?.shuffleModeEnabled == true) "Disable shuffle" else "Enable shuffle"
        refreshBackground()
        refreshFit()
        title.text = p?.currentMediaItem?.mediaMetadata?.title?.takeIf { it.isNotBlank() } ?: host.getString(R.string.app_name)
        drawTime()
        scheduleHide()
    }

    fun refreshBackground() {
        val backgroundEnabled = host.backgroundPlaybackEnabled
        backgroundAudio.contentDescription = if (backgroundEnabled) "Turn off background playback" else "Background playback"
        backgroundAudio.setColorFilter(if (backgroundEnabled) accent else Color.WHITE)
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
        val end = if (total == 0L) "—" else if (interactions.remainingTime)
            "−${formatPlayerTime(total - position)}" else formatPlayerTime(total)
        time.text = formatPlayerTime(position)
        durationTime.text = end
    }

    private fun progress(position: Long, total: Long): Int =
        if (total <= 0) 0 else (position.toDouble() / total * percent).roundToInt().coerceIn(0, percent)

    private fun skip(forward: Boolean) {
        val p = player?.takeIf { it.isCurrentMediaItemSeekable } ?: return
        val delta = interactions.seekSeconds * (if (forward) 1000L else -1000L)
        val end = p.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: Long.MAX_VALUE
        p.seekTo((p.currentPosition + delta).coerceIn(0L, end))
    }

    fun togglePlayback() {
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

    private fun cycleRepeat() {
        player?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    fun refreshFit() {
        val filled = host.aspect == 1
        fit.setImageResource(if (filled) R.drawable.player_ic_fullscreen_exit else R.drawable.player_ic_fullscreen)
        fit.contentDescription = if (filled) "Fit to screen" else "Fill screen"
        fit.setColorFilter(if (filled) accent else Color.WHITE)
    }

    fun setControllerBehavior(timeoutSeconds: Int, materialYou: Boolean) {
        this.timeoutSeconds = timeoutSeconds.coerceIn(0, 600)
        if (this.materialYou != materialYou) {
            this.materialYou = materialYou
            applyControllerStyle()
        }
        scheduleHide()
    }

    fun setAccentColor(color: Int) {
        val value = color or 0xFF000000.toInt()
        if (accent == value) return
        accent = value
        applyControllerStyle()
        refresh()
    }

    fun applyInteractionStyle(value: PlayerInteractionSettings) {
        if (!value.seekBarPreview) clearFramePreview()
        interactions = value
        utilityRow.gravity = when (value.alignment) {
            "center" -> Gravity.CENTER_HORIZONTAL
            "right" -> Gravity.RIGHT
            else -> Gravity.LEFT
        }
        applyControllerStyle()
        drawTime()
    }

    private fun applyControllerStyle() {
        seek.progressDrawable = androidx.appcompat.content.res.AppCompatResources.getDrawable(host, R.drawable.player_timeline)
        seek.progressTintList = tint(accent)
        seek.thumb = androidx.appcompat.content.res.AppCompatResources.getDrawable(host, R.drawable.player_timeline_thumb)
        seek.thumbOffset = dp(5)
        play.background = ripple(Color.WHITE, Color.TRANSPARENT, 32)
        play.setColorFilter(Color.WHITE)
        play.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        val playInset = dp(if (materialYou) 13 else 14)
        play.setPadding(playInset, playInset, playInset, playInset)
        val seconds = interactions.seekSeconds
        listOf(replay to false, forward to true).forEach { (button, goesForward) ->
            button.background = ripple(Color.WHITE, Color.TRANSPARENT, 24)
            button.setImageDrawable(TransportSkipIcon(dp(27), seconds, goesForward))
            button.contentDescription = "${if (goesForward) "Forward" else "Replay"} $seconds ${if (seconds == 1) "second" else "seconds"}"
        }
    }

    /** Hides optional buttons only. Transport, timeline, back and overflow cannot be disabled. */
    fun setVisibleShortcuts(hidden: Set<String>) {
        hiddenShortcuts = hidden.intersect(SHORTCUT_IDS.keys)
        applyShortcutVisibility()
    }

    private fun applyShortcutVisibility() {
        val available = (layerWidth - sideInsets).takeIf { it > 0 } ?: dp(360)
        val quickCapacity = ((available - dp(120)) / dp(48)).coerceAtLeast(0)
        // Tracks win on very narrow windows; normal portrait and landscape retain source ordering.
        val visibleQuick = listOf("audio", "subtitles", "speed", "queue")
            .filterNot(hiddenShortcuts::contains).take(quickCapacity).toSet()
        quickActions.forEach { (id, view) ->
            view.visibility = if (id in visibleQuick) View.VISIBLE else View.GONE
        }
        rotateButton.visibility = if ("rotate" !in hiddenShortcuts) View.VISIBLE else View.GONE
        val capacity = ((available - dp(26)) / dp(48)).coerceAtLeast(1)
        val visible = utilities.keys.asSequence().filter { id ->
            id !in hiddenShortcuts && (id != "pip" || host.hasPip()) && (id != "background" || !host.isPrivatePlayback)
        }.take(capacity).toSet()
        utilities.forEach { (id, view) -> view.visibility = if (id in visible) View.VISIBLE else View.GONE }
        utilityRow.visibility = if (visible.isEmpty()) View.GONE else View.VISIBLE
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
            "queue" to "Queue", "speed" to "Playback speed",
            "audio" to "Audio track", "subtitles" to "Subtitle track",
            "rotate" to "Rotate video", "lock" to "Lock controls",
            "aspect" to "Fit / Fill", "pip" to "Picture-in-picture",
            "background" to "Background playback", "repeat" to "Repeat",
            "shuffle" to "Shuffle", "mute" to "Mute",
        )

    }
}
