package com.example.streamplayer

import android.net.Uri
import java.io.Serializable
import java.util.UUID

data class StreamEntry(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String = "",
    val cookie: String = "",
    val referer: String = "",
    val origin: String = "",
    val license: String = "",
    val userAgent: String = "Default",
    val customUserAgent: String = "",
    val drmScheme: String = "widevine",
    val subtitleUri: String = "",
) : Serializable {
    fun displayTitle(): String = title.ifBlank {
        runCatching { Uri.parse(url).lastPathSegment }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
    }
}

data class StreamPlaylist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val items: List<StreamEntry> = emptyList(),
)
data class HistoryEntry(val entry: StreamEntry, val playedAt: Long, val positionMs: Long)
internal val defaultHiddenPlayerShortcuts = setOf("mute")
internal val configurablePlayerShortcutIds = setOf(
    "queue", "speed", "audio", "subtitles", "rotate", "lock", "aspect", "pip", "background", "repeat", "shuffle", "mute",
)
internal val localFieldKeys = setOf("duration", "folderDuration", "extension", "path", "playedProgress", "resolution", "size", "thumbnail")
internal val defaultLocalFields = setOf("duration", "folderDuration", "thumbnail")
internal val legacyDefaultHiddenShortcuts = setOf(
    "queue", "speed", "aspect", "repeat", "pip", "mute", "rotate", "audio_effects", "shuffle",
)
internal val playerPaletteLabels = linkedMapOf(
    "classic" to "Classic", "dynamic" to "Wallpaper", "ocean" to "Ocean",
    "forest" to "Forest", "lavender" to "Lavender",
)

data class AppSettings(
    val theme: String = "dark",
    val defaultUserAgent: String = "Default",
    val customUserAgent: String = "",
    val bufferMs: Int = 30_000,
    val timeoutMs: Int = 15_000,
    val decoder: String = "auto",
    val autoplayNext: Boolean = true,
    val resumePlayback: Boolean = true,
    val backgroundPlay: Boolean = false,
    val subtitleLanguage: String = "",
    val subtitlePreferences: SubtitlePreferences = SubtitlePreferences(),
    val audioLanguage: String = "",
    val localSort: String = "name",
    val palette: String = "classic",
    val highContrastDark: Boolean = false,
    val hiddenPlayerShortcuts: Set<String> = defaultHiddenPlayerShortcuts,
    val materialYouControls: Boolean = true,
    val controllerTimeoutSeconds: Int = 4,
    val playerInteraction: PlayerInteractionSettings = PlayerInteractionSettings(),
    val resumeMode: String = if (resumePlayback) "ask" else "never",
    val defaultPlaybackSpeed: Float = 1f,
    val autoPip: Boolean = false,
    val rememberBrightness: Boolean = false,
    val rememberTracks: Boolean = false,
    val playerOrientation: String = "video",
    val requireAudioFocus: Boolean = true,
    val pauseOnDisconnect: Boolean = true,
    val systemVolumePanelOnHeadset: Boolean = false,
    val volumeBoostEnabled: Boolean = false,
    val localView: String = "folders",
    val localLayout: String = "list",
    val localDescending: Boolean = false,
    val localFields: Set<String> = defaultLocalFields,
    val localExcludedFolders: Set<String> = emptySet(),
    val localGenerateThumbnails: Boolean = true,
    val localLastPlayed: Boolean = true,
    val localNewMediaDays: Int = 0,
    val localWatchHistory: Boolean = true,
    val networkWatchHistory: Boolean = true,
    val localThumbnailMode: String = "position",
    val localThumbnailPositionPercent: Int = 25,
)
data class LibraryState(
    val settings: AppSettings = AppSettings(),
    val playlists: List<StreamPlaylist> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val home: StreamEntry? = null,
    val local: List<StreamEntry> = emptyList(),
)
