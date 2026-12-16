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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class TrackPickerTest {
    @Test fun landscapeAudioPanelShowsOnlyTheSelectedMedia3Tracks() {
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
                    val group = TrackGroup("audio", Format.Builder().setSampleMimeType("audio/mp4a-latm")
                        .setId("en").setLanguage("en").build())
                    val synthetic = object : ForwardingPlayer(player) {
                        override fun getCurrentTracks(): Tracks = Tracks(listOf(Tracks.Group(
                            group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true),
                        )))
                    }
                    val audio = AudioTrackPicker.show(host, synthetic, C.TRACK_TYPE_AUDIO)
                    val window = requireNotNull(audio.window)
                    val width = host.window.decorView.width
                    assertTrue("Window must not cover the left video", window.attributes.width < width * .60f)
                    assertEquals(Gravity.RIGHT, window.attributes.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
                    val radios = descendants(window.decorView).filterIsInstance<MaterialRadioButton>().toList()
                    val choice = radios.single()
                    assertEquals(TrackLabels.audio(group.getFormat(0), 1), choice.text.toString())
                    assertTrue("The media default is already selected", choice.isChecked)
                    assertTrue(choice.performClick())
                    assertFalse(C.TRACK_TYPE_AUDIO in player.trackSelectionParameters.disabledTrackTypes)
                    assertTrue(group in player.trackSelectionParameters.overrides)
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
                    val labels = views.filterIsInstance<TextView>().map { it.text.toString() }
                    assertFalse("No remote subtitle tools or credentials", labels.any {
                        it in setOf("Search online subtitles", "Translate subtitles", "API key")
                    })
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

    @Test fun embeddedTracksStaySelectableWithoutFileImportOrRemoteTools() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                val player = ExoPlayer.Builder(host).build()
                try {
                    val group = TrackGroup(
                        "local-subtitles", Format.Builder().setSampleMimeType("application/x-subrip")
                            .setId("en").setLanguage("en").build(),
                    )
                    val synthetic = object : ForwardingPlayer(player) {
                        override fun getCurrentTracks(): Tracks = Tracks(listOf(Tracks.Group(
                            group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false),
                        )))
                    }
                    val dialog = AudioTrackPicker.show(host, synthetic, C.TRACK_TYPE_TEXT)
                    val views = descendants(requireNotNull(dialog.window).decorView).toList()
                    val labels = views.filterIsInstance<TextView>().map { it.text.toString() }
                    assertFalse("No hosted subtitles or file picker when import is unavailable", labels.any {
                        it in setOf("Translate subtitles", "Search online subtitles", "Open local subtitle", "API key")
                    })
                    val radios = views.filterIsInstance<MaterialRadioButton>()
                    assertEquals(2, radios.size)
                    assertTrue(radios.single { it.text == "Off" }.isChecked)
                    assertTrue(radios.single { it.text == TrackLabels.subtitle(group.getFormat(0), 1) }.performClick())
                    assertTrue(group in player.trackSelectionParameters.overrides)
                    val offPicker = AudioTrackPicker.show(host, synthetic, C.TRACK_TYPE_TEXT)
                    val off = descendants(requireNotNull(offPicker.window).decorView).filterIsInstance<MaterialRadioButton>()
                        .single { it.text == "Off" }
                    assertFalse(off.isChecked)
                    assertTrue(off.performClick())
                    assertTrue(C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes)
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
