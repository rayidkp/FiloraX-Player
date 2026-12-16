package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlayerInteractionSettingsTest {
    @Test fun classicIsDefaultButExplicitControllerChoicesSurvive() {
        assertFalse(AppSettings().playerInteraction.material3Controls)
        assertFalse(PlayerInteractionSettings.fromJson(null).material3Controls)
        assertFalse(PlayerInteractionSettings.fromJson(JSONObject()).material3Controls)
        for (enabled in listOf(true, false)) {
            val preferences = PlayerInteractionSettings(material3Controls = enabled, seekSeconds = 15)
            assertEquals(preferences, PlayerInteractionSettings.fromJson(preferences.toJson()))
        }
    }

    @Test fun backupPreservesRequiredPlayerAndGestureChoices() {
        val prefs = PlayerInteractionSettings(
            volumeSwipe = false, brightnessSwipe = false, horizontalSeek = false,
            pinchZoom = false, doubleTap = "play", seekBarPreview = false, seekSeconds = 17, material3Controls = false,
        )
        val settings = AppSettings(
            playerInteraction = prefs, autoplayNext = false, defaultPlaybackSpeed = 1.5f,
            playerOrientation = "landscape", autoPip = true, backgroundPlay = true, rememberTracks = true,
            hiddenPlayerShortcuts = setOf("audio", "rotate"), resumeMode = "always",
        )
        assertEquals(settings, StreamJson.restoreBackup(StreamJson.backup(LibraryState(settings)), LibraryState()).settings)
    }

    @Test fun legacyBackupResolvesResumeAliasAndDropsRetiredControllerTuning() {
        val original = JSONObject("""
            {"version":1,"settings":{
            "resumePlayback":false,"decoder":"hardware","materialYouControls":false,"highContrastDark":true,
            "controllerTimeoutSeconds":0,"rememberBrightness":true,"autoplayNext":false,
            "playerInteraction":{"pan":true,"seekSeconds":120,"holdRate":3,"tunneledPlayback":true,
            "seekBarPreview":false,"brightnessSwipe":false,"doubleTap":"invalid","alignment":"right"}},
            "playlists":[]}
        """.trimIndent())
        val read = StreamJson.restoreBackup(original, LibraryState()).settings
        assertEquals("never", read.resumeMode)
        assertFalse(read.autoplayNext)
        assertFalse(read.playerInteraction.material3Controls)
        assertEquals(60, read.playerInteraction.seekSeconds)
        assertEquals("both", read.playerInteraction.doubleTap)
        assertFalse(read.playerInteraction.seekBarPreview)
        assertFalse(read.playerInteraction.brightnessSwipe)
        val saved = StreamJson.backup(LibraryState(read)).getJSONObject("settings")
        listOf("resumePlayback", "decoder", "materialYouControls", "highContrastDark", "controllerTimeoutSeconds", "rememberBrightness")
            .forEach { assertFalse(it, saved.has(it)) }
        val interaction = saved.getJSONObject("playerInteraction")
        listOf("pan", "holdRate", "tunneledPlayback", "alignment").forEach { assertFalse(it, interaction.has(it)) }
        original.getJSONObject("settings").put("resumeMode", "always")
        assertEquals("always", StreamJson.restoreBackup(original, LibraryState()).settings.resumeMode)
    }
}
