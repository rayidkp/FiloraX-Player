package com.example.streamplayer

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NetworkPlaybackOptionsTest {
    @Test fun blankOptionsPreserveOrdinaryHttpAndNeedNoToken() {
        val options = NetworkPlaybackOptions()
        val media = "http://media.example.test/main.m3u8"
        assertNull(options.validationError(media))
        assertNull(NetworkPlaybackSessions.issue(media, options))
    }

    @Test fun cookieCannotGoToCleartextOrBeUsedForHeaderInjection() {
        val safe = NetworkPlaybackOptions(cookie = "access=value; setting=on")
        assertNull(safe.validationError("https://media.example.test/main.m3u8"))
        assertNotNull(safe.validationError("http://media.example.test/main.m3u8"))
        assertNotNull(safe.validationError("https://user:pass@media.example.test/main.m3u8"))
        val hostile = NetworkPlaybackOptions(cookie = "access=value\r\nOther: injected")
        assertNotNull(hostile.validationError("https://media.example.test/main.m3u8"))
    }

    @Test fun drmNeedsExplicitSecureLicenseAndKnownScheme() {
        val media = "https://media.example.test/video.mpd"
        for (scheme in listOf("widevine", "playready", "clearkey")) {
            assertNull(NetworkPlaybackOptions(drmLicenseUrl = "https://license.example.test/request", drmScheme = scheme)
                .validationError(media))
        }
        assertNotNull(NetworkPlaybackOptions(drmLicenseUrl = "http://license.example.test/request").validationError(media))
        assertNotNull(NetworkPlaybackOptions(drmLicenseUrl = "https://license.example.test/request", drmScheme = "unknown")
            .validationError(media))
    }

    @Test fun opaqueTokenOnlyResolvesForTheExactMainMediaItem() {
        val media = "https://media.example.test/video.mpd?variant=1"
        val options = NetworkPlaybackOptions(cookie = "access=value", drmLicenseUrl = "https://license.example.test/request")
        val token = requireNotNull(NetworkPlaybackSessions.issue(media, options))
        assertSame(options, NetworkPlaybackSessions.find(token, media))
        assertNull(NetworkPlaybackSessions.find(token, "https://media.example.test/another.mpd"))
        assertNull(NetworkPlaybackSessions.find(token, "https://other.example.test/video.mpd?variant=1"))
        assertNull(NetworkPlaybackSessions.find(null, media))
    }
    @Test fun unsupportedDrmHasDeviceSpecificMessageButPlainStreamsAreUnaffected() {
        assertNull(NetworkPlaybackOptions().drmDeviceError { error("Plain streams do not query Android DRM") })
        val playReady = NetworkPlaybackOptions(
            drmLicenseUrl = "https://license.example.test/request", drmScheme = "playready",
        )
        assertNotNull(playReady.drmDeviceError { false })
        assertNull(playReady.drmDeviceError { scheme -> scheme == androidx.media3.common.C.PLAYREADY_UUID })
    }
}
