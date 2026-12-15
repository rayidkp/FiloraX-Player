package com.example.streamplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleDelayValueTest {
    @Test fun acceptsSignedAndLocalizedSecondsToMillisecondPrecision() {
        assertEquals(1275, SubtitleDelayValue.parse("+1.275"))
        assertEquals(-350, SubtitleDelayValue.parse("−0,35"))
        assertEquals(-500, SubtitleDelayValue.parse(" -.5 "))
        assertEquals(60_000, SubtitleDelayValue.parse("60"))
        assertEquals("-1.275", SubtitleDelayValue.format(-1275))
    }

    @Test fun rejectsMalformedAndOutOfRangeValues() {
        for (text in listOf("", "NaN", "Inf", "1e3", "60.01", "-60.1", "--1", "2.5s", "a")) {
            assertNull(text, SubtitleDelayValue.parse(text))
        }
    }
}
