package com.example.streamplayer

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Read-only snapshot. Never sends media paths, network request details, or private-session data. */
@OptIn(UnstableApi::class)
internal object CurrentPlaybackInfo {
    fun show(host: PlayerActivity, p: Player) {
        if (host.isPrivatePlayback || host.controller !== p) return
        val expected = p.currentMediaItem ?: return
        val context = MaterialAlertDialogBuilder(host).context
        val pad = (22 * context.resources.displayMetrics.density).roundToInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
        }
        val scroll = ScrollView(context).apply { addView(content) }
        val dialog = MaterialAlertDialogBuilder(host).setTitle("Current playback info").setView(scroll)
            .setPositiveButton("Done", null).create()

        fun render(extra: Bundle) {
            content.removeAllViews()
            val values = linkedMapOf<String, String>()
            fun add(label: String, value: String?) { if (!value.isNullOrBlank()) values[label] = value }
            add("Title", safeTitle(p.mediaMetadata.title?.toString()))
            val duration = p.duration
            if (duration > 0 && duration != C.TIME_UNSET) add("Duration", formatPlayerTime(duration))
            if (p.isCurrentMediaItemLive) add("Stream", "Live")
            val videoFormat = selected(p, C.TRACK_TYPE_VIDEO)
            val audioFormat = selected(p, C.TRACK_TYPE_AUDIO)
            val size = p.videoSize
            val width = size.width.takeIf { it > 0 } ?: extra.getInt("videoWidth", videoFormat?.width ?: -1)
            val height = size.height.takeIf { it > 0 } ?: extra.getInt("videoHeight", videoFormat?.height ?: -1)
            if (width > 0 && height > 0) add("Resolution", "${width} × $height")
            val fps = extra.getFloat("fps", videoFormat?.frameRate ?: -1f)
            if (fps.isFinite() && fps > 0) add("Frame rate", "${decimal(fps)} fps")
            add("Video codec", codec(extra.getString("videoMime") ?: videoFormat?.sampleMimeType,
                extra.getString("videoCodec") ?: videoFormat?.codecs))
            add("Video bitrate", rate(extra.getInt("bitrate", videoFormat?.bitrate ?: -1)))
            add("Video decoder", safeToken(extra.getString("videoDecoder")))
            add("Audio codec", codec(extra.getString("audioMime") ?: audioFormat?.sampleMimeType,
                extra.getString("audioCodec") ?: audioFormat?.codecs))
            val channels = extra.getInt("audioChannels", audioFormat?.channelCount ?: -1)
            if (channels > 0) add("Audio channels", channels.toString())
            val sampleRate = extra.getInt("audioSampleRate", audioFormat?.sampleRate ?: -1)
            if (sampleRate > 0) add("Sample rate", "${decimal(sampleRate / 1000f)} kHz")
            add("Audio bitrate", rate(extra.getInt("audioBitrate", audioFormat?.bitrate ?: -1)))
            add("Audio decoder", safeToken(extra.getString("audioDecoder")))
            if (values.isEmpty()) content.addView(TextView(context).apply { text = "No playback details available yet." })
            values.forEach { (label, value) ->
                content.addView(TextView(context).apply {
                    text = "$label\n$value"
                    textSize = 15f
                    setPadding(0, pad / 4, 0, pad / 4)
                })
            }
        }

        render(Bundle.EMPTY)
        dialog.show()
        val controller = p as? MediaController ?: return
        val cmd = SessionCommand(PlaybackService.COMMAND_STATS, Bundle.EMPTY)
        if (!controller.isSessionCommandAvailable(cmd)) return
        val future = controller.sendCustomCommand(cmd, Bundle.EMPTY)
        future.addListener({
            if (!dialog.isShowing || host.isPrivatePlayback || host.controller !== p ||
                p.currentMediaItem?.mediaId != expected.mediaId
            ) return@addListener
            val response = runCatching { future.get() }.getOrNull() ?: return@addListener
            if (response.resultCode == SessionResult.RESULT_SUCCESS &&
                response.extras.getString("mediaId") == expected.mediaId
            ) render(response.extras)
        }, ContextCompat.getMainExecutor(host))
    }

    private fun selected(p: Player, type: Int): Format? =
        p.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter(group::isTrackSelected).map(group::getTrackFormat)
        }.singleOrNull() // An adaptive group can report several candidates, not one certain format.

    private fun safeTitle(value: String?): String? = value?.trim()?.take(100)?.takeIf { text ->
        text.isNotBlank() && text.none { it.isISOControl() || it in "/\\?&=@%" } &&
            !text.startsWith("http:", true) && !text.startsWith("https:", true) &&
            !text.startsWith("file:", true) && !text.startsWith("content:", true)
    }
    private fun safeToken(value: String?) =
        value?.takeIf { it.matches(Regex("[A-Za-z0-9_.+,-]{1,100}")) }
    private fun codec(mime: String?, detail: String?): String? {
        val label = when (mime) {
            "video/avc" -> "H.264 / AVC"
            "video/hevc" -> "H.265 / HEVC"
            "video/av01" -> "AV1"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/x-vnd.on2.vp8" -> "VP8"
            "video/dolby-vision" -> "Dolby Vision"
            "audio/mp4a-latm" -> "AAC"
            "audio/ac3" -> "Dolby Digital"
            "audio/eac3" -> "Dolby Digital Plus"
            "audio/eac3-joc" -> "Dolby Digital Plus / Atmos"
            "audio/true-hd" -> "Dolby TrueHD"
            "audio/opus" -> "Opus"
            "audio/flac" -> "FLAC"
            else -> mime?.substringAfter('/')?.let(::safeToken)
        }
        return listOfNotNull(label, safeToken(detail)).distinct().joinToString(" · ").ifBlank { null }
    }
    private fun rate(bps: Int) = bps.takeIf { it > 0 }?.let { "${decimal(it / 1000f)} kbps" }
    private fun decimal(value: Float) = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(value)
}
