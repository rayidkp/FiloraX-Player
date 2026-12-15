package com.example.streamplayer

import androidx.media3.common.C
import androidx.media3.common.Format
import java.util.Locale

internal object TrackLabels {
    fun subtitle(format: Format, ordinal: Int): String {
        val lang = language(format.language)
        val label = format.label?.trim()?.takeIf { it.isNotEmpty() && !it.equals(lang, ignoreCase = true) }
        val details = listOfNotNull(lang, label, "Forced".takeIf { format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 })
        return "Subtitle $ordinal" + if (details.isEmpty()) "" else " – " + details.joinToString(" · ")
    }

    fun audio(format: Format, ordinal: Int, details: AudioTrackDetails? = null): String {
        val language = language(format.language)
        val name = language ?: format.label?.trim()?.takeIf(String::isNotEmpty) ?: "Audio $ordinal"
        val streamRate = format.bitrate.takeIf { it > 0 }
        val bitrate = streamRate ?: details?.bitrate
        val rateLabel = bitrate?.let {
            val estimate = if (streamRate == null && details?.estimated == true) "≈" else ""
            "$estimate${(it + 500L) / 1000} kbps"
        } ?: "Bitrate unavailable"
        val codecLabel = codec(format) ?: details?.mime?.let(::codecMime) ?: "Codec unavailable"
        val metadata = listOfNotNull(codecLabel, channels(format.channelCount), rateLabel)
        return if (metadata.isEmpty()) name else "[${metadata.joinToString(" - ")}] - $name"
    }

    private fun language(code: String?): String? {
        val clean = code?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) } ?: return null
        val locale = Locale.forLanguageTag(clean.replace('_', '-'))
        return locale.getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() } ?: clean
    }

    private fun channels(count: Int) = when (count) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        in 3..64 -> "$count ch"
        else -> null
    }

    private fun codec(format: Format) = codecMime(format.sampleMimeType)
        ?: format.codecs?.takeIf(String::isNotBlank)

    private fun codecMime(mime: String?): String? = when (mime) {
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "DD"
        "audio/eac3" -> "DDP"
        "audio/eac3-joc" -> "DDP Atmos"
        "audio/ac4" -> "AC-4"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/alac" -> "ALAC"
        "audio/mpeg" -> "MP3"
        "audio/raw" -> "PCM"
        "audio/true-hd" -> "TrueHD"
        "audio/vnd.dts" -> "DTS"
        "audio/vnd.dts.hd" -> "DTS-HD"
        else -> mime?.takeIf { it.startsWith("audio/") }
            ?.removePrefix("audio/")?.takeUnless { it.isBlank() || it == "unknown" }
    }
}
