package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class SubtitlePreferencesTest {
    @Test fun automaticEncodingReadsUnicodeBomAndLegacyWesternFiles() {
        val unicode = "1\n00:00:01,000 --> 00:00:03,000\nമലയാളം"
        val utf16 = byteArrayOf(0xff.toByte(), 0xfe.toByte()) + unicode.toByteArray(Charsets.UTF_16LE)
        assertEquals(unicode, SubtitleTextDecoder.decode(utf16, ""))
        val utf8 = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + unicode.toByteArray()
        assertEquals(unicode, SubtitleTextDecoder.decode(utf8, ""))
        val legacy = "WEBVTT\n\n00:00.000 --> 00:01.000\nCafé — voilà"
        assertEquals(legacy, SubtitleTextDecoder.decode(legacy.toByteArray(Charset.forName("windows-1252")), ""))
    }

    @Test fun explicitCharsetReadsSrtWithoutUnicodeBom() {
        val srt = "1\n00:00:01,000 --> 00:00:03,000\nПривет"
        assertEquals(srt, SubtitleTextDecoder.decode(srt.toByteArray(Charset.forName("windows-1251")), "windows-1251"))
    }

    @Test fun preferenceBackupRoundTripsAndInvalidValuesAreBounded() {
        val preferences = SubtitlePreferences("UTF-16BE", true, "serif", false, 48, true, false, 22)
        val state = LibraryState(AppSettings(audioLanguage = "ml", subtitleLanguage = "en", subtitlePreferences = preferences))
        val restored = StreamJson.restoreBackup(StreamJson.backup(state), LibraryState())
        assertEquals(state.settings, restored.settings)

        val old = JSONObject("""{"version":1,"settings":{},"playlists":[]}""")
        assertEquals(SubtitlePreferences(), StreamJson.restoreBackup(old, LibraryState()).settings.subtitlePreferences)
        val invalid = JSONObject("""{"version":1,"settings":{"subtitlePreferences":{"encoding":"unknown","font":"junk","sizeSp":1000,"verticalPercent":500}},"playlists":[]}""")
        val safe = StreamJson.restoreBackup(invalid, LibraryState()).settings.subtitlePreferences
        assertEquals("", safe.encoding)
        assertEquals("default", safe.font)
        assertEquals(60, safe.sizeSp)
        assertEquals(65, safe.verticalPercent)
    }
}
