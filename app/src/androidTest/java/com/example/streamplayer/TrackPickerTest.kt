package com.example.streamplayer

import android.content.res.Configuration
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class TrackPickerTest {
    @Test fun landscapePanelLeavesVideoVisibleAndTrackDisableIsAppliedToMedia3() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            scenario.onActivity {
                if (it.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) it.rotatePlayback()
            }
            val deadline = SystemClock.uptimeMillis() + 4_000
            var landscape = false
            do {
                scenario.onActivity { landscape = it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
                if (!landscape) SystemClock.sleep(50)
            } while (!landscape && SystemClock.uptimeMillis() < deadline)
            assertTrue("Video should be in landscape", landscape)
            scenario.onActivity { host ->
                val player = ExoPlayer.Builder(host).build()
                try {
                    val synthetic = object : ForwardingPlayer(player) {
                        override fun getCurrentTracks(): Tracks = Tracks(listOf(Tracks.Group(
                            TrackGroup("audio", Format.Builder().setSampleMimeType("audio/mp4a-latm")
                                .setId("en").setLanguage("en").build()), false,
                            intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true),
                        )))
                    }
                    val audio = AudioTrackPicker.show(host, synthetic, C.TRACK_TYPE_AUDIO)
                    val window = requireNotNull(audio.window)
                    val width = host.window.decorView.width
                    assertTrue("Window must not cover the left video", window.attributes.width < width * .60f)
                    assertEquals(Gravity.RIGHT, window.attributes.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
                    val radios = descendants(window.decorView).filterIsInstance<MaterialRadioButton>().toList()
                    assertTrue("Auto stays selected for Media3 language-based selection", radios.single { it.text == "Auto" }.isChecked)
                    val choice = radios.first { it.text == "Disable" }
                    assertTrue(choice.performClick())
                    assertTrue(C.TRACK_TYPE_AUDIO in player.trackSelectionParameters.disabledTrackTypes)
                } finally {
                    player.release()
                }
            }
        }
    }

    @Test fun pickerAcceptsTypedSubtitleDelayAndOffersWorkingImport() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                val player = ExoPlayer.Builder(host).build()
                try {
                    var applied = 0
                    var imported = false
                    val panel = AudioTrackPicker.show(
                        host, player, C.TRACK_TYPE_TEXT,
                        openLocal = { imported = true },
                        delay = SubtitleDelayControl(250) { applied = it },
                    )
                    val views = descendants(requireNotNull(panel.window).decorView).toList()
                    views.filterIsInstance<TextInputEditText>().single().setText("-1.375")
                    views.filterIsInstance<TextView>().first { it.text == "Apply delay" }.performClick()
                    assertEquals(-1375, applied)
                    views.filterIsInstance<TextView>().first { it.text == "Open local subtitle" }.performClick()
                    assertTrue(imported)
                } finally {
                    player.release()
                }
            }
        }
    }

    @Test fun subtitleToolsAreOfferedForAnExistingTrackEvenWithoutFileImport() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                val player = ExoPlayer.Builder(host).build()
                try {
                    player.setMediaItem(androidx.media3.common.MediaItem.fromUri("file:///offline-track-test.mkv"))
                    val dialog = AudioTrackPicker.show(host, player, C.TRACK_TYPE_TEXT)
                    val labels = descendants(requireNotNull(dialog.window).decorView)
                        .filterIsInstance<TextView>().map { it.text.toString() }.toSet()
                    assertTrue("Embedded subtitle translation is independent of importing a file", "Translate subtitles" in labels)
                    assertTrue("Search is in the subtitle panel", "Search online subtitles" in labels)
                    assertTrue("Import stays disabled when unavailable", "Open local subtitle" !in labels)
                    assertTrue("No phantom track rows", descendants(dialog.window!!.decorView)
                        .filterIsInstance<MaterialRadioButton>().none())
                    dialog.dismiss()
                } finally {
                    player.release()
                }
            }
        }
    }

    @Test fun metadataIsShownWithoutInventingMissingAttributes() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val audio = Format.Builder().setLanguage("hin").setSampleMimeType("audio/eac3")
                .setChannelCount(6).setAverageBitrate(640_000).build()
            assertEquals("[DDP - 5.1 - 640 kbps] - Hindi", TrackLabels.audio(audio, 1))
            assertEquals("Subtitle 2 – Malayalam", TrackLabels.subtitle(Format.Builder().setLanguage("ml").build(), 2))
            assertEquals("[Codec unavailable - Bitrate unavailable] - Audio 4", TrackLabels.audio(Format.Builder().build(), 4))
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
}
