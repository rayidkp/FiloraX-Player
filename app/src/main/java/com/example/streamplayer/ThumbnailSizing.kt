package com.example.streamplayer

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

internal data class ThumbnailSize(val width: Int, val height: Int) {
    fun rotated(rotation: Int) = if (rotation == 90 || rotation == 270) ThumbnailSize(height, width) else this

    fun bounded(maxEdge: Int, maxPixels: Int): ThumbnailSize {
        val scale = minOf(1.0, maxEdge.toDouble() / maxOf(width, height),
            sqrt(maxPixels.toDouble() / width / height))
        return ThumbnailSize(floor(width * scale).toInt().coerceAtLeast(1),
            floor(height * scale).toInt().coerceAtLeast(1))
    }
}

internal object ThumbnailSizing {
    /** Every view supplies actual pixels, not dp. The limit is only for unusually large displays. */
    fun target(width: Int, height: Int): ThumbnailSize =
        ThumbnailSize(width.coerceAtLeast(1), height.coerceAtLeast(1)).bounded(768, 393_216)

    /** Decode the whole video frame at the smallest size covering a centered crop. */
    fun decode(source: ThumbnailSize?, target: ThumbnailSize): ThumbnailSize {
        if (source == null) {
            val edge = maxOf(target.width, target.height) * 2
            return ThumbnailSize(edge, edge).bounded(1280, 655_360)
        }
        val scale = minOf(1.0, maxOf(target.width.toDouble() / source.width, target.height.toDouble() / source.height))
        return ThumbnailSize(ceil(source.width * scale).toInt(), ceil(source.height * scale).toInt())
            .bounded(1280, 655_360)
    }
}
