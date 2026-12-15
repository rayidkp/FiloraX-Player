package com.example.streamplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build

internal object LocalThumbnailDecoder {
    private const val WIDTH = 144
    private const val HEIGHT = 104

    fun load(context: Context, uri: Uri, durationMs: Long, mode: String, positionPercent: Int): Bitmap? {
        if (uri.scheme != "content" && uri.scheme != "file") return null
        if (PrivateVault.isVaultUri(context, uri)) return null
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val duration = durationMs.takeIf { it > 0L }
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?: 0L
                val at = (duration.coerceAtLeast(0L) * (positionPercent.coerceIn(0, 100) / 100.0))
                    .toLong().coerceAtMost((duration - 1).coerceAtLeast(0)) * 1_000
                when (mode) {
                    "first" -> frame(retriever, 0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    "hybrid" -> {
                        val first = frame(retriever, 0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (at > 0L && (first == null || isNearlySolid(first))) {
                            frame(retriever, at, MediaMetadataRetriever.OPTION_CLOSEST)?.let { fallback ->
                                first?.recycle()
                                fallback
                            } ?: first
                        } else first
                    }
                    else -> frame(retriever, at, MediaMetadataRetriever.OPTION_CLOSEST)
                }
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

    private fun frame(retriever: MediaMetadataRetriever, at: Long, option: Int): Bitmap? =
        if (Build.VERSION.SDK_INT >= 27) {
            retriever.getScaledFrameAtTime(at, option, WIDTH, HEIGHT)
        } else {
            retriever.getFrameAtTime(at, option)?.let { raw ->
                Bitmap.createScaledBitmap(raw, WIDTH, HEIGHT, true).also { if (it !== raw) raw.recycle() }
            }
        }

    // Use a sparse interior grid, so letterbox bars don't dominate typical widescreen videos.
    internal fun isNearlySolid(bitmap: Bitmap): Boolean {
        val swatches = IntArray(49) { index ->
            val x = (bitmap.width - 1) * (index % 7 + 1) / 8
            val y = (bitmap.height - 1) * (index / 7 + 1) / 8
            bitmap.getPixel(x, y)
        }
        val red = swatches.map(Color::red).sorted()[24]
        val green = swatches.map(Color::green).sorted()[24]
        val blue = swatches.map(Color::blue).sorted()[24]
        val vivid = swatches.count {
            maxOf(kotlin.math.abs(Color.red(it) - red), kotlin.math.abs(Color.green(it) - green),
                kotlin.math.abs(Color.blue(it) - blue)) > 18
        }
        return vivid <= 3
    }
}
