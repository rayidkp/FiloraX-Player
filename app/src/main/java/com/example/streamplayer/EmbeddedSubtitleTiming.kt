package com.example.streamplayer

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.TrackOutput
import java.util.Locale

/** Session-only offsets for local progressive files. No files or track names are persisted. */
internal object EmbeddedSubtitleTiming {
    private const val PREFIX = "filorax-caption-offset:"
    private val offsets = linkedMapOf<String, Int>()

    @Synchronized fun current(id: String): Int = offsets[id] ?: 0

    @Synchronized fun remember(id: String, millis: Int) {
        offsets.remove(id)
        if (millis != 0) offsets[id] = millis
        if (offsets.size > 100) offsets.remove(offsets.keys.first())
    }

    fun key(millis: Int): String? = millis.takeIf { it != 0 }?.let { "$PREFIX$it" }

    fun offset(key: String?): Int =
        key?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toIntOrNull()
            ?.coerceIn(-SubtitleDelayValue.LIMIT_MS, SubtitleDelayValue.LIMIT_MS) ?: 0

    fun supported(context: Context, entry: StreamEntry): Boolean {
        val uri = Uri.parse(entry.url)
        if (uri.scheme !in setOf("content", "file") || entry.license.isNotBlank() ||
            entry.subtitleUri.isNotBlank() || entry.referencesVault(context)
        ) return false
        val path = uri.path.orEmpty().lowercase(Locale.ROOT)
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") || path.contains(".ism")) return false
        if (uri.scheme == "content") {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            if (mime in setOf("application/vnd.apple.mpegurl", "application/x-mpegurl",
                    "audio/mpegurl", "audio/x-mpegurl", "application/dash+xml",
                    "application/vnd.ms-sstr+xml")) return false
        }
        return true
    }
}

/** Retimes only text track samples after the container-specific extractor has produced them. */
@OptIn(UnstableApi::class)
internal class TimedSubtitleExtractors(
    private val offsetUs: Long,
    private val original: ExtractorsFactory = DefaultExtractorsFactory(),
) : ExtractorsFactory by original {
    override fun createExtractors(): Array<Extractor> = wrap(original.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(original.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
        extractors.map { TimingExtractor(it, offsetUs) }.toTypedArray()
}

@OptIn(UnstableApi::class)
private class TimingExtractor(private val original: Extractor, private val offsetUs: Long) : Extractor by original {
    override fun init(output: ExtractorOutput) {
        original.init(object : ExtractorOutput by output {
            override fun track(id: Int, type: Int): TrackOutput {
                val track = output.track(id, type)
                return if (type == C.TRACK_TYPE_TEXT) OffsetTextSamples(track, offsetUs) else track
            }
        })
    }
}

@OptIn(UnstableApi::class)
internal class OffsetTextSamples(private val output: TrackOutput, private val offsetUs: Long) : TrackOutput by output {
    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        output.sampleMetadata(if (timeUs == C.TIME_UNSET) timeUs else timeUs + offsetUs, flags, size, offset, cryptoData)
    }
}
