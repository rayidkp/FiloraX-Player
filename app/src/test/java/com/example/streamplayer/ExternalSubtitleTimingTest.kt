package com.example.streamplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalSubtitleTimingTest {
    @Test fun shiftsSubRipTimesWithoutChangingDialogue() {
        val original = "1\n00:00:01,100 --> 00:00:02,200\nHello, 01:30.000"
        val expected = "1\n00:00:01,600 --> 00:00:02,700\nHello, 01:30.000"
        assertEquals(expected, ExternalSubtitles.shiftTimings(original, "srt", 500))
    }

    @Test fun shiftsWebVttAndPreservesCueSettings() {
        val original = "WEBVTT\n\n00:00.050 --> 00:01.100 align:center\nTest"
        val expected = "WEBVTT\n\n00:00:00.000 --> 00:00:00.900 align:center\nTest"
        assertEquals(expected, ExternalSubtitles.shiftTimings(original, "vtt", -200))
    }
}
