package com.example.streamplayer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryPreferencesTest {
    @Test fun keptLibraryPreferencesRoundTripThroughBackup() {
        val settings = AppSettings(localGenerateThumbnails = false, localWatchHistory = false,
            networkWatchHistory = false, localExcludedFolders = setOf("primary:movies/audit"),
            localLayout = "grid", localView = "tree", localFields = setOf("thumbnail", "playedProgress"))
        val original = LibraryState(settings = settings)
        assertEquals(settings, StreamJson.restoreBackup(StreamJson.backup(original), LibraryState()).settings)
    }

    @Test fun oldBackupNormalizesFilesIgnoresRetiredFieldsAndDoesNotRemoveExistingHistory() {
        val existing = LibraryState(history = listOf(HistoryEntry(StreamEntry(url = "content://fixture/video"), 11, 12)))
        val input = JSONObject("""{"version":1,"settings":{"localView":"files","localNewMediaDays":90,
            "localThumbnailMode":"other","localThumbnailPositionPercent":89,"localGenerateThumbnails":false,
            "localExcludedFolders":["Movies/Clips"]},"playlists":[]}""")
        val restored = StreamJson.restoreBackup(input, existing)
        assertEquals("folders", restored.settings.localView)
        assertEquals(setOf("Movies/Clips"), restored.settings.localExcludedFolders)
        assertFalse(restored.settings.localGenerateThumbnails)
        assertEquals(existing.history, restored.history)
        val settings = StreamJson.backup(restored).getJSONObject("settings")
        for (key in listOf("localNewMediaDays", "localThumbnailMode", "localThumbnailPositionPercent")) {
            assertFalse(settings.has(key))
        }
    }

    @Test fun folderExclusionsRespectVolumeAndSegmentBoundaries() {
        val blocked = checkNotNull(LibraryFolderKey.parse("PRIMARY:Movies/Private"))
        assertTrue(blocked.contains(checkNotNull(LibraryFolderKey.relative("external_primary", "Movies/PRIVATE/Clips"))))
        assertFalse(blocked.contains(checkNotNull(LibraryFolderKey.relative("AA11-BB22", "Movies/Private"))))
        assertFalse(blocked.contains(checkNotNull(LibraryFolderKey.relative("primary", "Movies/Private backup"))))
        assertFalse(blocked.contains(checkNotNull(LibraryFolderKey.relative("primary", "Backup/Movies/Private"))))
        val legacy = checkNotNull(LibraryFolderKey.parse("Movies/Private"))
        assertTrue(legacy.contains(checkNotNull(LibraryFolderKey.externalDocumentFile("AA11-BB22:Movies/Private/video.mp4"))))
        assertTrue(blocked.contains(checkNotNull(LibraryFolderKey.absoluteFile("/storage/emulated/0/Movies/Private/video.mp4"))))
        assertNull(LibraryFolderKey.externalDocumentFile("primary:root.mp4"))
    }
}
