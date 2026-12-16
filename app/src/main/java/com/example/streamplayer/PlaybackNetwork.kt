package com.example.streamplayer

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

@OptIn(UnstableApi::class)
internal class StreamMediaSourceFactory(private val context: Context) : MediaSource.Factory {
    private var retry: LoadErrorHandlingPolicy = NetworkRetryPolicy()

    override fun getSupportedTypes(): IntArray = DefaultMediaSourceFactory(context).supportedTypes

    // MediaSource.Factory requires this setter; FiloraX does not accept a license provider.
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = this

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory =
        apply { retry = policy }

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val entry = mediaItem.toStreamEntry()
        val headers = entry.requestHeaders()
        val userAgent = entry.effectiveUserAgent()
        val network = networkFactory(entry.url, headers, userAgent, 15_000)
        var resolved = mediaItem.withResolvedRequest()
        val resolvedUri = resolved.localConfiguration?.uri
        if (resolvedUri?.scheme == "content" && resolved.localConfiguration?.mimeType == null) {
            val type = runCatching { context.contentResolver.getType(resolvedUri) }.getOrNull()
            val mime = when (type) {
                "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl" -> MimeTypes.APPLICATION_M3U8
                "application/dash+xml" -> MimeTypes.APPLICATION_MPD
                else -> null
            }
            if (mime != null) resolved = resolved.buildUpon().setMimeType(mime).build()
        }
        val publicSources = ResolvingDataSource.Factory(DefaultDataSource.Factory(context, network)) { spec ->
            // Applies to the main URI, local playlist members, subtitles and segment requests.
            if (PrivateVault.isVaultUri(context, spec.uri)) throw IOException("Media is unavailable")
            if (spec.uri.scheme.equals("http", true) || spec.uri.scheme.equals("https", true)) {
                if (spec.uri.userInfo != null || spec.httpBody != null ||
                    spec.httpMethod !in setOf(DataSpec.HTTP_METHOD_GET, DataSpec.HTTP_METHOD_HEAD)
                ) throw IOException("Use a direct media URL without sign-in details")
                spec.withRequestHeaders(noCredentialHeaders(spec.httpRequestHeaders, sameOrigin(Uri.parse(entry.url), spec.uri)))
            } else spec
        }
        val key = mediaItem.localConfiguration?.customCacheKey
        val offset = EmbeddedSubtitleTiming.offset(key)
        val canShift = offset != 0 && EmbeddedSubtitleTiming.supported(context, entry)
        if (resolvedUri?.scheme == "content" || resolvedUri?.scheme == "file") {
            EmbeddedSubtitleTiming.remember(mediaItem.mediaId, if (canShift) offset else 0)
        }
        val factory = if (canShift) {
            // This source version has different cue timestamps and must not be updated in place.
            resolved = resolved.buildUpon().setCustomCacheKey(key).build()
            DefaultMediaSourceFactory(context, TimedSubtitleExtractors(offset * 1000L))
        } else DefaultMediaSourceFactory(context)
        return factory.setDataSourceFactory(publicSources)
            .setDrmSessionManagerProvider { DrmSessionManager.DRM_UNSUPPORTED }
            .setLoadErrorHandlingPolicy(retry)
            .createMediaSource(resolved)
    }

    private fun networkFactory(
        origin: String, headers: Map<String, String>, ua: String, timeout: Int
    ): DataSource.Factory {
        if (headers.isEmpty()) {
            return DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
                .setUserAgent(ua)
                .setConnectTimeoutMs(timeout)
                .setReadTimeoutMs(timeout)
        }
        return DataSource.Factory { OriginHttpDataSource(Uri.parse(origin), headers, ua, timeout) }
    }
}

@OptIn(UnstableApi::class)
private class NetworkRetryPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (info.errorCount > 4) return C.TIME_UNSET
        val status = when (val e = info.exception) {
            is OriginHttpFailure -> e.code
            is HttpDataSource.InvalidResponseCodeException -> e.responseCode
            else -> null
        }
        if (status != null && status != 408 && status != 429 && status !in 500..599) {
            return C.TIME_UNSET
        }
        val media3Delay = super.getRetryDelayMsFor(info)
        return if (media3Delay == C.TIME_UNSET && status == null) C.TIME_UNSET
        else (500L shl (info.errorCount - 1).coerceIn(0, 4))
    }
}

internal class OriginHttpFailure(val code: Int) : IOException("HTTP status $code")

/**
 * Handles redirects explicitly when stream-specific headers are set. HLS/DASH segment requests,
 * playlists, and redirects leave compatibility headers behind when they leave the stream origin.
 */
@OptIn(UnstableApi::class)
internal class OriginHttpDataSource(
    private val origin: Uri,
    private val privateHeaders: Map<String, String>,
    private val userAgent: String,
    private val timeoutMs: Int
) : BaseDataSource(true) {
    private var connection: HttpURLConnection? = null
    private var input: InputStream? = null
    private var currentUri: Uri? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        var destination = URL(dataSpec.uri.toString())
        val method = dataSpec.httpMethodString
        try {
            repeat(11) {
                if (destination.protocol != "http" && destination.protocol != "https" || destination.userInfo != null) {
                    throw IOException("Unsupported redirect protocol")
                }
                val c = destination.openConnection() as HttpURLConnection
                connection = c
                c.instanceFollowRedirects = false
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.requestMethod = method
                val requestedUri = Uri.parse(destination.toString())
                val trusted = sameOrigin(origin, requestedUri)
                if (trusted) privateHeaders.forEach { (k, v) ->
                    if (!k.equals("Cookie", true) || requestedUri.scheme.equals("https", true)) {
                        c.setRequestProperty(k, v)
                    }
                }
                noCredentialHeaders(dataSpec.httpRequestHeaders, trusted).forEach(c::setRequestProperty)
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Accept-Encoding", "identity")
                if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) ""
                        else (dataSpec.position + dataSpec.length - 1).toString()
                    c.setRequestProperty("Range", "bytes=${dataSpec.position}-$end")
                }
                val code = c.responseCode
                if (code in redirects) {
                    val location = c.getHeaderField("Location") ?: throw OriginHttpFailure(code)
                    val next = URL(destination, location)
                    c.disconnect()
                    connection = null
                    destination = next
                } else {
                    if (code !in 200..299) throw OriginHttpFailure(code)
                    val skip = if (code == HttpURLConnection.HTTP_OK) dataSpec.position else 0L
                    val declared = c.getHeaderField("Content-Length")?.toLongOrNull()
                    remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length
                    else declared?.let { (it - skip).coerceAtLeast(0) } ?: C.LENGTH_UNSET.toLong()
                    val stream = c.inputStream
                    input = stream
                    var toSkip = skip
                    while (toSkip > 0) {
                        val count = stream.skip(toSkip)
                        if (count > 0) toSkip -= count
                        else if (stream.read() == -1) throw EOFException("Requested media range unavailable")
                        else toSkip--
                    }
                    currentUri = requestedUri
                    opened = true
                    transferStarted(dataSpec)
                    return remaining
                }
            }
            throw IOException("Too many media redirects")
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun getResponseHeaders(): Map<String, List<String>> =
        connection?.headerFields?.filterKeys { it != null }.orEmpty()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val limit = if (remaining == C.LENGTH_UNSET.toLong()) length
            else minOf(remaining, length.toLong()).toInt()
        val count = input?.read(buffer, offset, limit) ?: C.RESULT_END_OF_INPUT
        if (count < 0) {
            if (remaining > 0) throw EOFException("Media ended before the requested range")
            return C.RESULT_END_OF_INPUT
        }
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        try {
            input?.close()
        } finally {
            input = null
            connection?.disconnect()
            connection = null
            currentUri = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    private companion object {
        val redirects = setOf(300, 301, 302, 303, 307, 308)
    }
}

internal fun noCredentialHeaders(headers: Map<String, String>, sameOrigin: Boolean): Map<String, String> =
    headers.filterKeys { name ->
        when (name.lowercase(java.util.Locale.ROOT)) {
            "cookie", "cookie2", "authorization", "proxy-authorization" -> false
            "referer", "origin" -> sameOrigin
            else -> true
        }
    }

private fun sameOrigin(a: Uri, b: Uri): Boolean {
    fun port(uri: Uri) = uri.port.takeUnless { it == -1 } ?: if (uri.scheme.equals("https", true)) 443 else 80
    return a.scheme.equals(b.scheme, true) && a.host != null &&
        a.host.equals(b.host, true) && port(a) == port(b)
}


/** Retains FiloraX's validation for upstream requests, including nested HLS/DASH resources. */
@OptIn(UnstableApi::class)
internal fun nextPlayerSources(
    context: Context, mediaUri: Uri, headers: Map<String, String>, sessionToken: String?,
): DataSource.Factory {
    val session = NetworkPlaybackSessions.find(sessionToken, mediaUri)
    val compat = noCredentialHeaders(headers, true).filterKeys {
        it.equals("Referer", true) || it.equals("Origin", true)
    }.toMutableMap()
    if (mediaUri.scheme.equals("https", true)) {
        session?.cookie?.takeIf { it.isNotBlank() }?.let { compat["Cookie"] = it }
    }
    val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "FiloraX Player"
    val http = DataSource.Factory { OriginHttpDataSource(mediaUri, compat, ua, 15_000) }
    return ResolvingDataSource.Factory(DefaultDataSource.Factory(context, http)) resolver@{ spec ->
        if (sessionToken != null && session == null) throw IOException("Reopen the stream and enter its Network options again")
        val uri = spec.uri
        if (PrivateVault.isVaultUri(context, uri)) throw IOException("Media is unavailable")
        if (mediaUri.scheme == "rtmp") {
            if (!BuildConfig.RTMP_QA || uri != mediaUri ||
                !isPlainNetworkTransportUri(uri.toString(), "rtmp") || sessionToken != null ||
                spec.httpMethod != DataSpec.HTTP_METHOD_GET || spec.httpBody != null
            ) throw IOException("Use one direct RTMP URL without sign-in details")
            // DefaultDataSource selects the installed AndroidX RTMP implementation. It
            // must never receive HTTP options or a subresource from another protocol.
            return@resolver spec.withRequestHeaders(emptyMap())
        }
        when (uri.scheme?.lowercase(java.util.Locale.ROOT)) {
            "http", "https" -> {
                if (uri.userInfo != null || uri.host.isNullOrBlank() || spec.httpBody != null ||
                    spec.httpMethod !in setOf(DataSpec.HTTP_METHOD_GET, DataSpec.HTTP_METHOD_HEAD)
                ) throw IOException("Use a direct media URL without sign-in details")
                spec.withRequestHeaders(noCredentialHeaders(spec.httpRequestHeaders, sameOrigin(mediaUri, uri)))
            }
            "file", "content", "asset", "rawresource" -> {
                if (mediaUri.scheme?.lowercase(java.util.Locale.ROOT) in setOf("http", "https", "rtsp")) {
                    throw IOException("Remote media cannot load local files")
                }
                spec
            }
            else -> throw IOException("Unsupported media URL")
        }
    }
}
