package com.example.streamplayer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.util.Locale

internal object PlaybackFilename {
    private val genericNetworkFiles = setOf(
        "index", "index.m3u8", "master", "master.m3u8", "playlist", "playlist.m3u8",
        "live", "live.m3u8", "manifest", "manifest.mpd",
    )
    private val whitespace = Regex("\\s+")

    fun clean(value: CharSequence?): String? = value?.toString()
        ?.filterNot { it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
        ?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")
        ?.replace(whitespace, " ")?.trim()?.take(512)
        ?.takeIf { it.isNotBlank() && "://" !in it }

    /** Never use the raw URL, its query string, user info, or a document provider's opaque ID as a title. */
    fun fallback(uri: Uri?, supplied: String? = null): String? {
        val given = clean(supplied)
        val tail = clean(uri?.lastPathSegment?.substringAfterLast('/'))
        return when (uri?.scheme?.lowercase(Locale.ROOT)) {
            "file" -> tail ?: given
            "content" -> given?.takeUnless { it.equals(tail, true) && !hasExtension(it) }
                ?: tail?.takeIf(::hasExtension)
            "http", "https", "rtsp", "rtmp" -> given?.takeUnless { '?' in it || '#' in it } ?: tail?.takeUnless {
                it.lowercase(Locale.ROOT) in genericNetworkFiles || !hasExtension(it)
            } ?: uri.host?.let(::clean)
            else -> given
        }
    }

    private fun hasExtension(value: String): Boolean {
        val suffix = value.substringAfterLast('.', "")
        return suffix.length in 1..8 && suffix.all { it.isLetterOrDigit() }
    }

    fun queryContentName(context: Context, uri: Uri): String? {
        if (uri.scheme != "content" || PrivateVault.isVaultUri(context, uri)) return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && col >= 0) clean(cursor.getString(col)) else null
            }
        }.getOrNull()
    }
}
