package com.example.streamplayer

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class EmbeddedSubtitleTimingTest {
    @Test fun extractedEmbeddedCueMovesEarlierAndLaterWithBothOffsetSigns() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val app = instrument.targetContext
        val fixture = File.createTempFile("filorax-cues", ".mkv", app.cacheDir)
        instrument.context.assets.open("track-timing-fixture.mkv").use { source ->
            fixture.outputStream().use { source.copyTo(it) }
        }
        try {
            for (millis in listOf(-500L, 500L)) {
                val seen = CountDownLatch(1)
                var cueTime = -1L
                lateinit var player: ExoPlayer
                instrument.runOnMainSync {
                    val factory = DefaultMediaSourceFactory(app, TimedSubtitleExtractors(millis * 1000L))
                    player = ExoPlayer.Builder(app).setMediaSourceFactory(factory).build()
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setPreferredTextLanguage("en").setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    // Muted so the fixture does not acquire audio focus unnecessarily.
                    player.volume = 0f
                    player.addListener(object : Player.Listener {
                        override fun onCues(cueGroup: CueGroup) {
                            if (cueGroup.cues.any { it.text?.toString()?.contains("FiloraX timing fixture") == true }) {
                                cueTime = cueGroup.presentationTimeUs
                                seen.countDown()
                            }
                        }
                    })
                    player.setMediaItem(MediaItem.fromUri(Uri.fromFile(fixture)))
                    player.prepare()
                    player.play()
                }
                try {
                    assertTrue("Expected embedded cue for ${millis}ms offset", seen.await(8, TimeUnit.SECONDS))
                    // Matroska's AC-3 encoder pre-roll may contribute a few milliseconds.
                    assertEquals((1500L + millis).toDouble(), cueTime / 1000.0, 15.0)
                } finally {
                    instrument.runOnMainSync { player.release() }
                }
            }
        } finally {
            fixture.delete()
        }
    }
}
