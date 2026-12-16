package com.example.streamplayer

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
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
        val network = host.networkTabPlayback
        val onOverlay = host.mainPlaybackShortcuts()
        val stream = p.currentMediaItem?.toStreamEntry()?.url?.let { Uri.parse(it).scheme }
            ?.lowercase() in setOf("https", "http")
        val canSelect = p.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
        val video = buildList {
            if (!network && loaded && canSelect && VideoVariantSelection.available(p.currentTracks).size > 1) {
                val label = if (stream) "Streaming quality" else "Video quality"
                add(action(label, true) { selectTrack(label, C.TRACK_TYPE_VIDEO) })
            }
            add(action("Aspect ratio", true) {
                host.dialog("Aspect ratio", PlayerActivity.ASPECTS, host.aspect, host::setAspect)
            })
            if (!network && "aspect" !in onOverlay) {
                add(action(if (host.fillsScreen) "Fit to screen" else "Fill screen") { host.cycleScreenFit() })
            }
            if (loaded) add(action("Reset zoom") { host.resetVideoZoom() })
            if ("rotate" !in onOverlay) add(action("Rotate video") { host.rotatePlayback() })
            add(action("Follow device rotation") { host.followDeviceRotation() })
            if (loaded && !isLockedFolder) {
                add(action(if (host.showStats) "Hide stats" else "Show stats") { host.setStats(!host.showStats) })
            }
        }
        val audio = buildList {
            if (p.currentTracks.hasSupportedType(C.TRACK_TYPE_AUDIO)) {
                if (!network && canSelect && "audio" !in onOverlay) {
                    add(action("Audio track", true) { selectTrack("Audio track", C.TRACK_TYPE_AUDIO) })
                }
                add(action("Equalizer", true) { this@PlayerOptions.audio() })
                if ("mute" !in onOverlay) add(action(if (p.volume <= 0.001f) "Unmute" else "Mute") { toggleMute() })
            }
            val subtitleTracks = canSelect && p.currentTracks.hasSupportedType(C.TRACK_TYPE_TEXT)
            val subtitleSelectorAvailable = loaded && (!isLockedFolder || subtitleTracks)
            if (!network && "subtitles" !in onOverlay && subtitleSelectorAvailable) {
                val label = if (subtitleTracks) "Subtitle track" else "Subtitle options"
                add(action(label, true) { selectTrack(label, C.TRACK_TYPE_TEXT) })
            }
            if (loaded && subtitleTracks) add(action("Subtitle style", true) { subtitles.styleDialog() })
            // Local subtitle import and delay are available in the subtitle selector.
        }
        val playback = buildList {
            if (loaded) {
                if (!network && "speed" !in onOverlay) add(action("Speed", true) { setSpeed() })
                if (!network && "repeat" !in onOverlay) add(action("Repeat", true) { selectRepeat() })
                add(action("Sleep timer", true) { sleep() })
            }
            if (!network && !isLockedFolder && p.mediaItemCount > 1) {
                if ("queue" !in onOverlay) add(action("Queue", true) { host.showQueue() })
                if ("shuffle" !in onOverlay) {
                    add(action(if (p.shuffleModeEnabled) "Disable shuffle" else "Enable shuffle") { host.toggleShuffle() })
                }
            }
            if ("lock" !in onOverlay) add(action("Lock controls") { host.setScreenLock(true) })
            if ("pip" !in onOverlay && loaded && host.hasPip() && p.videoSize.width > 0) {
                add(action("Picture-in-picture") { host.startPip() })
            }
            if ("background" !in onOverlay && !isLockedFolder) {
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

    fun showStreamingTracks() {
        val p = host.controller ?: return
        if (!host.networkTabPlayback || host.isPrivatePlayback) return
        val itemId = p.currentMediaItem?.mediaId
        val itemIndex = p.currentMediaItemIndex
        val choices = buildList<Pair<String, () -> Unit>> {
            if (itemId != null && p.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) {
                val variants = VideoVariantSelection.available(p.currentTracks)
                if (variants.size > 1) {
                    val quality = variants.getOrNull(VideoVariantSelection.selectedIndex(p, variants) - 1)?.label ?: "Auto"
                    add("Quality · $quality" to { selectTrack("Streaming quality", C.TRACK_TYPE_VIDEO) })
                }
                if (p.currentTracks.hasSupportedType(C.TRACK_TYPE_AUDIO)) {
                    add("Audio" to { selectTrack("Audio track", C.TRACK_TYPE_AUDIO) })
                }
            }
            if (itemId != null) add("Subtitles" to { selectTrack("Subtitle track", C.TRACK_TYPE_TEXT) })
        }
        val dialog = MaterialAlertDialogBuilder(host).setTitle("Streaming tracks")
            .setNegativeButton(android.R.string.cancel, null)
        if (choices.isEmpty()) dialog.setMessage("Tracks aren’t available yet.")
        else dialog.setItems(choices.map { it.first }.toTypedArray()) { _, index ->
            if (host.controller === p && host.networkTabPlayback && p.currentMediaItem?.mediaId == itemId &&
                p.currentMediaItemIndex == itemIndex
            ) choices[index].second()
        }
        dialog.show()
    }

    private fun action(label: String, opensPanel: Boolean = false, run: () -> Unit) =
        PlayerOptionsPanel.Action(label, opensPanel, run)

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
        val item = p.currentMediaItem ?: return
        if (type != C.TRACK_TYPE_VIDEO || !p.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return
        val mediaIndex = p.currentMediaItemIndex
        val variants = VideoVariantSelection.available(p.currentTracks)
        if (variants.size < 2) return
        host.dialog(title, arrayOf("Auto") + variants.map { it.label }, VideoVariantSelection.selectedIndex(p, variants)) { index ->
            if (host.controller !== p) return@dialog
            if (!VideoVariantSelection.apply(p, item.mediaId, mediaIndex, variants.getOrNull(index - 1))) {
                host.showMessage("This quality is no longer available")
            }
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
        val dialog = MaterialAlertDialogBuilder(host).setTitle("Equalizer")
        val context = dialog.context
        val primary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, android.graphics.Color.GRAY)
        val active = ColorStateList.valueOf(primary)
        val inactive = ColorStateList.valueOf(MaterialColors.getColor(context, MaterialR.attr.colorOutlineVariant, primary))
        val textFallback = TextView(context).currentTextColor
        val textColor = MaterialColors.getColor(context, MaterialR.attr.colorOnSurface, textFallback)
        val area = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        fun seekBar(label: String, min: Int, max: Int, value: Int, unit: String): SeekBar {
            val title = TextView(context).apply { setTextColor(textColor) }
            val seek = SeekBar(context).apply {
                progressTintList = active
                thumbTintList = active
                progressBackgroundTintList = inactive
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
        val scroll = ScrollView(context).apply { addView(area) }
        dialog.setView(scroll)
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
