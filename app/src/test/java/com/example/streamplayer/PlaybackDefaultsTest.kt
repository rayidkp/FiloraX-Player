package com.example.streamplayer

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackDefaultsTest {
    @Test fun freshSettingsResumeAutomaticallyAndPreferEnglish() {
        val fresh = AppSettings()
        assertEquals("always", fresh.resumeMode)
        assertEquals("en", fresh.subtitleLanguage)
        assertEquals("", fresh.audioLanguage)
        val restored = importSettings(JSONObject())
        assertEquals("always", restored.resumeMode)
        assertEquals("en", restored.subtitleLanguage)
    }

    @Test fun explicitAndLegacyResumeAndLanguagesSurviveImport() {
        val existing = importSettings(JSONObject().put("resumeMode", "ask")
            .put("subtitleLanguage", "ml").put("audioLanguage", "hi"))
        assertEquals("ask", existing.resumeMode)
        assertEquals("ml", existing.subtitleLanguage)
        assertEquals("hi", existing.audioLanguage)
        assertEquals("never", importSettings(JSONObject().put("resumePlayback", false)).resumeMode)
        assertEquals("ask", importSettings(JSONObject().put("resumePlayback", true)).resumeMode)
    }

    private fun importSettings(settings: JSONObject): AppSettings =
        StreamJson.restoreBackup(JSONObject().put("version", 1).put("settings", settings)
            .put("playlists", JSONArray()), LibraryState()).settings
}
