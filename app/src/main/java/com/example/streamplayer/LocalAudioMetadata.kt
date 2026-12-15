package com.example.streamplayer

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import androidx.media3.common.Format
import java.util.Locale

internal data class AudioTrackDetails(val mime: String? = null, val bitrate: Int? = null, val estimated: Boolean = false)

/** Local, short-lived metadata probe. No network URLs, vault files, or untrusted cloud providers. */
internal object LocalAudioMetadata {
    fun needsProbe(format: Format): Boolean = format.bitrate <= 0 ||
        (format.sampleMimeType.isNullOrBlank() || format.sampleMimeType == "audio/unknown") &&
        format.codecs.isNullOrBlank()

    fun peek(context: Context, entry: StreamEntry, tracks: List<Format>): List<AudioTrackDetails?> {
        val empty = List<AudioTrackDetails?>(tracks.size) { null }
        val uri = Uri.parse(entry.url)
        if (entry.referencesVault(context) || !availableLocally(uri) || tracks.none(::needsProbe)) return empty
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            val candidates = (0 until extractor.trackCount.coerceAtMost(64)).mapNotNull { index ->
                val format = extractor.getTrackFormat(index)
                val mime = format.text(MediaFormat.KEY_MIME)?.takeIf { it.startsWith("audio/") }
                mime?.let { index to format }
            }
            tracks.map { track ->
                if (!needsProbe(track)) return@map null
                val match = candidates.singleOrNull { (_, format) -> compatible(track, format) } ?: return@map null
                val (index, format) = match
                // A single platform match isn't enough if more than one player track could own it.
                if (tracks.count { compatible(it, format) } > 1) return@map null
                val known = format.number(MediaFormat.KEY_BIT_RATE)?.takeIf { it > 0 }
                val measured = if (known == null && track.bitrate <= 0 && Build.VERSION.SDK_INT >= 28) {
                    runCatching { measure(extractor, index) }.getOrNull()
                } else null
                AudioTrackDetails(format.text(MediaFormat.KEY_MIME), known ?: measured, measured != null)
            }
        } catch (_: Exception) {
            empty
        } finally {
            extractor.release()
        }
    }

    private fun availableLocally(uri: Uri) = uri.scheme == "file" || uri.scheme == "content" && uri.authority in setOf(
        "media", "com.android.providers.media.documents", "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
    )

    private fun compatible(player: Format, local: MediaFormat): Boolean {
        val mime = local.text(MediaFormat.KEY_MIME)
        val suppliedMime = player.sampleMimeType?.takeIf { it.isNotBlank() }
        if (suppliedMime != null && suppliedMime != "audio/unknown" &&
            !(suppliedMime == "audio/eac3-joc" && mime == "audio/eac3") && suppliedMime != mime
        ) return false
        val channels = local.number(MediaFormat.KEY_CHANNEL_COUNT)
        val sampleRate = local.number(MediaFormat.KEY_SAMPLE_RATE)
        if (channels != null && player.channelCount > 0 && channels != player.channelCount) return false
        if (sampleRate != null && player.sampleRate > 0 && sampleRate != player.sampleRate) return false
        val pLang = language(player.language)
        val lLang = language(local.text(MediaFormat.KEY_LANGUAGE))
        if (pLang != null && lLang != null && pLang != lLang) return false
        // Require at least one identifying fact if the codec isn't advertised.
        return suppliedMime != null && suppliedMime != "audio/unknown" ||
            pLang != null && pLang == lLang || channels != null && channels == player.channelCount &&
            sampleRate != null && sampleRate == player.sampleRate
    }

    @androidx.annotation.RequiresApi(28)
    private fun measure(extractor: MediaExtractor, index: Int): Int? {
        extractor.selectTrack(index)
        return try {
            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val average = AudioSampleBitrate()
            repeat(160) {
                if (extractor.sampleTrackIndex != index) return average.bitsPerSecond()
                if (!average.observe(extractor.sampleTime, extractor.sampleSize)) return average.bitsPerSecond()
                if (!extractor.advance()) return average.bitsPerSecond()
            }
            average.bitsPerSecond()
        } finally {
            extractor.unselectTrack(index)
        }
    }

    private fun language(tag: String?): String? {
        if (tag.isNullOrBlank() || tag.equals("und", true)) return null
        val locale = Locale.forLanguageTag(tag.replace('_', '-'))
        return runCatching { locale.getISO3Language() }.getOrDefault(locale.language).takeIf { it.isNotBlank() }
    }

    private fun MediaFormat.text(key: String): String? = runCatching { getString(key) }.getOrNull()
    private fun MediaFormat.number(key: String): Int? = runCatching { getInteger(key) }.getOrNull()
}
