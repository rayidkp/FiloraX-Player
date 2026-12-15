package com.example.streamplayer

/** The last frame is excluded because its end timestamp isn't known. */
internal class AudioSampleBitrate {
    private var first = -1L
    private var last = -1L
    private var lastSize = 0L
    private var bytes = 0L
    private var completedSamples = 0
    private var valid = true

    fun observe(timeUs: Long, size: Long): Boolean {
        if (timeUs < 0 || size !in 1..250_000 || last >= timeUs) {
            valid = false
            return false
        }
        if (first < 0) first = timeUs else {
            bytes += lastSize
            completedSamples++
        }
        last = timeUs
        lastSize = size
        return timeUs - first < 1_500_000L && bytes < 2_000_000
    }

    fun bitsPerSecond(): Int? {
        val span = last - first
        if (!valid || span < 400_000L || completedSamples < 6) return null
        return ((bytes * 8_000_000L + span / 2) / span).takeIf { it in 1..50_000_000L }?.toInt()
    }
}
