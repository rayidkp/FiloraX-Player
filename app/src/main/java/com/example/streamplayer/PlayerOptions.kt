package com.example.streamplayer

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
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
        val isLockedFolder = host.isPrivatePlayback
        val loaded = p.currentMediaItem != null
        val video = buildList {
            if (loaded && p.currentTracks.containsType(C.TRACK_TYPE_VIDEO)) {
                add(action("Video quality", true) { selectTrack("Video quality", C.TRACK_TYPE_VIDEO) })
            }
            add(action("Aspect ratio", true) {
                host.dialog("Aspect ratio", PlayerActivity.ASPECTS, host.aspect, host::setAspect)
            })
            add(action(if (host.aspect == 1) "Fit to screen" else "Fill screen") { host.cycleScreenFit() })
            if (loaded) add(action("Reset zoom") { host.resetVideoZoom() })
            add(action("Rotate video") { host.rotatePlayback() })
            add(action("Follow device rotation") { host.followDeviceRotation() })
            if (loaded && !isLockedFolder) {
                add(action(if (host.showStats) "Hide stats" else "Show stats") { host.setStats(!host.showStats) })
            }
        }
        val audio = buildList {
            if (p.currentTracks.containsType(C.TRACK_TYPE_AUDIO)) {
                add(action("Audio track", true) { selectTrack("Audio track", C.TRACK_TYPE_AUDIO) })
                add(action("Equalizer", true) { this@PlayerOptions.audio() })
                add(action(if (p.volume <= 0.001f) "Unmute" else "Mute") { toggleMute() })
            }
            if (loaded && (!isLockedFolder || p.currentTracks.containsType(C.TRACK_TYPE_TEXT))) {
                add(action("Subtitle track", true) { selectTrack("Subtitle track", C.TRACK_TYPE_TEXT) })
                add(action("Subtitle style", true) { subtitles.styleDialog() })
            }
            if (loaded && !isLockedFolder) {
                add(action("Open subtitle file", true) { host.browseSubtitles() })
                subtitles.delayControl()?.let { delay ->
                    add(action("Subtitle delay", true) { AudioTrackPicker.showDelay(host, delay) })
                }
            }
        }
        val playback = buildList {
            if (loaded) {
                add(action("Speed", true) { setSpeed() })
                add(action("Repeat", true) { selectRepeat() })
                add(action("Sleep timer", true) { sleep() })
            }
            if (p.mediaItemCount > 1 && !isLockedFolder) {
                add(action("Queue", true) { host.showQueue() })
                add(action(if (p.shuffleModeEnabled) "Disable shuffle" else "Enable shuffle") { host.toggleShuffle() })
            }
            add(action("Lock controls") { host.setScreenLock(true) })
            if (loaded && host.hasPip() && p.videoSize.width > 0) {
                add(action("Picture-in-picture") { host.startPip() })
            }
            if (!isLockedFolder) {
                add(action(if (host.backgroundPlaybackEnabled) "Turn off background playback" else "Background playback") {
                    host.toggleBackgroundPlayback()
                })
            }
            if (p.playerError != null) add(action("Retry") { p.prepare(); p.play() })
        }
        val groups = listOf(
            PlayerOptionsPanel.Group("Playback", R.drawable.player_ic_play, playback),
            PlayerOptionsPanel.Group("Audio & subtitles", R.drawable.player_ic_headphones, audio),
            PlayerOptionsPanel.Group("Video & display", R.drawable.player_ic_aspect, video),
        ).filter { it.actions.isNotEmpty() }
        PlayerOptionsPanel(anchor.context).show(
            groups,
            info = if (loaded && !isLockedFolder) action("Current playback info", true) {
                CurrentPlaybackInfo.show(host, p)
            } else null,
        )
    }

    private fun action(label: String, opensPanel: Boolean = false, run: () -> Unit) =
        PlayerOptionsPanel.Action(label, opensPanel, run)

    private data class Choice(val group: Tracks.Group, val index: Int, val label: String)

    fun selectTrack(title: String, type: Int) {
        val p = host.controller ?: return
        if (type == C.TRACK_TYPE_AUDIO || type == C.TRACK_TYPE_TEXT) {
            val canImport = type == C.TRACK_TYPE_TEXT && !host.isPrivatePlayback
            AudioTrackPicker.show(
                host, p, type,
                openLocal = if (canImport) host::browseSubtitles else null,
                delay = if (canImport) subtitles.delayControl() else null,
            )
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
        val override = p.trackSelectionParameters.overrides.values
            .firstOrNull { it.mediaTrackGroup.type == type }
        val selected = choices.indexOfFirst {
            override != null && it.group.mediaTrackGroup == override.mediaTrackGroup && it.index in override.trackIndices
        } + 1
        host.dialog(title, arrayOf("Auto") + choices.map { it.label }, selected) { selectedIndex ->
            val params = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            params.setTrackTypeDisabled(type, false)
            choices.getOrNull(selectedIndex - 1)?.let { choice ->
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
        val volume = if (host.volumeBoostEnabled) {
            seekBar("Volume boost", 100, 200, host.currentVolumeBoost, "%")
        } else null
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
                boost = (volume?.progress ?: 0) + 100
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

    private fun send(action: String, data: Bundle) = host.sendPlaybackCommand(action, data)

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
