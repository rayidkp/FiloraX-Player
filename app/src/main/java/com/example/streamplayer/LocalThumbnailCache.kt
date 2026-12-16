package com.example.streamplayer

import android.graphics.Bitmap
import android.util.LruCache

/** Visible local-library thumbnails only. This cache doesn't touch SAF files or the locked folder. */
internal object LocalThumbnailCache {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private val bitmaps = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private var revision = 0L

    @Synchronized
    fun generation(): Long = revision

    @Synchronized
    fun get(key: String, generation: Long): Bitmap? =
        if (generation == revision) bitmaps.get(key) else null

    @Synchronized
    fun put(key: String, bitmap: Bitmap, generation: Long): Boolean {
        if (generation != revision) return false
        bitmaps.put(key, bitmap)
        return true
    }

    @Synchronized
    fun clear() {
        revision++
        bitmaps.evictAll()
    }
}
