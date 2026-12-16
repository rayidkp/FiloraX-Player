package com.example.streamplayer

import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class VideoScalePlaybackTest {
    @Test fun realVideoSurfaceKeepsOriginalPixelsAndPinchAfterRotation() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val file = File.createTempFile("scale-fixture", ".mkv", context.cacheDir)
        instrument.context.assets.open("track-timing-fixture.mkv").use { fixture ->
            file.outputStream().use { fixture.copyTo(it) }
        }
        val play = PlayerActivity.intent(
            context,
            listOf(StreamEntry(url = Uri.fromFile(file).toString(), title = "Scaling fixture")),
            0, 0L, false, Player.REPEAT_MODE_ONE,
        )
        try {
            ActivityScenario.launch<PlayerActivity>(play).use { scenario ->
                eventually(scenario, "64×64 video size") {
                    it.controller?.videoSize?.let { v -> v.width == 64 && v.height == 64 } == true
                }
                var priorOrientation = Configuration.ORIENTATION_UNDEFINED
                scenario.onActivity { host ->
                    host.controller?.pause()
                    priorOrientation = host.resources.configuration.orientation
                    host.setAspect(VideoScaleMode.Original.ordinal)
                }
                assertVisiblePixels(scenario, 64f)
                scenario.onActivity { it.scaleVideoBy(2f) }
                assertVisiblePixels(scenario, 128f)
                scenario.onActivity { it.rotatePlayback() }
                eventually(scenario, "Orientation changed") {
                    it.resources.configuration.orientation != priorOrientation
                }
                assertVisiblePixels(scenario, 128f)

                scenario.onActivity { it.setAspect(VideoScaleMode.FourThree.ordinal) }
                eventually(scenario, "4:3 viewport") {
                    val view = it.findViewById<PlayerView>(R.id.player)
                    view.height > 0 && kotlin.math.abs(view.width.toDouble() / view.height - 4.0 / 3.0) < .01
                }
                scenario.onActivity {
                    val view = it.findViewById<PlayerView>(R.id.player)
                    assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, view.resizeMode)
                    it.setAspect(VideoScaleMode.Crop.ordinal)
                    assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, view.resizeMode)
                    assertEquals(1.15f, view.videoSurfaceView!!.scaleX, .001f)
                    it.setAspect(VideoScaleMode.Stretch.ordinal)
                    assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, view.resizeMode)
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun assertVisiblePixels(scenario: ActivityScenario<PlayerActivity>, expected: Float) {
        eventually(scenario, "$expected pixel output") {
            val surface = it.findViewById<PlayerView>(R.id.player).videoSurfaceView ?: return@eventually false
            kotlin.math.abs(surface.width * surface.scaleX - expected) < 1.5f &&
                kotlin.math.abs(surface.height * surface.scaleY - expected) < 1.5f
        }
    }

    private fun eventually(scenario: ActivityScenario<PlayerActivity>, subject: String, check: (PlayerActivity) -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6_000L
        var passed: Boolean
        do {
            passed = false
            scenario.onActivity { passed = check(it) }
            if (!passed) SystemClock.sleep(35L)
        } while (!passed && SystemClock.uptimeMillis() < until)
        assertTrue(subject, passed)
    }
}
