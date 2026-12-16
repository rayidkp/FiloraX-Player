package com.example.streamplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import java.net.URI
import java.util.UUID

/** Entered by the user for one play request. Never included in StreamEntry or exported. */
internal class NetworkPlaybackOptions(
    val cookie: String = "",
    val drmLicenseUrl: String = "",
    val drmScheme: String = "widevine",
) {
    val needsSession: Boolean get() = cookie.isNotBlank() || drmLicenseUrl.isNotBlank()

    fun validationError(mediaUrl: String): String? {
        if (cookie.isNotBlank()) {
            if (!isSecureNetworkUri(mediaUrl)) return "Cookies require a valid HTTPS stream URL"
            if (cookie.length > 8192 || cookie.any { it !in ' '..'~' }) {
                return "Enter the Cookie value on one line"
            }
        }
        if (drmLicenseUrl.isNotBlank()) {
            if (!isSecureNetworkUri(mediaUrl)) return "DRM requires a valid HTTPS stream URL"
            if (!isSecureNetworkUri(drmLicenseUrl)) return "Enter a valid HTTPS DRM license URL"
            if (schemeId() == null) return "Choose a DRM scheme"
        }
        return null
    }

    // A valid license URL cannot make an unsupported Android DRM plug-in available.
    fun drmDeviceError(isSupported: (UUID) -> Boolean): String? {
        if (drmLicenseUrl.isBlank()) return null
        val scheme = schemeId() ?: return null // The form has its own validation for this.
        if (isSupported(scheme)) return null
        val name = when (drmScheme) {
            "widevine" -> "Widevine"
            "playready" -> "PlayReady"
            else -> "ClearKey"
        }
        return "$name is not supported on this Android device"
    }

    fun drmConfiguration(): MediaItem.DrmConfiguration? {
        val scheme = schemeId() ?: return null
        if (!isSecureNetworkUri(drmLicenseUrl)) return null
        // Android requests the publisher's license. The media cookie is never sent to the license server.
        return MediaItem.DrmConfiguration.Builder(scheme)
            .setLicenseUri(drmLicenseUrl)
            .setForceDefaultLicenseUri(true)
            .build()
    }

    private fun schemeId(): UUID? = when (drmScheme) {
        "widevine" -> C.WIDEVINE_UUID
        "playready" -> C.PLAYREADY_UUID
        "clearkey" -> C.CLEARKEY_UUID
        else -> null
    }
}

/** Native cleartext streaming protocols must never receive persisted sign-in data or options. */
internal fun isPlainNetworkTransportUri(value: String, expectedScheme: String): Boolean {
    if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    return uri.scheme == expectedScheme && !uri.host.isNullOrBlank() &&
        (uri.port == -1 || uri.port in 1..65535) &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        uri.path?.none { it.isWhitespace() || it.isISOControl() || it == '\\' } == true
}

private fun isSecureNetworkUri(value: String): Boolean {
    if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535)
}

/** Only opaque tokens cross into the private player. This registry isn't written to disk. */
internal object NetworkPlaybackSessions {
    private val active = LinkedHashMap<String, Pair<String, NetworkPlaybackOptions>>()

    @Synchronized
    fun issue(url: String, options: NetworkPlaybackOptions): String? {
        if (!options.needsSession || options.validationError(url) != null) return null
        val token = UUID.randomUUID().toString()
        active[token] = url to options
        while (active.size > 8) active.remove(active.keys.first())
        return token
    }

    @Synchronized
    fun find(token: String?, uri: Uri): NetworkPlaybackOptions? =
        find(token, uri.toString())

    @Synchronized
    fun find(token: String?, url: String): NetworkPlaybackOptions? =
        token?.let(active::get)?.takeIf { it.first == url }?.second
}
