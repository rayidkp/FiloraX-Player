package com.example.streamplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StreamJsonTest {
    private val episode = StreamEntry(
        id = "episode-1", url = "https://example.com/movie.mpd", title = "Test stream",
        referer = "https://example.com/", origin = "https://example.com",
        userAgent = "Custom", customUserAgent = "StreamPlayer-test",
        subtitleUri = "content://test/subtitle.vtt"
    )
    private val playlist = StreamPlaylist(id = "playlist-1", name = "Watch later", items = listOf(episode))
    @Test fun systemThemeIsDefaultButSavedExplicitAppearanceIsPreserved() {
        assertEquals("system", AppSettings().theme)
        fun restore(theme: String?): String {
            val settings = org.json.JSONObject()
            if (theme != null) settings.put("theme", theme)
            val backup = org.json.JSONObject().put("version", 1)
                .put("settings", settings).put("playlists", org.json.JSONArray())
            return StreamJson.restoreBackup(backup, LibraryState()).settings.theme
        }
        assertEquals("system", restore(null))
        assertEquals("system", restore("outdated"))
        assertEquals("dark", restore("dark"))
        assertEquals("light", restore("light"))
    }

    @Test fun fullStatePreservesPlaybackAndLibrary() {
        val state = LibraryState(settings = AppSettings(theme = "light"),
            playlists = listOf(playlist), history = listOf(HistoryEntry(episode, 123L, 17_000L)),
            local = listOf(StreamEntry(id = "picked", url = "content://test/video.mp4")), home = episode)
        assertEquals(state, StreamJson.decode(StreamJson.encode(state)))
    }
    @Test fun backupReplacesSettingsAndPlaylistsWithoutIncludingHistoryOrDraft() {
        val history = HistoryEntry(episode, 100L, 2_000L)
        val current = LibraryState(history = listOf(history), home = episode)
        val backup = StreamJson.backup(LibraryState(settings = AppSettings(theme = "system"), playlists = listOf(playlist)))
        assertFalse(backup.has("history"))
        assertFalse(backup.has("home"))
        val imported = StreamJson.restoreBackup(backup, current)
        assertEquals("system", imported.settings.theme)
        assertEquals(listOf(playlist), imported.playlists)
        assertEquals(current.history, imported.history)
        assertEquals(current.home, imported.home)
    }
    @Test fun controllerAndPaletteSettingsSurviveBackupAndRestore() {
        val settings = AppSettings(palette = "ocean", hiddenPlayerShortcuts = setOf("background", "rotate"))
        val restored = StreamJson.restoreBackup(StreamJson.backup(LibraryState(settings)), LibraryState())
        assertEquals(settings, restored.settings)
        val noneHidden = settings.copy(hiddenPlayerShortcuts = emptySet())
        assertEquals(noneHidden, StreamJson.decode(StreamJson.encode(LibraryState(noneHidden))).settings)
    }
    @Test fun oldBackupsGetCompactControllerAndClassicPalette() {
        val old = org.json.JSONObject("""{"version":1,"settings":{"theme":"light"},"playlists":[]}""")
        val settings = StreamJson.restoreBackup(old, LibraryState()).settings
        assertEquals("light", settings.theme)
        assertEquals("classic", settings.palette)
        assertEquals(defaultHiddenPlayerShortcuts, settings.hiddenPlayerShortcuts)
    }

    @Test fun playerLayoutMigrationKeepsExplicitChoicesButNotOldDefaults() {
        fun restore(hidden: Set<String>): Set<String> {
            val settings = org.json.JSONObject().put("hiddenPlayerShortcuts", org.json.JSONArray(hidden.toList()))
            val backup = org.json.JSONObject().put("version", 1).put("settings", settings)
                .put("playlists", org.json.JSONArray())
            return StreamJson.restoreBackup(backup, LibraryState()).settings.hiddenPlayerShortcuts
        }
        assertEquals(defaultHiddenPlayerShortcuts, restore(legacyDefaultHiddenShortcuts))
        assertEquals(setOf("mute", "audio", "queue", "speed"), restore(setOf("mute", "audio", "queue", "speed", "invalid")))
    }

    @Test fun playerAndLibraryPreferencesRoundTrip() {
        val settings = AppSettings(
            resumeMode = "always", defaultPlaybackSpeed = 1.25f, autoPip = true,
            rememberTracks = true, playerOrientation = "landscape",
            volumeBoostEnabled = true, localView = "tree", localLayout = "grid", localSort = "duration",
            localDescending = true, localFields = setOf("path", "playedProgress"),
            localExcludedFolders = setOf("primary:Movies/Hidden"), localGenerateThumbnails = false,
            localLastPlayed = false)
        assertEquals(settings, StreamJson.decode(StreamJson.encode(LibraryState(settings))).settings)
    }
}
