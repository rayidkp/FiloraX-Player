package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerInteractionSettingsTest {
    @Test fun backupPreservesInteractionChoicesAndTimeoutOff() {
        val prefs = PlayerInteractionSettings(
            volumeSwipe = false, brightnessSwipe = false, horizontalSeek = false,
            pinchZoom = false, pan = true, doubleTap = "play", holdSpeed = true, holdRate = 3f,
            seekSeconds = 17, seekSensitivity = .2f, volumeSensitivity = .7f, brightnessSensitivity = .9f,
            alignment = "right", hideButtonBackgrounds = true, remainingTime = true,
            defaultAspect = 2, defaultRepeat = 1, tunneledPlayback = true,
        )
        val settings = AppSettings(playerInteraction = prefs, controllerTimeoutSeconds = 0)
        assertEquals(settings, StreamJson.restoreBackup(StreamJson.backup(LibraryState(settings)), LibraryState()).settings)
    }

    @Test fun malformedAndLegacyInteractionSettingsAreSanitized() {
        val bad = PlayerInteractionSettings.fromJson(JSONObject(
            """{"seekSeconds":120,"brightnessSensitivity":8,"doubleTap":"invalid","alignment":"invalid"}""",
        ))
        assertEquals(60, bad.seekSeconds)
        assertEquals(1f, bad.brightnessSensitivity, 0f)
        assertEquals("both", bad.doubleTap)
        assertEquals("left", bad.alignment)
        assertEquals(PlayerInteractionSettings(), PlayerInteractionSettings.fromJson(null))
        assertTrue(AppSettings().materialYouControls)
    }
}
