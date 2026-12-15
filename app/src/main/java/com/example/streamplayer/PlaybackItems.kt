package com.example.streamplayer

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import java.util.UUID

/**
 * The controller and service share a process. Hand the session an opaque token, not cookies
 * or license URLs in metadata that a notification or another controller could inspect.
 */
private object PlaybackRequests {
    private val entries = object : LinkedHashMap<String, StreamEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreamEntry>) =
            size > 12000
    }

    @Synchronized
    fun put(entry: StreamEntry): String = UUID.randomUUID().toString().also { entries[it] = entry }

    @Synchronized
    fun get(token: String?): StreamEntry? = token?.let(entries::get)
}

private const val REQUEST_KEY = "com.example.streamplayer.request"

@OptIn(UnstableApi::class)
fun StreamEntry.toMediaItem(): MediaItem = mediaItem(PlaybackRequests.put(this), resolve = false)

internal fun MediaItem.requestedEntry(): StreamEntry? =
    PlaybackRequests.get(mediaMetadata.extras?.getString(REQUEST_KEY))

@OptIn(UnstableApi::class)
fun MediaItem.toStreamEntry(): StreamEntry = requestedEntry() ?: StreamEntry(
    id = mediaId,
    url = localConfiguration?.uri?.toString().orEmpty(),
    title = mediaMetadata.title?.toString().orEmpty()
)

@OptIn(UnstableApi::class)
internal fun MediaItem.withResolvedRequest(): MediaItem =
    requestedEntry()?.mediaItem(mediaMetadata.extras?.getString(REQUEST_KEY).orEmpty(), resolve = true)
        ?: this

@OptIn(UnstableApi::class)
private fun StreamEntry.mediaItem(token: String, resolve: Boolean): MediaItem {
    val uri = Uri.parse(url)
    val builder = MediaItem.Builder().setMediaId(id).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder()
            .setTitle(title.ifBlank { uri.lastPathSegment.orEmpty().ifBlank { uri.host ?: "Stream" } })
            .setExtras(Bundle().apply { putString(REQUEST_KEY, token) })
            .build())
    val path = uri.path.orEmpty()
    when {
        path.endsWith(".m3u8", true) -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        path.endsWith(".mpd", true) -> builder.setMimeType(MimeTypes.APPLICATION_MPD)
    }
    if (resolve && license.isNotBlank() && Uri.parse(license).scheme in listOf("http", "https")) {
        val scheme = when (drmScheme.lowercase()) {
            "playready" -> C.PLAYREADY_UUID
            "clearkey" -> C.CLEARKEY_UUID
            else -> C.WIDEVINE_UUID
        }
        builder.setDrmConfiguration(MediaItem.DrmConfiguration.Builder(scheme)
            .setLicenseUri(license)
            .setMultiSession(true)
            .build())
    }
    if (resolve && subtitleUri.isNotBlank()) {
        val uri = Uri.parse(subtitleUri)
        val mime = if (uri.path.orEmpty().endsWith(".srt", true))
            MimeTypes.APPLICATION_SUBRIP else MimeTypes.TEXT_VTT
        builder.setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mime).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()))
    }
    return builder.build()
}

internal fun StreamEntry.requestHeaders(): Map<String, String> = buildMap {
    if (cookie.isNotBlank()) put("Cookie", cookie)
    if (referer.isNotBlank()) put("Referer", referer)
    if (origin.isNotBlank()) put("Origin", origin)
}

internal fun StreamEntry.effectiveUserAgent(settings: AppSettings): String {
    val option = userAgent.ifBlank { settings.defaultUserAgent }
    return when (option) {
        "Chrome Android" -> "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        "Chrome Desktop" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        "VLC" -> "VLC/3.0.20 LibVLC/3.0.20"
        "Custom" -> customUserAgent.ifBlank { settings.customUserAgent }.ifBlank { "StreamPlayer" }
        else -> "StreamPlayer"
    }
}
