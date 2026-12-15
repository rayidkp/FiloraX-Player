package com.example.streamplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioSampleBitrateTest {
    @Test fun correctlyMeasuresAConstant640KbpsSampleSpan() {
        val estimate = AudioSampleBitrate()
        // 2560 compressed bytes every 32 ms = 640000 bits/s.
        for (frame in 0..46) estimate.observe(19_000L + frame * 32_000L, 2560)
        assertEquals(640_000, estimate.bitsPerSecond())
    }

    @Test fun doesNotReportShortOrNonmonotonicData() {
        val estimate = AudioSampleBitrate()
        for (frame in 0..6) estimate.observe(frame * 32_000L, 2560)
        assertNull(estimate.bitsPerSecond())
        for (frame in 7..30) estimate.observe(frame * 32_000L, 2560)
        estimate.observe(0, 2560)
        assertNull(estimate.bitsPerSecond())
    }
}
