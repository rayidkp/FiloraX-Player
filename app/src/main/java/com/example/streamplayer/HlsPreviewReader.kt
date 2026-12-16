package com.example.streamplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal data class HlsPreviewTarget(val playlist: URI, val windowStartMs: Long?, val durationMs: Long, val live: Boolean)

/** Service and Activity already share a process; never parcel manifests, secrets or URLs into notifications. */
@OptIn(UnstableApi::class)
internal object HlsPreviewCatalog {
    private var itemId: String? = null
    private var preview: HlsPreviewTarget? = null
    fun clear() {
        itemId = null
        preview = null
    }
    fun forItem(id: String): HlsPreviewTarget? = preview.takeIf { id == itemId }

    fun refresh(player: Player) {
        clear()
        if (Build.VERSION.SDK_INT < 27) return
        val item = player.currentMediaItem ?: return
        val entry = item.requestedEntry() ?: return
        if (entry.license.isNotBlank() || entry.requestHeaders().isNotEmpty() ||
            entry.customUserAgent.isNotBlank() || (entry.userAgent.isNotBlank() && entry.userAgent != "Default")) return
        val origin = HlsPreviewPlaylist.publicHttps(entry.url) ?: return
        val timeline = player.currentTimeline
        if (player.currentMediaItemIndex !in 0 until timeline.windowCount) return
        val window = timeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
        val manifest = window.manifest as? HlsManifest ?: return
        val media = manifest.mediaPlaylist
        val tags = manifest.multivariantPlaylist.tags
        if (!window.isSeekable || window.durationMs <= 0 || media.protectionSchemes != null ||
            tags.any { it.startsWith("#EXT-X-SESSION-KEY:") } ||
            media.tags.any { it.startsWith("#EXT-X-KEY:") && !it.startsWith("#EXT-X-KEY:METHOD=NONE") } ||
            media.segments.any { it.fullSegmentEncryptionKeyUri != null || it.drmInitData != null } ||
            media.trailingParts.any { it.fullSegmentEncryptionKeyUri != null || it.drmInitData != null }) return
        val master = HlsPreviewPlaylist.sameOrigin(origin, manifest.multivariantPlaylist.baseUri) ?: return
        val endpoint = HlsPreviewPlaylist.advertised(master, tags) ?: return
        val start = window.windowStartTimeMs.takeIf { it != C.TIME_UNSET && it >= 0 && media.hasProgramDateTime }
        val live = window.isDynamic || !media.hasEndTag
        if (live && start == null) return
        itemId = item.mediaId
        preview = HlsPreviewTarget(endpoint, start, window.durationMs, live)
    }
}

internal class HlsPreviewReader {
    private data class CachedIndex(val uri: URI, val value: HlsPreviewPlaylist.Index?, val expires: Long)
    private data class CachedImage(val key: PreviewImage, val bitmap: Bitmap, val expires: Long)
    private var index: CachedIndex? = null
    private var image: CachedImage? = null

    suspend fun image(target: HlsPreviewTarget, position: Long): Bitmap? {
        if (position < 0 || position >= target.durationMs) return null
        val now = SystemClock.elapsedRealtime()
        val cached = index?.takeIf { it.uri == target.playlist && it.expires > now }
        val list = if (cached != null) cached.value else {
            val parsed = bytes(target.playlist, 128 * 1024, "application/vnd.apple.mpegurl").let { raw ->
                raw?.let { HlsPreviewPlaylist.read(target.playlist, it.toString(Charsets.UTF_8)) }
            }
            index = CachedIndex(target.playlist, parsed, now + if (target.live || parsed == null) 3_000 else 90_000)
            parsed
        } ?: return null
        val matchingClock = target.windowStartMs?.takeIf { list.segments.any { s -> s.wallMs != null } }
        if (target.live && matchingClock == null) return null
        // For VOD with no shared clock, do not guess alignment for differently clipped playlists.
        if (matchingClock == null && kotlin.math.abs(target.durationMs - list.durationMs) > 1500L) return null
        val frame = list.imageAt(position, matchingClock) ?: return null
        image?.takeIf { it.key == frame && it.expires > now }?.let { return it.bitmap }
        val jpeg = bytes(frame.uri, 512 * 1024, "image/jpeg") ?: return null
        val final = withContext(Dispatchers.Default) { decode(jpeg, frame) } ?: return null
        image = CachedImage(frame, final, now + if (target.live) 3_000 else 90_000)
        return final
    }

    fun clear() {
        index = null
        image = null
    }

    private fun decode(data: ByteArray, frame: PreviewImage): Bitmap? {
        if (data.size < 3 || data[0] != 0xff.toByte() || data[1] != 0xd8.toByte() ||
            data[2] != 0xff.toByte()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        if (opts.outWidth !in 1..4096 || opts.outHeight !in 1..4096 || opts.outWidth.toLong() * opts.outHeight > 2_500_000L) return null
        val tiles = frame.tiles
        if (tiles != null && (opts.outWidth != tiles.width * tiles.cols || opts.outHeight != tiles.height * tiles.rows)) return null
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val selected = if (tiles == null) decoded else Bitmap.createBitmap(decoded,
            (frame.tile % tiles.cols) * tiles.width, (frame.tile / tiles.cols) * tiles.height, tiles.width, tiles.height)
        if (selected !== decoded) decoded.recycle()
        val factor = minOf(1f, 300f / selected.width, 170f / selected.height)
        val output = if (factor == 1f) selected else Bitmap.createScaledBitmap(
            selected, (selected.width * factor).toInt().coerceAtLeast(1), (selected.height * factor).toInt().coerceAtLeast(1), true,
        )
        if (output !== selected) selected.recycle()
        return output
    }

    private suspend fun bytes(uri: URI, limit: Int, accept: String): ByteArray? =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(Request.Builder().url(uri.toString()).header("Accept", accept).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.success(null))
                }
                override fun onResponse(call: Call, response: Response) {
                    val data = response.use { reply ->
                        runCatching {
                            val body = reply.body ?: return@runCatching null
                            if (!reply.isSuccessful || body.contentLength() > limit) return@runCatching null
                            val output = ByteArrayOutputStream()
                            body.byteStream().use { input ->
                                val block = ByteArray(8192)
                                while (true) {
                                    val read = input.read(block)
                                    if (read < 0) break
                                    if (output.size() + read > limit) return@runCatching null
                                    output.write(block, 0, read)
                                }
                            }
                            output.toByteArray()
                        }.getOrNull()
                    }
                    if (continuation.isActive) continuation.resumeWith(Result.success(data))
                }
            })
        }

    private companion object {
        val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(1800, TimeUnit.MILLISECONDS)
            .dns(object : Dns {
                override fun lookup(host: String): List<InetAddress> = Dns.SYSTEM.lookup(host).takeIf { it.isNotEmpty() && it.all(::routable) }
                    ?: throw UnknownHostException("Preview address not public")
            }).build()

        private fun routable(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress) return false
            val bytes = address.address.map { it.toInt() and 255 }
            if (bytes.size == 4) {
                val first = bytes[0]
                val second = bytes[1]
                return first in 1..223 && !(first == 100 && second in 64..127) &&
                    !(first == 192 && second == 0) && !(first == 198 && second in 18..19)
            }
            // Reject ULA/translation/link-local classes; preview traffic only needs global unicast addresses.
            return bytes.size == 16 && bytes[0] and 0xe0 == 0x20
        }
    }
}
