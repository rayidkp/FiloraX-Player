package com.example.streamplayer

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RtspPlaybackTest {
    @OptIn(UnstableApi::class)
    @Test fun plainRtspUsesTheBundledMedia3SourceButCredentialInputsRemainBlocked() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rtsp = "rtsp://example.test:8554/live/camera"
        assertTrue(validStreamUrl(rtsp))
        assertTrue(validStreamUrl("rtsp://[::1]:8554/live"))
        listOf(
            "rtsp://account:pass@example.test/live",
            "rtsp://example.test/live?token=secret",
            "rtsp://example.test/live#fragment",
            "rtsp://example.test:65536/live",
            "rtsp://example.test/live%0d%0a",
            "rtsp://example.test/live option=value",
            "rtsp:///live",
            "rtmps://example.test/live",
            "rtmp://example.test/live?token=x",
            "rtmp://user:pass@example.test/live",
        ).forEach { assertFalse(it, validStreamUrl(it)) }

        assertEquals(BuildConfig.RTMP_QA, validStreamUrl("rtmp://example.test/live"))
        assertNull(NetworkPlaybackOptions().validationError(rtsp))
        assertNotNull(NetworkPlaybackOptions(cookie = "sensitive=value").validationError(rtsp))
        assertNotNull(NetworkPlaybackOptions(drmLicenseUrl = "https://example.test/license").validationError(rtsp))
        // Constructing the factory verifies real RTSP module linkage; prepare/play is not
        // invoked here because the reserved example.test hostname is not a fixture server.
        val source = DefaultMediaSourceFactory(context).createMediaSource(MediaItem.fromUri(rtsp))
        assertEquals("androidx.media3.exoplayer.rtsp.RtspMediaSource", source.javaClass.name)
    }

    @Test fun emulatorPlaysTheSyntheticRtspStreamThroughNetworkMode() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val uri = InstrumentationRegistry.getArguments().getString("syntheticRtsp")
        org.junit.Assume.assumeTrue(!uri.isNullOrBlank())
        val url = requireNotNull(uri)
        val store = StreamStore.get(runner.targetContext)
        try {
            androidx.test.core.app.ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(
                runner.targetContext, listOf(StreamEntry(url = url)), 0, 0L, false, 0, fromNetworkTab = true,
            )).use {
                val deadline = android.os.SystemClock.elapsedRealtime() + 30_000L
                while (android.os.SystemClock.elapsedRealtime() < deadline &&
                    store.state.value.history.none { log -> log.entry.url == url }) {
                    android.os.SystemClock.sleep(75)
                }
                assertTrue("RTSP playback should start and enter the session's history",
                    store.state.value.history.any { log -> log.entry.url == url })
            }
        } finally {
            store.mutate { state -> state.copy(history = state.history.filterNot { it.entry.url == url }) }
        }
    }
}
