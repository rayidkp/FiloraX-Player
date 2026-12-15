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
internal val defaultHiddenPlayerShortcuts = emptySet<String>()
internal val configurablePlayerShortcutIds = setOf("audio", "subtitles", "rotate", "lock", "pip", "background", "mute")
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
    val audioLanguage: String = "",
    val localSort: String = "name",
    val palette: String = "classic",
    val hiddenPlayerShortcuts: Set<String> = defaultHiddenPlayerShortcuts,
)
data class LibraryState(
    val settings: AppSettings = AppSettings(),
    val playlists: List<StreamPlaylist> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val home: StreamEntry? = null,
    val local: List<StreamEntry> = emptyList(),
)
