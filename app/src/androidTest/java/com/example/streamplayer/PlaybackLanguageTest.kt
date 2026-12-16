package com.example.streamplayer

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlaybackLanguageTest {
    @Test fun selectsEnglishAndLeavesCaptionsOffWhenRequestedLanguageIsMissing() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val target = runner.targetContext
        val fixture = File.createTempFile("language-test", ".mkv", target.cacheDir)
        runner.context.assets.open("track-timing-fixture.mkv").use { input ->
            fixture.outputStream().use { input.copyTo(it) }
        }
        try {
            for ((language, shouldSelectEnglish) in listOf(AppSettings().subtitleLanguage to true, "fr" to false)) {
                val ready = CountDownLatch(1)
                lateinit var player: ExoPlayer
                runner.runOnMainSync {
                    player = ExoPlayer.Builder(target).build()
                    player.trackSelectionParameters = player.trackSelectionParameters
                        .withLanguagePreferences(audio = "", subtitles = language).buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    player.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) ready.countDown()
                        }
                    })
                    player.setMediaItem(MediaItem.fromUri(Uri.fromFile(fixture)))
                    player.prepare()
                }
                try {
                    assertTrue("Local video loaded", ready.await(8, TimeUnit.SECONDS))
                    runner.runOnMainSync {
                        assertTrue("The embedded subtitle track is present", player.currentTracks.isTypeSupported(C.TRACK_TYPE_TEXT))
                        assertEquals(shouldSelectEnglish, player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT))
                    }
                } finally {
                    runner.runOnMainSync { player.release() }
                }
            }
        } finally {
            fixture.delete()
        }
    }
}
