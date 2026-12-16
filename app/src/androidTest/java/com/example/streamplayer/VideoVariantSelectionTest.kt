package com.example.streamplayer

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class VideoVariantSelectionTest {
    @Test fun manualAndAutoChangeOnlyVideoForCurrentMedia() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                val engine = ExoPlayer.Builder(host).build()
                try {
                    val video = TrackGroup("video", variant("low", 360, 700_000), variant("high", 1080, 4_000_000),
                        variant("unsupported", 2160, 12_000_000))
                    val audio = TrackGroup("audio", Format.Builder().setSampleMimeType("audio/mp4a-latm").setLanguage("ml").build())
                    val captions = TrackGroup("cc", Format.Builder().setSampleMimeType("text/vtt").setLanguage("en").build())
                    val tracks = Tracks(listOf(
                        Tracks.Group(video, true, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_SUBTYPE),
                            booleanArrayOf(true, true, false)),
                        Tracks.Group(audio, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
                        Tracks.Group(captions, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
                    ))
                    val item = MediaItem.Builder().setMediaId("fixture").build()
                    val player = object : ForwardingPlayer(engine) {
                        override fun getCurrentTracks() = tracks
                        override fun getCurrentMediaItem() = item
                        override fun getCurrentMediaItemIndex(): Int = 0
                    }
                    val audioOverride = TrackSelectionOverride(audio, 0)
                    val captionOverride = TrackSelectionOverride(captions, 0)
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setPreferredAudioLanguage("ml").setPreferredTextLanguage("en")
                        .setOverrideForType(audioOverride).setOverrideForType(captionOverride).build()
                    val options = VideoVariantSelection.available(player.currentTracks)
                    assertEquals(listOf("1080p · 4000 kbps · H.264", "360p · 700 kbps · H.264"), options.map { it.label })
                    assertEquals(0, VideoVariantSelection.selectedIndex(player, options))
                    assertFalse(VideoVariantSelection.apply(player, "other item", 0, options.first()))
                    assertFalse(VideoVariantSelection.apply(player, "fixture", 1, options.first()))
                    assertTrue(VideoVariantSelection.apply(player, "fixture", 0, options.first()))
                    assertEquals(1, VideoVariantSelection.selectedIndex(player, options))
                    assertEquals(listOf(1), player.trackSelectionParameters.overrides[video]?.trackIndices)
                    assertEquals(audioOverride, player.trackSelectionParameters.overrides[audio])
                    assertEquals(captionOverride, player.trackSelectionParameters.overrides[captions])
                    assertTrue(VideoVariantSelection.apply(player, "fixture", 0, null))
                    assertEquals(0, VideoVariantSelection.selectedIndex(player, options))
                    assertEquals(audioOverride, player.trackSelectionParameters.overrides[audio])
                    assertEquals(captionOverride, player.trackSelectionParameters.overrides[captions])
                    assertEquals(listOf("ml"), player.trackSelectionParameters.preferredAudioLanguages)
                    assertEquals(listOf("en"), player.trackSelectionParameters.preferredTextLanguages)
                } finally {
                    engine.release()
                }
            }
        }
    }

    @Test fun absentTracksAreNotTurnedIntoQualities() {
        val audio = TrackGroup("audio", Format.Builder().setSampleMimeType("audio/mp4a-latm").build())
        assertTrue(VideoVariantSelection.available(Tracks(listOf(
            Tracks.Group(audio, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
        ))).isEmpty())
        assertFalse(Tracks.EMPTY.hasSupportedType(C.TRACK_TYPE_AUDIO))
        assertFalse(Tracks.EMPTY.hasSupportedType(C.TRACK_TYPE_TEXT))
    }

    private fun variant(id: String, height: Int, bitrate: Int) = Format.Builder()
        .setId(id).setSampleMimeType("video/avc").setWidth(height * 16 / 9).setHeight(height)
        .setAverageBitrate(bitrate).build()
}
