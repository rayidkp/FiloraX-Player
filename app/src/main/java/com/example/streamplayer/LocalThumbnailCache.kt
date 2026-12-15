package com.example.streamplayer

import android.graphics.Bitmap
import android.util.LruCache

/** Visible local-library thumbnails only. This cache doesn't touch SAF files or the locked folder. */
internal object LocalThumbnailCache {
    private val bitmaps = LruCache<String, Bitmap>(32)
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
