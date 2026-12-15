package com.example.streamplayer

import android.os.SystemClock
import android.view.View
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlayerDisplayTest {
    @Test fun immersivePlaybackSupportsZoomAndFitFill() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            var barsHidden = false
            val deadline = SystemClock.uptimeMillis() + 4_000
            do {
                // Wait for the window to gain focus and its immersive insets to settle.
                scenario.onActivity { activity ->
                    val root = activity.findViewById<View>(R.id.player_root)
                    val insets = ViewCompat.getRootWindowInsets(root)
                    barsHidden = insets != null &&
                        !insets.isVisible(WindowInsetsCompat.Type.statusBars()) &&
                        !insets.isVisible(WindowInsetsCompat.Type.navigationBars())
                }
                if (!barsHidden) SystemClock.sleep(50)
            } while (!barsHidden && SystemClock.uptimeMillis() < deadline)
            assertTrue("Status and navigation bars should be hidden", barsHidden)
            scenario.onActivity { activity ->
                val player = activity.findViewById<PlayerView>(R.id.player)
                val surface = player.videoSurfaceView!!
                activity.scaleVideoBy(2f)
                assertEquals(2f, surface.scaleX, 0.001f)
                assertEquals(2f, surface.scaleY, 0.001f)
                activity.cycleScreenFit()
                assertEquals(1f, surface.scaleX, 0.001f)
                assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, player.resizeMode)
                activity.cycleScreenFit()
                assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, player.resizeMode)
                activity.setScreenLock(true)
                activity.scaleVideoBy(2f)
                assertEquals(1f, surface.scaleX, 0.001f)
            }
        }
    }
}
