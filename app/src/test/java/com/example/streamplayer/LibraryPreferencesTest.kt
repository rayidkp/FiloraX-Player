package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPreferencesTest {
    @Test fun mediaLibraryControlsSurviveBackup() {
        val settings = AppSettings(localNewMediaDays = 8, localThumbnailMode = "hybrid",
            localThumbnailPositionPercent = 81, localWatchHistory = false, networkWatchHistory = false)
        val snapshot = StreamJson.backup(LibraryState(settings = settings))
        assertEquals(settings, StreamJson.restoreBackup(snapshot, LibraryState()).settings)
        assertFalse(snapshot.has("history"))
    }

    @Test fun legacyBackupPreservesPreviousBehavior() {
        val settings = StreamJson.restoreBackup(
            JSONObject("""{"version":1,"settings":{},"playlists":[]}"""), LibraryState(),
        ).settings
        assertEquals(0, settings.localNewMediaDays)
        assertEquals("position", settings.localThumbnailMode)
        assertTrue(settings.localWatchHistory)
        assertTrue(settings.networkWatchHistory)
    }

    @Test fun unsupportedLibraryValuesUseSafeBounds() {
        val settings = StreamJson.restoreBackup(
            JSONObject("""{"version":1,"settings":{"localNewMediaDays":90,"localThumbnailMode":"other"},"playlists":[]}"""),
            LibraryState(),
        ).settings
        assertEquals(30, settings.localNewMediaDays)
        assertEquals("position", settings.localThumbnailMode)
    }
}
