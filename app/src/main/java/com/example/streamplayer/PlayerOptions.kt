package com.example.streamplayer

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.widget.PopupMenu
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.SessionCommand
import com.google.android.material.dialog.MaterialAlertDialogBuilder

@OptIn(UnstableApi::class)
internal class PlayerOptions(
    private val host: PlayerActivity,
    private val anchor: View,
    private val subtitles: ExternalSubtitles,
) {
    private var previousVolume = 1f
    private var boost = 100
    private var equalizer = IntArray(5)
    private var defaultSpeedIndex = 3

    fun show() {
        val p = host.controller ?: return
        val menu = PopupMenu(host, anchor)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += "Video quality" to { selectTrack("Video quality", C.TRACK_TYPE_VIDEO) }
        actions += "Audio track" to { selectTrack("Audio track", C.TRACK_TYPE_AUDIO) }
        actions += "Subtitle track" to { selectTrack("Subtitle track", C.TRACK_TYPE_TEXT) }
        actions += "Playback speed" to { setSpeed() }
        actions += "Aspect ratio" to {
            host.dialog("Aspect ratio", PlayerActivity.ASPECTS, host.aspect, host::setAspect)
        }
        actions += (if (host.aspect == 1) "Fit to screen" else "Fill screen") to { host.cycleScreenFit() }
        actions += "Reset zoom" to { host.resetVideoZoom() }
        if (p.mediaItemCount > 1) {
            actions += "Queue" to { host.showQueue() }
            actions += (if (p.shuffleModeEnabled) "Disable shuffle" else "Enable shuffle") to { host.toggleShuffle() }
        }
        actions += "Repeat" to { selectRepeat() }
        actions += "Rotate video" to { host.rotatePlayback() }
        actions += "Follow device rotation" to { host.followDeviceRotation() }
        actions += (if (p.volume <= 0.001f) "Unmute" else "Mute") to { toggleMute() }
        actions += "Lock screen" to { host.setScreenLock(true) }
        if (host.hasPip()) actions += "Picture-in-picture" to { host.startPip() }
        actions += "Sleep timer" to { sleep() }
        actions += "Open subtitle file" to { host.browseSubtitles() }
        actions += "Subtitle style" to { subtitles.styleDialog() }
        actions += "Subtitle delay" to { subtitles.delayDialog() }
        actions += "Equalizer" to { audio() }
        actions += (if (host.showStats) "Hide stats" else "Show stats") to { host.setStats(!host.showStats) }
        if (p.playerError != null) actions += "Retry" to { p.prepare(); p.play() }
        actions.forEachIndexed { index, action -> menu.menu.add(0, index + 1, index, action.first) }
        menu.setOnMenuItemClickListener {
            actions.getOrNull(it.itemId - 1)?.second?.invoke()
            true
        }
        menu.show()
    }

    private data class Choice(val group: Tracks.Group, val index: Int, val label: String)

    fun selectTrack(title: String, type: Int) {
        val p = host.controller ?: return
        if (type == C.TRACK_TYPE_AUDIO) {
            AudioTrackPicker.show(host, p)
            return
        }
        val choices = p.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
                val f = group.getTrackFormat(index)
                val titleParts = mutableListOf<String>()
                f.label?.takeIf(String::isNotBlank)?.let(titleParts::add)
                f.language?.takeIf { it.isNotBlank() && it != "und" }?.let(titleParts::add)
                if (type == C.TRACK_TYPE_VIDEO) {
                    if (f.height > 0) titleParts.add("${f.height}p")
                    if (f.bitrate > 0) titleParts.add("${f.bitrate / 1000} kbps")
                }
                if (titleParts.isEmpty()) titleParts.add("Track ${index + 1}")
                Choice(group, index, titleParts.joinToString(" · "))
            }
        }
        val fixed = if (type == C.TRACK_TYPE_TEXT) arrayOf("Auto", "Off") else arrayOf("Auto")
        val override = p.trackSelectionParameters.overrides.values
            .firstOrNull { it.mediaTrackGroup.type == type }
        val selected = when {
            type in p.trackSelectionParameters.disabledTrackTypes -> if (fixed.size > 1) 1 else 0
            override == null -> 0
            else -> choices.indexOfFirst {
                it.group.mediaTrackGroup == override.mediaTrackGroup && it.index in override.trackIndices
            }.let { if (it < 0) 0 else it + fixed.size }
        }
        host.dialog(title, fixed + choices.map { it.label }, selected) { selectedIndex ->
            val params = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            val disable = fixed.size == 2 && selectedIndex == 1
            params.setTrackTypeDisabled(type, disable)
            choices.getOrNull(selectedIndex - fixed.size)?.let { choice ->
                params.setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index))
            }
            p.trackSelectionParameters = params.build()
        }
    }

    fun setSpeed() {
        val p = host.controller ?: return
        val speeds = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val selected = speeds.indexOf(p.playbackParameters.speed).takeIf { it >= 0 } ?: defaultSpeedIndex
        host.dialog("Playback speed", speeds.map { "${it}×" }.toTypedArray(), selected) {
            defaultSpeedIndex = it
            p.setPlaybackSpeed(speeds[it])
        }
    }

    fun selectRepeat() {
        val p = host.controller ?: return
        host.dialog("Repeat", arrayOf("Off", "One", "All"), p.repeatMode) { p.repeatMode = it }
    }

    fun toggleMute() {
        val p = host.controller ?: return
        if (p.volume > .001f) {
            previousVolume = p.volume
            p.volume = 0f
        } else p.volume = previousVolume.coerceAtLeast(.01f)
    }

    private fun sleep() {
        val minutes = listOf(0, 5, 10, 15, 30, 45, 60, 90)
        host.dialog("Sleep timer", minutes.map { if (it == 0) "Off" else "$it min" }.toTypedArray()) {
            val m = minutes[it]
            send(PlaybackService.COMMAND_SLEEP, Bundle().apply { putLong("delayMs", m * 60_000L) })
        }
    }

    fun audio() {
        val area = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        fun seekBar(label: String, min: Int, max: Int, value: Int, unit: String): SeekBar {
            val title = TextView(host)
            val seek = SeekBar(host).apply {
                this.max = max - min
                progress = value - min
                contentDescription = label
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, p: Int, fromUser: Boolean) {
                        title.text = "$label  ${p + min}$unit"
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            }
            title.text = "$label  $value$unit"
            area.addView(title)
            area.addView(seek, LinearLayout.LayoutParams(-1, -2))
            return seek
        }
        val volume = seekBar("Volume boost", 100, 200, boost, "%")
        val frequencies = arrayOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
        val bands = Array(5) { index -> seekBar(frequencies[index], -12, 12, equalizer[index], " dB") }
        val scroll = ScrollView(host).apply { addView(area) }
        MaterialAlertDialogBuilder(host).setTitle("Equalizer").setView(scroll)
            .setNeutralButton("Reset") { _, _ ->
                boost = 100
                equalizer = IntArray(5)
                applyAudio()
            }
            .setPositiveButton("Apply") { _, _ ->
                boost = volume.progress + 100
                equalizer = IntArray(bands.size) { bands[it].progress - 12 }
                applyAudio()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun applyAudio() {
        send(PlaybackService.COMMAND_AUDIO, Bundle().apply {
            putInt("boost", boost)
            putIntArray("eq", equalizer)
        })
    }

    private fun send(action: String, data: Bundle) {
        val controller = host.controller ?: return
        val command = SessionCommand(action, Bundle.EMPTY)
        if (controller.isSessionCommandAvailable(command)) controller.sendCustomCommand(command, data)
        else host.showMessage("Control unavailable")
    }

    fun save(bundle: Bundle) {
        bundle.putFloat("previousVolume", previousVolume)
        bundle.putInt("audioBoost", boost)
        bundle.putIntArray("equalizer", equalizer)
        bundle.putInt("defaultSpeedIndex", defaultSpeedIndex)
    }

    fun restore(bundle: Bundle?) {
        if (bundle == null) return
        previousVolume = bundle.getFloat("previousVolume", 1f)
        boost = bundle.getInt("audioBoost", 100)
        bundle.getIntArray("equalizer")?.takeIf { it.size == 5 }?.let { equalizer = it }
        defaultSpeedIndex = bundle.getInt("defaultSpeedIndex", 3)
    }
}
