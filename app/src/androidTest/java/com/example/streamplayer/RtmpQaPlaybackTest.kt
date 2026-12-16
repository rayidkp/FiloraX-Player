package com.example.streamplayer

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RtmpQaPlaybackTest {
    @Test fun sourceBuiltRtmpOpensAndActuallyStartsOnSixteenKilobyteEmulator() {
        assumeTrue(BuildConfig.RTMP_QA)
        val url = checkNotNull(InstrumentationRegistry.getArguments().getString("syntheticRtmp"))
        assertTrue(validStreamUrl(url))
        assertFalse(validStreamUrl("rtmps://example.test/fixture"))
        assertFalse(validStreamUrl("rtmp://user:pass@example.test/fixture"))
        assertFalse(validStreamUrl("rtmp://example.test/fixture?key=secret"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = StreamStore.get(context)
        try {
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(StreamEntry(url = url)),
                0, 0L, false, 0, fromNetworkTab = true)).use {
                val deadline = SystemClock.elapsedRealtime() + 30_000L
                while (SystemClock.elapsedRealtime() < deadline &&
                    store.state.value.history.none { log -> log.entry.url == url }) SystemClock.sleep(75L)
                assertTrue("An actual frame-playing RTMP session should enter watch history",
                    store.state.value.history.any { log -> log.entry.url == url })
            }
        } finally {
            store.mutate { state -> state.copy(history = state.history.filterNot { it.entry.url == url }) }
        }
    }
}
