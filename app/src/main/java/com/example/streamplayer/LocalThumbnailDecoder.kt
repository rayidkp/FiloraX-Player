package com.example.streamplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.floor

internal object LocalThumbnailDecoder {
    private val workers = Semaphore(2)

    suspend fun load(context: Context, uri: Uri, durationMs: Long, mode: String, positionPercent: Int,
                     target: ThumbnailSize): Bitmap? = workers.withPermit {
        withContext(Dispatchers.IO) { loadFrame(context, uri, durationMs, mode, positionPercent, target) }
    }

    private fun loadFrame(context: Context, uri: Uri, durationMs: Long, mode: String, positionPercent: Int,
                          target: ThumbnailSize): Bitmap? {
        if (uri.scheme != "content" && uri.scheme != "file") return null
        if (PrivateVault.isVaultUri(context, uri)) return null
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val source = if (width != null && height != null && width > 0 && height > 0)
                    ThumbnailSize(width, height).rotated(rotation) else null
                val bounds = ThumbnailSizing.decode(source, target)
                val duration = durationMs.takeIf { it > 0L }
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?: 0L
                val at = (duration.coerceAtLeast(0L) * (positionPercent.coerceIn(0, 100) / 100.0))
                    .toLong().coerceAtMost((duration - 1).coerceAtLeast(0)) * 1_000
                when (mode) {
                    "first" -> frame(retriever, 0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, bounds, target)
                    "hybrid" -> {
                        val first = frame(retriever, 0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, bounds, target)
                        if (at > 0L && (first == null || isNearlySolid(first))) {
                            frame(retriever, at, MediaMetadataRetriever.OPTION_CLOSEST, bounds, target)?.let { fallback ->
                                first?.recycle()
                                fallback
                            } ?: first
                        } else first
                    }
                    else -> frame(retriever, at, MediaMetadataRetriever.OPTION_CLOSEST, bounds, target)
                }
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

    private fun frame(retriever: MediaMetadataRetriever, at: Long, option: Int, bounds: ThumbnailSize,
                      target: ThumbnailSize): Bitmap? {
        val raw = if (Build.VERSION.SDK_INT >= 27) {
            retriever.getScaledFrameAtTime(at, option, bounds.width, bounds.height)
        } else {
            retriever.getFrameAtTime(at, option)
        } ?: return null
        val scale = maxOf(target.width.toFloat() / raw.width, target.height.toFloat() / raw.height)
        val width = floor(target.width / maxOf(scale, 1f)).toInt().coerceAtLeast(1)
        val height = floor(target.height / maxOf(scale, 1f)).toInt().coerceAtLeast(1)
        if (raw.width == width && raw.height == height) return raw
        try {
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { cropped ->
                val fill = maxOf(width.toFloat() / raw.width, height.toFloat() / raw.height)
                val matrix = Matrix().apply {
                    setScale(fill, fill)
                    postTranslate((width - raw.width * fill) / 2, (height - raw.height * fill) / 2)
                }
                Canvas(cropped).drawBitmap(raw, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
            }
        } finally {
            raw.recycle()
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
