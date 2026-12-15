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
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider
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
internal class StreamMediaSourceFactory(
    private val context: Context,
    private val settings: () -> AppSettings
) : MediaSource.Factory {
    private var drmOverride: DrmSessionManagerProvider? = null
    private var retry: LoadErrorHandlingPolicy = NetworkRetryPolicy()

    override fun getSupportedTypes(): IntArray = DefaultMediaSourceFactory(context).supportedTypes

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory =
        apply { drmOverride = provider }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory =
        apply { retry = policy }

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val entry = mediaItem.toStreamEntry()
        val current = settings()
        val timeout = current.timeoutMs.coerceIn(1_000, 120_000)
        val headers = entry.requestHeaders()
        val userAgent = entry.effectiveUserAgent(current)
        val network = networkFactory(entry.url, headers, userAgent, timeout)
        val drm = drmOverride ?: DefaultDrmSessionManagerProvider().apply {
            // Only the stream's own origin can receive its credentials; an unrelated license host
            // still receives the DRM message, but not the stream cookie or referer.
            setDrmHttpDataSourceFactory(network)
            setDrmLoadErrorHandlingPolicy(retry)
        }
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
            spec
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
            .setDrmSessionManagerProvider(drm)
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

private class OriginHttpFailure(val code: Int) : IOException("HTTP status $code")

/**
 * Handles redirects explicitly when stream-specific headers are set. HLS/DASH segment requests,
 * redirects, and license requests leave these headers behind when they leave the stream origin.
 */
@OptIn(UnstableApi::class)
private class OriginHttpDataSource(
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
        var method = dataSpec.httpMethodString
        var body = dataSpec.httpBody
        try {
            repeat(11) {
                if (destination.protocol != "http" && destination.protocol != "https") {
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
                if (trusted) privateHeaders.forEach { (k, v) -> c.setRequestProperty(k, v) }
                dataSpec.httpRequestHeaders.forEach { (k, v) ->
                    if (trusted || k.lowercase() !in privateHeaderNames) c.setRequestProperty(k, v)
                }
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Accept-Encoding", "identity")
                if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) ""
                        else (dataSpec.position + dataSpec.length - 1).toString()
                    c.setRequestProperty("Range", "bytes=${dataSpec.position}-$end")
                }
                body?.let { bytes ->
                    c.doOutput = true
                    c.setFixedLengthStreamingMode(bytes.size)
                    c.outputStream.use { it.write(bytes) }
                }
                val code = c.responseCode
                if (code in redirects) {
                    val location = c.getHeaderField("Location") ?: throw OriginHttpFailure(code)
                    val next = URL(destination, location)
                    // A redirect may move media, but must never move a license POST to a new origin.
                    if (body != null && code in setOf(307, 308) &&
                        !sameOrigin(requestedUri, Uri.parse(next.toString()))) {
                        throw IOException("License redirect changes origin")
                    }
                    if (code == 303 || (code in setOf(301, 302) && method == "POST")) {
                        method = "GET"
                        body = null
                    }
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
        val privateHeaderNames = setOf("cookie", "referer", "origin", "authorization", "proxy-authorization")
    }
}

private fun sameOrigin(a: Uri, b: Uri): Boolean {
    fun port(uri: Uri) = uri.port.takeUnless { it == -1 } ?: if (uri.scheme == "https") 443 else 80
    return a.scheme.equals(b.scheme, true) && a.host != null &&
        a.host.equals(b.host, true) && port(a) == port(b)
}
