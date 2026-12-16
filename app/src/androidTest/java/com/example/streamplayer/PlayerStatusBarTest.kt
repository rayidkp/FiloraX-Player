package com.example.streamplayer

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlayerStatusBarTest {
    @Test fun actualStatusBarTogglesAndVideoBoundsStayStableOnRotation() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            await(scenario, "MediaSession connected") { it.controller != null }
            listOf(
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE,
            ).forEach { (request, expected) ->
                scenario.onActivity { it.requestedOrientation = request }
                await(scenario, "rotation complete") {
                    it.resources.configuration.orientation == expected && it.findViewById<View>(R.id.player_root).width > 0
                }
                awaitBars(scenario, true)
                var initial: List<Rect>? = null
                scenario.onActivity { host -> initial = bounds(host); tapVideo(host) }
                awaitBars(scenario, false)
                scenario.onActivity { host ->
                    assertEquals("Hiding the status bar does not move or resize playback", initial, bounds(host))
                    tapVideo(host)
                }
                awaitBars(scenario, true)
                scenario.onActivity { host ->
                    assertEquals("Showing the status bar does not move or resize playback", initial, bounds(host))
                    host.setScreenLock(true)
                }
                awaitBars(scenario, false)
                scenario.onActivity { host ->
                    tapVideo(host)
                    assertFalse("An unlock-only overlay does not show the status bar", bars(host)?.first == true)
                    host.setScreenLock(false)
                }
                awaitBars(scenario, true)
            }
        }
    }

    @Test fun statusBarDisappearsWhenPlayingControlsTimeOut() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val file = File(context.cacheDir, "status-bar-fixture.ts")
        file.outputStream().use { target ->
            repeat(3) { index ->
                runner.context.assets.open("network-controller/high-$index.ts").use { it.copyTo(target) }
            }
        }
        try {
            val launch = PlayerActivity.intent(context, listOf(StreamEntry(url = Uri.fromFile(file).toString())),
                0, 0L, false, Player.REPEAT_MODE_ONE)
            ActivityScenario.launch<PlayerActivity>(launch).use { scenario ->
                await(scenario, "Fixture video playing") { it.controller?.isPlaying == true }
                awaitBars(scenario, true)
                awaitBars(scenario, false)
                scenario.onActivity(::tapVideo)
                awaitBars(scenario, true)
            }
        } finally {
            file.delete()
        }
    }

    private fun bounds(host: PlayerActivity): List<Rect> {
        val root = host.findViewById<View>(R.id.player_root)
        val video = host.findViewById<PlayerView>(R.id.player)
        return listOfNotNull(root, video, video.videoSurfaceView).map { view ->
            val location = IntArray(2).also(view::getLocationInWindow)
            Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
    }

    private fun tapVideo(host: PlayerActivity) {
        val root = host.findViewById<View>(R.id.player_root)
        val now = SystemClock.uptimeMillis()
        val x = root.width * .15f
        val y = root.height * .41f
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(now, now, action, x, y, 0)
            try { host.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun bars(host: PlayerActivity): Pair<Boolean, Boolean>? {
        val root = host.findViewById<View>(R.id.player_root)
        val insets = ViewCompat.getRootWindowInsets(root) ?: return null
        return insets.isVisible(WindowInsetsCompat.Type.statusBars()) to
            insets.isVisible(WindowInsetsCompat.Type.navigationBars())
    }

    private fun awaitBars(scenario: ActivityScenario<PlayerActivity>, status: Boolean) =
        await(scenario, "Actual status bar visible=$status; navigation stays hidden") { bars(it) == (status to false) }

    private fun await(scenario: ActivityScenario<PlayerActivity>, message: String, predicate: (PlayerActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000L
        do {
            var matched = false
            scenario.onActivity { matched = predicate(it) }
            if (matched) return
            SystemClock.sleep(70)
        } while (SystemClock.uptimeMillis() < deadline)
        assertTrue(message, false)
    }
}
