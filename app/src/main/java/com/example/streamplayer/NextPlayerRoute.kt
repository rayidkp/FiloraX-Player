package com.example.streamplayer

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as UpstreamPlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun MainActivity.nextPlayerIntent(
    entries: List<StreamEntry>,
    startIndex: Int,
    position: Long,
    shuffle: Boolean,
    repeat: Int,
    explicitQueue: Boolean,
    network: Boolean,
    networkOptions: NetworkPlaybackOptions? = null,
): Intent {
    val selected = entries[startIndex]
    val queue = entries
    val selectedUri = Uri.parse(selected.url)
    val sourceUris = queue.map { Uri.parse(it.url) }
    val sidecar = selected.subtitleUri.takeIf(String::isNotBlank)
        ?.let(Uri::parse)?.takeIf { it.scheme in setOf("content", "file") }
    val titles = withContext(Dispatchers.IO) {
        queue.mapIndexed { index, entry ->
            val uri = Uri.parse(entry.url)
            if (uri.scheme in setOf("file", "content")) {
                val known = PlaybackFilename.fallback(uri, entry.title)
                if (index == startIndex || known == null)
                    PlaybackFilename.queryContentName(this@nextPlayerIntent, uri) ?: known
                else known
            } else {
                PlaybackFilename.clean(entry.title)
            }
        }.toTypedArray()
    }
    val app = application as FiloraXApplication
    app.playerPreferences.apply(store.state.value.settings)
    queue.forEach { app.playbackInput[it.url] = it }
    while (app.playbackInput.size > maxOf(512, queue.size)) {
        app.playbackInput.remove(app.playbackInput.keys.first())
    }

    return Intent(Intent.ACTION_VIEW, selectedUri, this, UpstreamPlayerActivity::class.java).apply {
        putExtra("position", position.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        putExtra("video_list", sourceUris.toTypedArray())
        putExtra("video_list.name", titles)
        putExtra("video_list_is_explicit", explicitQueue)
        putExtra("filorax_queue_index", startIndex)
        putExtra("filorax_network", network)
        if (network && networkOptions != null) {
            NetworkPlaybackSessions.issue(selected.url, networkOptions)?.let { token ->
                putExtra("filorax_network_session", token)
            }
        }
        putExtra("filorax_shuffle", shuffle)
        putExtra("filorax_repeat", repeat)
        putParcelableArrayListExtra("filorax_media_headers", ArrayList(queue.map { item ->
            Bundle().apply {
                item.referer.takeIf(::permittedHeader)?.let { putString("Referer", it) }
                item.origin.takeIf(::permittedHeader)?.let { putString("Origin", it) }
                userAgent(item).takeIf(::permittedHeader)?.let { putString("User-Agent", it) }
            }
        }))
        if (sidecar != null) {
            putExtra("subs", arrayOf(sidecar))
            putExtra("subs.enable", arrayOf(sidecar))
        }
        val grants = (sourceUris + listOfNotNull(sidecar)).filter { it.scheme == "content" }.distinct()
        if (grants.isNotEmpty()) {
            clipData = ClipData.newRawUri("Playback media", grants.first()).apply {
                grants.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

private fun permittedHeader(value: String) = value.isNotBlank() &&
    value.none { it == '\r' || it == '\n' || it == '\u0000' }

private fun userAgent(item: StreamEntry): String = when (item.userAgent) {
    "Chrome Android" -> "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    "Chrome Desktop" -> "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    "VLC" -> "VLC/3.0.20 LibVLC/3.0.20"
    "Custom" -> item.customUserAgent
    else -> ""
}
