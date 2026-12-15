package com.example.streamplayer

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.UUID

internal object PlaylistTransfer {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_ITEMS = 10_000
    private const val FORMAT = "streamplayer-playlists"

    fun read(input: InputStream, name: String, uri: Uri): List<StreamPlaylist> {
        val data = input.readNBytesCompat().removePrefix("\uFEFF").trim()
        require(data.isNotEmpty())
        return when {
            data.startsWith("{") -> readJson(data)
            data.lineSequence().any { it.startsWith("#EXT-X-", true) } -> {
                listOf(StreamPlaylist(name = name, items = listOf(StreamEntry(url = uri.toString(), title = name))))
            }
            else -> {
                val entries = readM3u(data)
                require(entries.isNotEmpty())
                listOf(StreamPlaylist(name = name, items = entries))
            }
        }
    }

    fun json(playlists: List<StreamPlaylist>): String = JSONObject()
        .put("format", FORMAT)
        .put("version", 1)
        .put("playlists", JSONArray().apply { playlists.forEach { put(StreamJson.playlist(it)) } })
        .toString(2)

    fun m3u(playlist: StreamPlaylist): String = buildString {
        appendLine("#EXTM3U")
        playlist.items.forEach { item ->
            val title = item.libraryTitle().replace('\r', ' ').replace('\n', ' ')
            if (isPlayableUrl(item.url)) {
                appendLine("#EXTINF:-1,$title")
                appendLine(item.url)
            }
        }
    }

    private fun readJson(text: String): List<StreamPlaylist> {
        val root = JSONObject(text)
        require(root.optString("format", FORMAT) == FORMAT && root.optInt("version", 1) == 1)
        val array = root.getJSONArray("playlists")
        require(array.length() in 1..MAX_ITEMS)
        var total = 0
        return (0 until array.length()).map { index ->
            val json = array.getJSONObject(index)
            val rawItems = json.getJSONArray("items")
            total += rawItems.length()
            require(total <= MAX_ITEMS)
            val playlist = StreamJson.playlist(json)
            require(playlist.name.isNotBlank() && playlist.items.all { isPlayableUrl(it.url) })
            // A complete import creates new independent lists and row identities.
            playlist.copy(id = UUID.randomUUID().toString(), items = playlist.items.map { item ->
                item.copy(id = UUID.randomUUID().toString())
            })
        }
    }

    internal fun readM3u(text: String): List<StreamEntry> = buildList {
        var title = ""
        for (source in text.lineSequence()) {
            val line = source.trim()
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                title = line.substringAfter(',', "").trim()
            } else if (line.isNotBlank() && !line.startsWith("#")) {
                if (isPlayableUrl(line)) {
                    require(size < MAX_ITEMS)
                    add(StreamEntry(url = line, title = title))
                }
                title = ""
            }
        }
    }

    private fun isPlayableUrl(text: String): Boolean {
        if (text.any { it == '\n' || it == '\r' || it == '\u0000' }) return false
        val uri = Uri.parse(text)
        return when (uri.scheme?.lowercase(java.util.Locale.ROOT)) {
            "https", "http", "content" -> !uri.host.isNullOrBlank()
            "file" -> !uri.path.isNullOrBlank()
            else -> false
        }
    }

    private fun InputStream.readNBytesCompat(): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var remaining = MAX_BYTES
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            remaining -= count
            require(remaining >= 0)
            out.write(buffer, 0, count)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }
}
